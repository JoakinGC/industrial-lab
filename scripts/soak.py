#!/usr/bin/env python3
"""Drives scripts/soak.sh: clients, failures, measurements and the report. Standard library only."""

import argparse
import contextlib
import json
import os
import re
import socket
import struct
import subprocess
import sys
import threading
import time
import urllib.request

SERVICES = ["broker", "simulator", "gateway", "alarms"]
DATA_DIR = {"broker": "/mosquitto/data", "simulator": "/app/data", "gateway": "/app/data",
            "alarms": "/app/data"}

args = None
ports = {name: int(os.environ[name]) for name in (
    "SIMULATOR_HTTP_PORT", "ALARMS_HTTP_PORT", "GATEWAY_HTTP_PORT", "MODBUS_PORT")}
stopping = threading.Event()
lock = threading.Lock()

# What is being broken on purpose right now: an error of a client of it is expected.
broken = {}
clients = {}  # name -> {"ok": n, "expected": n, "unexpected": n, "samples": [text]}
failed_checks = []
scenarios = []
memory = {}  # service -> [MiB]
limits = {}  # service -> MiB
disk = {}  # service -> [KiB]


def log(text):
    print(time.strftime("[%H:%M:%S] ") + text, flush=True)


def compose(*command, check=True, timeout=120):
    result = subprocess.run(
        ["docker", "compose", "--project-name", args.project, "--env-file", "/dev/null",
         "--file", os.path.join(args.root, "compose.yaml"), *command],
        capture_output=True, text=True, timeout=timeout)
    if check and result.returncode != 0:
        raise RuntimeError(f"docker compose {' '.join(command)}: {result.stderr.strip()[-300:]}")
    return result.stdout


def url(service, path):
    port = ports[{"simulator": "SIMULATOR_HTTP_PORT", "gateway": "GATEWAY_HTTP_PORT",
                  "alarms": "ALARMS_HTTP_PORT"}[service]]
    return f"http://127.0.0.1:{port}{path}"


def http(service, path, method="GET", body=None, timeout=3):
    request = urllib.request.Request(
        url(service, path), method=method,
        data=None if body is None else json.dumps(body).encode(),
        headers={"Content-Type": "application/json"} if method == "POST" else {})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        text = response.read()
    return json.loads(text) if text else None


def simulator(method, path, body=None):
    return http("simulator", "/api/" + path, method, body)


def gateway():
    return http("gateway", "/api/status")


def alarm_list():
    return http("alarms", "/api/alarms")


def wait_for(what, seconds, condition):
    """True once it holds; otherwise notes down the failed check and goes on."""
    end = time.monotonic() + seconds
    last = None
    while time.monotonic() < end:
        try:
            if condition():
                return True
        except Exception as e:  # not there yet
            last = e
        time.sleep(0.2)
    with lock:
        failed_checks.append(f"{what} (after {seconds} s{f'; {last}' if last else ''})")
    log(f"  CHECK FAILED: {what}")
    return False


def all_connected():
    g, a = gateway(), http("alarms", "/api/status")
    return (g["links"]["OPCUA"]["status"] == "UP" and g["links"]["MQTT"]["status"] == "UP"
            and sum(t["quality"] == "GOOD" for t in g["tags"]) == 12
            and a["links"]["OPCUA"]["status"] == "UP"
            and all(t["quality"] == "GOOD" for t in a["tags"]))


def open_alarm(rule, active=True):
    return any(a["ruleId"] == rule and (a["state"].startswith("ACTIVE") or not active)
               for a in alarm_list())


@contextlib.contextmanager
def breaking(*what):
    with lock:
        for name in what:
            broken[name] = broken.get(name, 0) + 1
    try:
        yield
    finally:
        time.sleep(3)  # requests already in flight, and clients that are reconnecting
        with lock:
            for name in what:
                broken[name] -= 1


# ---------------------------------------------------------------- clients

