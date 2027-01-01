# industrial-lab

**A pumping station that breaks on demand**, to see what an OPC UA → MQTT → alarms chain does when a
sensor freezes, a pump trips or the broker disappears, without a PLC on the desk.

![Control panel of the simulator with four faults active](docs/screenshots/simulator-1440-dark.png)

Testing how a SCADA, a gateway or an alarm engine handles failures is awkward with real equipment:
you cannot freeze a level sensor on request, and you should not. This repository has three small
applications that can be run together or one at a time:

| | |
|---|---|
| [**simulator**](simulator/README.md) | Tank and two pumps over **OPC UA** and **Modbus TCP**, with faults you inject from a web panel or HTTP |
| [**gateway**](gateway/README.md) | OPC UA → **MQTT 5**, keeping on disk what it cannot send yet |
| [**alarms**](alarms/README.md) | Rules, acknowledgement, silences, escalation; notices to the log, a webhook or Telegram |

It is a development and testing tool with invented data. **It is not a safety system, it must not
control a real plant, and it has not been used in production.**

## Run it

Only Docker with Compose is needed. The first build downloads base images and libraries and takes a
few minutes; each application image is about 250 MB.

```sh
docker compose up --build        # or scripts/demo.sh, which waits and tells you where to look
```

| Panel (in Spanish) | |
|---|---|
| Simulator | <http://127.0.0.1:8091> |
| Alarms | <http://127.0.0.1:8092> |
| Gateway | <http://127.0.0.1:8093> |

MQTT is on `127.0.0.1:1884`, OPC UA on `opc.tcp://127.0.0.1:4840` and Modbus TCP on
`127.0.0.1:5020`. Everything is published on `127.0.0.1` only. `docker compose down` stops it and
keeps the data; add `--volumes` to delete it. Optional settings (webhook, Telegram, your own broker,
other ports) are in [.env.example](.env.example).

If Compose fails with `fork/exec …/docker-buildx: no such file or directory`, there is a broken link
in `~/.docker/cli-plugins`: remove it, or prefix the command with `COMPOSE_BAKE=false`.

## How it fits together

```mermaid
flowchart LR
    sim["simulator<br/>plant + faults"]
    gw["gateway<br/>buffer on disk"]
    broker["Mosquitto"]
    alarms["alarms<br/>SQLite"]
    scada(["your SCADA or client"])
    people(["log, webhook, Telegram"])

    sim -- "OPC UA subscription" --> gw
    gw -- "MQTT 5, QoS 1" --> broker
    sim -- "OPC UA subscription" --> alarms
    alarms -- "notices" --> people
    sim -. "OPC UA / Modbus TCP" .-> scada
    broker -. "lab/demo/#" .-> scada
```

The alarm engine reads the plant directly, not through the broker: losing MQTT does not blind it.

## A three-minute demo

Start the laboratory, open the three panels and, in a terminal, watch what a consumer gets:

```sh
docker compose exec broker mosquitto_sub -v \
  -t lab/demo/PumpStation1/Pump1/Command -t lab/demo/PumpStation1/Pump1/Running -t 'lab/demo/$status'
```

| Time | Do | Look at |
|---|---|---|
| 0:00 | Nothing | Simulator: the level rises and falls, the pumps start and stop |
| 0:30 | Simulator: **Manual**; inject **Disparo de bomba** (pump trip) on pump 1; **Arrancar** (start) pump 1 | The synoptic shows the pump tripped |
| 1:00 | | Terminal, what the SCADA sees: `Command` is `true`, `Running` stays `false` |
| 1:15 | Alarms: **Reconocer** (acknowledge), type a name, confirm | «Bomba 1 ordenada pero parada» appears 3 s after the order, and stays until the pump runs |
| 1:45 | `docker compose stop broker` | Gateway: «Datos sin llegar» (data not arriving) and the pending messages grow. The alarms panel carries on |
| 2:30 | `docker compose start broker` | The buffer empties in order, nothing discarded. The subscriber ended with the broker: run it again |
| 2:45 | Simulator: **Quitar todos** (remove all), **Automático** | The acknowledged alarm closes by itself |

The same without a mouse:

```sh
json='Content-Type: application/json'
curl -X POST localhost:8091/api/tags/PumpStation1.AutoMode -H "$json" -d '{"value":false}'
curl -X POST localhost:8091/api/faults -H "$json" -d '{"type":"PUMP_TRIP","target":"PumpStation1.Pump1"}'
curl -X POST localhost:8091/api/tags/PumpStation1.Pump1.Command -H "$json" -d '{"value":true}'
curl -s localhost:8092/api/alarms          # the id to acknowledge is here
curl -X POST localhost:8092/api/alarms/1/acknowledge -H "$json" -d '{"by":"Ana"}'
curl -X DELETE localhost:8091/api/faults
curl -X POST localhost:8091/api/tags/PumpStation1.AutoMode -H "$json" -d '{"value":true}'
```