def note(client, ok, depends=(), error=None, during=False):
    with lock:
        counts = clients.setdefault(client, {"ok": 0, "expected": 0, "unexpected": 0, "samples": []})
        if ok:
            counts["ok"] += 1
        elif during or any(broken.get(name) for name in depends):
            counts["expected"] += 1
        else:
            counts["unexpected"] += 1
            if len(counts["samples"]) < 3:
                counts["samples"].append(time.strftime("%H:%M:%S ") + str(error)[:160])


def is_broken(depends):
    with lock:
        return any(broken.get(name) for name in depends)


def poller(client, service, path):
    while not stopping.is_set():
        during = is_broken([service])
        try:
            http(service, path)
            note(client, True)
        except Exception as e:
            note(client, False, [service], e, during)
        stopping.wait(1)


def stream(client, service):
    """Server-sent events, one a second. Silence or a cut is one error; then it connects again."""
    while not stopping.is_set():
        during = is_broken([service])
        try:
            with urllib.request.urlopen(url(service, "/api/stream"), timeout=5) as response:
                for line in response:
                    if line.startswith(b"data:"):
                        json.loads(line[5:])
                        note(client, True)
                        during = is_broken([service])
                    if stopping.is_set():
                        return
            raise ConnectionError("the stream ended")
        except Exception as e:
            if not stopping.is_set():
                note(client, False, [service], e, during)
        stopping.wait(1)


def modbus(client):
    """Reads input registers 0-6 once a second, as an old SCADA would."""
    request = struct.pack(">HHHBBHH", 1, 0, 6, 1, 4, 0, 7)
    depends = ["simulator", "modbus"]
    while not stopping.is_set():
        during = is_broken(depends)
        try:
            with socket.create_connection(("127.0.0.1", ports["MODBUS_PORT"]), timeout=3) as s:
                while not stopping.is_set():
                    during = is_broken(depends)
                    s.sendall(request)
                    answer = s.recv(64)
                    if len(answer) < 9:
                        raise ConnectionError("connection closed")
                    if answer[7] != 4:
                        note(client, False, depends, f"exception {answer[8]:02d}", during)
                    else:
                        note(client, True)
                    stopping.wait(1)
        except Exception as e:
            if not stopping.is_set():
                note(client, False, depends, e, during)
        stopping.wait(1)


def operator(client):
    """Acknowledges what appears, so that the database is written all the time."""
    while not stopping.wait(4):
        during = is_broken(["alarms"])
        try:
            for alarm in alarm_list():
                if alarm["acknowledgedAt"] is None:
                    try:
                        http("alarms", f"/api/alarms/{alarm['id']}/acknowledge", "POST",
                             {"by": "soak"})
                    except urllib.error.HTTPError as e:
                        if e.code != 409:  # closed in the meantime
                            raise
            note(client, True)
        except Exception as e:
            note(client, False, ["alarms"], e, during)


# ---------------------------------------------------------------- measurements

def mib(text):
    """0 for what docker shows of a container that is not running, such as '--'."""
    match = re.match(r"([\d.]+)\s*([KMG]?i?B)", text.strip())
    if not match:
        return 0.0
    value, unit = match.groups()
    return float(value) * {"B": 1 / 1048576, "KiB": 1 / 1024, "MiB": 1, "GiB": 1024}[unit]


def sample_memory(names):
    result = subprocess.run(
        ["docker", "stats", "--no-stream", "--format", "{{.Name}}|{{.MemUsage}}", *names],
        capture_output=True, text=True, timeout=30)
    for line in result.stdout.splitlines():
        name, usage = line.split("|")
        used, limit = (mib(part) for part in usage.split("/"))
        if used > 0:  # a stopped container reports nothing
            memory.setdefault(names[name], []).append(used)
            limits[names[name]] = limit


def sample_disk():
    for service in SERVICES:
        out = compose("exec", "-T", service, "du", "-sk", DATA_DIR[service], check=False, timeout=30)
        if out.strip():
            disk.setdefault(service, []).append(int(out.split()[0]))


def measure(names):
    round_ = 0
    while not stopping.is_set():
        try:
            sample_memory(names)
            if round_ % 3 == 0:
                sample_disk()
        except Exception as e:
            log(f"  measurement skipped: {e}")
        round_ += 1
        stopping.wait(8)