| Alarms | Gateway with the broker away |
|---|---|
| ![Open alarms in three different states](docs/screenshots/alarms-1440-light.png) | ![Gateway panel while the broker is down](docs/screenshots/gateway-outage-1440-light.png) |

## Decisions worth a look

- **Faults lie, the plant does not.** A fault changes what clients see; the physical model goes on,
  and the API shows both values. That is what lets a test say "the SCADA saw 60, the truth was 77".
  Only a pump trip changes the plant itself.
- **Disk first, delete on acknowledgement.** The gateway writes each sample before sending it and
  removes it when the broker confirms. After a cut or a crash it can send a message twice, never
  out of order, and the repeated one is byte for byte the same. The buffer is bounded and drops the
  oldest, because the latest value is what has to end up retained.
- **A value is trusted only with its context.** Retained values outlive whoever published them, so
  consumers must check `quality` **and** the gateway's `$status`, which is also its Last Will.
- **Only a good value raises or clears an alarm.** A broken sensor must not silently clear a high
  level. Lost communication is one alarm, not one per rule.
- **The alarm and its notice are committed together**, in SQLite with WAL and `synchronous=FULL`,
  before anybody is told. Each channel has its own persistent queue, so a dead webhook delays
  nothing else, and a flood becomes a summary.
- **No users, so other web sites are the threat.** The APIs check `Host` (against DNS rebinding) and
  `Origin`, and require `Content-Type: application/json` on every `POST`, empty ones included, so a
  page elsewhere cannot send them without a preflight that fails.
- **OPC UA in containers.** The server announces `127.0.0.1`, right for a client on your machine;
  the gateway and the alarms keep the address they were configured with, whatever is announced.
  Namespaces are resolved by URI, since their index can change on restart.

## How it is tested

```sh
scripts/mvn.sh clean verify     # 261 unit and 81 integration tests; Maven and Java run in Docker
(cd alarms/ui && npm ci && npm run lint && npm run typecheck && npm test && npm run e2e)
scripts/e2e-gateway.sh          # packaged jars, Mosquitto with password and TLS, message by message
scripts/e2e-alarms.sh           # packaged jars, a fake webhook and Telegram, sudden death, a flood
scripts/e2e-all.sh              # the whole Compose setup: faults, broker cut, each container killed,
                                #   data kept when they are recreated
scripts/soak.sh 10              # 10 minutes of failures with many clients: memory, disk, losses
```

Integration tests use real servers on the same machine (an OPC UA server, an MQTT broker), not
mocks. The three panels add 82 unit tests and 5 browser tests against the packaged applications.
No test sends notices outside the machine. The host needs Docker, and for
the panel and end-to-end tests also Node 22, `jq`, `openssl` and Python 3. Build the jars with
`scripts/build-ui.sh && scripts/mvn.sh package` before the browser tests, `e2e-gateway.sh` or
`e2e-alarms.sh`. [The CI workflow](.github/workflows/ci.yml) lists the same checks.

### One soak run

`scripts/soak.sh 10` on a 4-core Linux machine with 7.7 GB of RAM, with 26 provoked failures
(containers killed, the broker stopped and killed, the plant cut off, alarm floods):

| | |
|---|---|
| MQTT messages confirmed to the gateway / received by each of 3 consumers | 2 883 / 2 883 |
| Failed recovery checks; client errors outside a provoked failure | 0; 0 |
| Highest memory of an application (limit 384 MiB); restarts, out of memory | 256 MiB; none |
| Largest data volume (alarms database) at the end | 1.5 MiB |

The memory of the alarm engine rose from 223 to 251 MiB during the run: ten minutes cannot tell
warming up from a leak.

## Limits

- **No authentication or encryption** on HTTP, OPC UA (security policy None, anonymous only),
  Modbus or the broker of the demo. That is why it all stays on `127.0.0.1`. The web checks keep
  other sites out, not other programs or users of the same machine.
- **One invented station with fixed tags** and deliberately simple physics. The gateway and the
  alarms take other tags from YAML, but they have only been tried against this simulator and test
  servers, never against a real PLC or a commercial OPC UA server.
- What happens in the plant while OPC UA is down, or while the alarms are stopped, is not seen. A
  frozen sensor looks healthy.
- Delivery is at least once. A broker that dies suddenly can lose what it was holding for absent
  consumers since its last save (every 5 s), and holds at most 10 000 messages for each.
- Tested for minutes, not for days or weeks.
- The panels and alarm texts are in Spanish; so is [the specification](docs/SPEC.md).

## License

The [simulator](simulator/LICENSE) is open source (MIT). Everything else, including the gateway and
the alarms, is all rights reserved: you can read it and try it, but other uses need permission. See
[LICENSE.md](LICENSE.md).

A version of this page [en español](README.es.md).