# ---------------------------------------------------------------- failures

published_before = 0  # confirmed by gateway processes that are gone


def bad_quality():
    with breaking("modbus"):
        simulator("POST", "faults", {"type": "BAD_QUALITY", "target": "PumpStation1.Tank.Level"})
        wait_for("bad level on the gateway", 15, lambda: any(
            t["tag"] == "PumpStation1.Tank.Level" and t["quality"] == "BAD" for t in gateway()["tags"]))
        wait_for("alarm tank-level-bad", 25, lambda: open_alarm("tank-level-bad"))
        simulator("DELETE", "faults")
        wait_for("level good again", 15, all_connected)


def stop_broker(how):
    compose(how, "broker")
    wait_for("gateway noticing the broker is away", 30,
             lambda: gateway()["links"]["MQTT"]["status"] == "DOWN")


def start_broker():
    compose("start", "broker")
    wait_for("buffer sent after the broker is back", 90,
             lambda: gateway()["links"]["MQTT"]["status"] == "UP"
             and gateway()["messages"]["buffered"] < 20)


def broker_stopped():
    stop_broker("stop")
    time.sleep(20)  # the length of the outage
    wait_for("messages kept while the broker is away", 5,
             lambda: gateway()["messages"]["buffered"] > 100)
    start_broker()


def broker_killed():
    stop_broker("kill")
    time.sleep(8)
    start_broker()


def pump_trip():
    simulator("POST", "tags/PumpStation1.AutoMode", {"value": False})
    simulator("POST", "faults", {"type": "PUMP_TRIP", "target": "PumpStation1.Pump1"})
    simulator("POST", "tags/PumpStation1.Pump1.Command", {"value": True})
    wait_for("alarm pump1-not-running", 25, lambda: open_alarm("pump1-not-running"))
    simulator("DELETE", "faults")
    simulator("POST", "tags/PumpStation1.AutoMode", {"value": True})


def connection_drop():
    with breaking("modbus"):
        simulator("POST", "faults", {"type": "CONNECTION_DROP", "target": "*", "durationSeconds": 18})
        wait_for("alarm no-communication", 30, lambda: open_alarm("no-communication"))
        wait_for("everything back after the cut", 60, all_connected)


def alarm_flood():
    with breaking("modbus"):
        simulator("POST", "faults", {"type": "ALARM_FLOOD", "target": "*", "durationSeconds": 12})
        time.sleep(12)
        wait_for("everything normal after the flood", 30, all_connected)


def noise_and_delay():
    simulator("POST", "faults", {"type": "SENSOR_NOISE", "target": "*", "durationSeconds": 12})
    simulator("POST", "faults", {"type": "DELAY", "target": "PumpStation1.Pressure",
                                 "parameters": {"delayMs": 3000}, "durationSeconds": 12})
    time.sleep(13)


def simulator_killed():
    with breaking("simulator"):
        compose("kill", "simulator")
        wait_for("gateway noticing the plant is away", 30,
                 lambda: gateway()["links"]["OPCUA"]["status"] == "DOWN")
        wait_for("alarm no-communication", 30, lambda: open_alarm("no-communication"))
        compose("start", "simulator")
        wait_for("everything connected after the simulator", 90, all_connected)


def gateway_killed():
    """With the broker away, so that what the gateway had confirmed is known exactly."""
    global published_before
    stop_broker("stop")
    wait_for("messages in the buffer", 30, lambda: gateway()["messages"]["buffered"] > 100)
    published_before += gateway()["messages"]["published"]
    with breaking("gateway"):
        compose("kill", "gateway")
        compose("start", "gateway")
        wait_for("gateway recovering its buffer", 90,
                 lambda: gateway()["messages"]["buffered"] > 100)
    start_broker()
    wait_for("everything connected after the gateway", 60, all_connected)


def alarms_killed():
    before = {a["id"] for a in alarm_list()}
    with breaking("alarms"):
        compose("kill", "alarms")
        compose("start", "alarms")
        wait_for("alarms answering, with the open ones it had", 90,
                 lambda: before <= {a["id"] for a in alarm_list()})
        wait_for("everything connected after the alarms", 60, all_connected)


CYCLE = [bad_quality, broker_stopped, pump_trip, simulator_killed, gateway_killed, connection_drop,
         alarms_killed, alarm_flood, broker_killed, noise_and_delay]


def drive():
    end = time.monotonic() + args.minutes * 60
    index = 0
    while time.monotonic() < end:
        scenario = CYCLE[index % len(CYCLE)]
        index += 1
        log(f"{scenario.__name__.replace('_', ' ')}")
        try:
            scenario()
            scenarios.append(scenario.__name__)
        except Exception as e:
            with lock:
                failed_checks.append(f"{scenario.__name__}: {e}")
            log(f"  SCENARIO FAILED: {e}")
        with contextlib.suppress(Exception):
            simulator("DELETE", "faults")
            simulator("POST", "tags/PumpStation1.AutoMode", {"value": True})
        time.sleep(4)  # some calm between failures


# ---------------------------------------------------------------- report

def messages():
    """Stops the flow and compares what the broker confirmed with what each consumer got."""
    wait_for("everything connected at the end", 90, all_connected)
    # With the plant cut, the gateway sends one BAD value per tag and then nothing.
    simulator("POST", "faults", {"type": "CONNECTION_DROP", "target": "OPCUA"})
    wait_for("the buffer emptied at the end", 90,
             lambda: gateway()["links"]["OPCUA"]["status"] == "DOWN"
             and gateway()["messages"]["buffered"] == 0
             and all(t["quality"] == "BAD" for t in gateway()["tags"]))
    state = gateway()
    published = published_before + state["messages"]["published"]

    def read(number):
        seen, repeated = set(), 0
        with open(os.path.join(args.work, f"consumer-{number}.txt"), encoding="utf-8") as file:
            for line in file:
                parts = line.rstrip("\n").split(" ", 2)
                # Retained copies arrive again on every reconnection; $status is not buffered, and
                # $probe is of soak.sh.
                if len(parts) != 3 or parts[0] != "0" or "/$" in parts[1]:
                    continue
                key = (parts[1], parts[2])
                repeated += key in seen
                seen.add(key)
        return seen, repeated

    end = time.monotonic() + 30
    while True:
        received = [read(n) for n in range(1, args.consumers + 1)]
        if all(len(seen) >= published for seen, _ in received) or time.monotonic() > end:
            break
        time.sleep(1)
    everything = set().union(*(seen for seen, _ in received))
    return published, state["messages"]["discarded"], everything, received


def logs():
    report = {}
    for service in SERVICES:
        text = subprocess.run(
            ["docker", "logs", containers[service]], capture_output=True, text=True, errors="replace",
            timeout=60)
        lines = (text.stdout + text.stderr).splitlines()
        level = r" (ERROR|WARN) " if service != "broker" else r"\b([Ee]rror|[Ww]arning)\b"
        errors = [l for l in lines if re.search(r" ERROR | Error: ", l)]
        report[service] = {
            "bytes": len((text.stdout + text.stderr).encode()),
            "warnings": sum(1 for l in lines if re.search(level, l) and " ERROR " not in l),
            "errors": len(errors),
            "kinds": sorted({re.sub(r"^.*? ERROR .*? : ", "", l)[:150] for l in errors})[:6],
        }
    return report


def inspect(service):
    out = subprocess.run(
        ["docker", "inspect", "--format", "{{.RestartCount}} {{.State.OOMKilled}}",
         containers[service]], capture_output=True, text=True, timeout=30).stdout.split()
    return int(out[0]), out[1] == "true"


def trend(values):
    """First and last tenth, to smooth out single samples."""
    tenth = max(1, len(values) // 10)
    return sum(values[:tenth]) / tenth, sum(values[-tenth:]) / tenth, max(values)


def main():
    global args, containers
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", required=True)
    parser.add_argument("--project", required=True)
    parser.add_argument("--work", required=True)
    parser.add_argument("--minutes", type=float, required=True)
    parser.add_argument("--consumers", type=int, required=True)
    args = parser.parse_args()

    containers = {service: compose("ps", "--quiet", service).strip() for service in SERVICES}
    names = {compose("ps", "--format", "{{.Name}}", service).strip(): service for service in SERVICES}

    threads = [threading.Thread(target=measure, args=(names,))]
    for n in (1, 2):
        threads += [
            threading.Thread(target=poller, args=(f"simulator state {n}", "simulator", "/api/state")),
            threading.Thread(target=poller, args=(f"gateway status {n}", "gateway", "/api/status")),
            threading.Thread(target=poller, args=(f"alarms status {n}", "alarms", "/api/status")),
            threading.Thread(target=poller, args=(f"alarms history {n}", "alarms", "/api/history")),
            threading.Thread(target=stream, args=(f"simulator stream {n}", "simulator")),
            threading.Thread(target=stream, args=(f"gateway stream {n}", "gateway")),
            threading.Thread(target=stream, args=(f"alarms stream {n}", "alarms")),
            threading.Thread(target=modbus, args=(f"modbus {n}",)),
        ]
    threads.append(threading.Thread(target=operator, args=("operator",)))
    for thread in threads:
        thread.daemon = True
        thread.start()

    started = time.monotonic()
    drive()
    log("Stopping the flow to count the messages")
    with breaking("modbus"):
        published, discarded, everything, received = messages()
        elapsed = time.monotonic() - started
        stopping.set()
        for thread in threads:
            thread.join(timeout=20)
    history = http("alarms", "/api/history?size=1")["total"]
    log_report = logs()
    states = {service: inspect(service) for service in SERVICES}

    print(f"\n=== Soak test: {elapsed / 60:.1f} minutes, {len(scenarios)} failures provoked ===")
    counts = {name: scenarios.count(name) for name in dict.fromkeys(scenarios)}
    print("Failures: " + ", ".join(f"{n.replace('_', ' ')} x{c}" for n, c in counts.items()))

    print("\nMemory in MiB (docker stats): at the start / at the end / highest / limit")
    for service in SERVICES:
        first, last, high = trend(memory[service])
        print(f"  {service:10} {first:6.0f} {last:6.0f} {high:6.0f} {limits[service]:6.0f}"
              f"   restarts by itself: {states[service][0]}, out of memory: {states[service][1]}")

    print("\nData volumes in KiB: at the start / at the end / highest; container log in KiB")
    for service in SERVICES:
        values = disk.get(service, [0])
        print(f"  {service:10} {values[0]:7} {values[-1]:7} {max(values):7}"
              f"   log {log_report[service]['bytes'] / 1024:7.0f}")

    print("\nMQTT messages")
    print(f"  confirmed by the broker to the gateway: {published}; discarded by the gateway: {discarded}")
    lost = max(0, published - len(everything))
    for number, (seen, repeated) in enumerate(received, 1):
        missing = len(everything - seen)
        lost = max(lost, published - len(seen), missing)
        print(f"  consumer {number}: {len(seen)} different, {repeated} repeated,"
              f" {missing} that another consumer got")
    print(f"  confirmed but not delivered to some consumer: {max(0, lost)}")

    print(f"\nAlarms in the history: {history}")
    print("\nRequests and events of the clients: ok / failed during a provoked failure / other failures")
    unexpected = 0
    for name, c in sorted(clients.items()):
        unexpected += c["unexpected"]
        print(f"  {name:20} {c['ok']:6} {c['expected']:5} {c['unexpected']:5}")
        for sample in c["samples"]:
            print(f"      {sample}")

    print("\nLogs of the containers: warnings / errors")
    for service in SERVICES:
        r = log_report[service]
        print(f"  {service:10} {r['warnings']:5} {r['errors']:5}")
        for kind in r["kinds"]:
            print(f"      {kind}")

    print(f"\nFailed checks: {len(failed_checks)}")
    for check in failed_checks:
        print(f"  {check}")
    oom = any(state[1] for state in states.values())
    bad = bool(failed_checks or lost or discarded or oom or unexpected)
    print("\nRESULT: " + ("there are problems, see above" if bad else
                          f"no problem seen in these {elapsed / 60:.1f} minutes"))
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
