# Plant simulator

A simulated pumping station (tank, variable inflow, two pumps) served over **OPC UA**, **Modbus TCP**
and HTTP, with faults you can inject on demand. Use it to see how a gateway, an alarm engine or a
SCADA client behaves when sensors freeze, quality goes bad or the network drops.

> This is a development and testing tool. It does not replace a safety system and must never control
> a real plant. The plant and all its data are invented.

## Run it

The whole laboratory starts with `docker compose up --build` from the root (see the
[main README](../README.md)). To work on this application alone:

Only Docker is needed; Maven and Java 21 run in a container.

```sh
scripts/mvn.sh package          # build and unit tests; `verify` adds the integration tests
scripts/run-simulator.sh        # Ctrl+C to stop
```

| Service | Address |
|---|---|
| HTTP API | `http://127.0.0.1:8091/api/state` |
| OPC UA | `opc.tcp://127.0.0.1:4840`, namespace `urn:industrial-lab:plant`, no security, anonymous |
| Modbus TCP | `127.0.0.1:5020`, any unit id |

The tags, their Modbus addresses and the full HTTP API are in [docs/SPEC.md](../docs/SPEC.md).

In automatic mode Pump1 starts at 70 % and stops at 30 %, and Pump2 backs it up between 85 % and
50 %. A manual command written in automatic mode lasts until the level crosses the next threshold; to
stay in control, write `false` to `PumpStation1.AutoMode` first:

```sh
curl -X POST localhost:8091/api/tags/PumpStation1.AutoMode \
  -H 'Content-Type: application/json' -d '{"value":false}'
```

## Web panel

A control-room view in Spanish, served at `http://127.0.0.1:8091/`: station synoptic with live
values, the last five minutes of level and flows (what clients see against what is real), fault
injection, pump commands and recordings. It is built from [ui/](ui) and needs Node 22; whatever the
build leaves in `ui/dist` is packaged into the jar.

```sh
scripts/build-ui.sh && scripts/mvn.sh package   # panel inside the jar
cd simulator/ui && npm run dev                  # development, proxying to 127.0.0.1:8091
npm run lint && npm run typecheck && npm test   # panel checks
npm run e2e          # browser test against the packaged jar; starts and stops the simulator itself
npm run screenshots  # refreshes docs/screenshots
```

The browser tests need Chromium for Playwright (`npx playwright install chromium`).

## Faults

| Type | Target | Parameters | Effect |
|---|---|---|---|
| `SENSOR_FREEZE` | tag or `*` | | The value stops changing; time stamps go on |
| `SENSOR_NOISE` | numeric tag or `*` | `stdDev` | Gaussian noise is added |
| `BAD_QUALITY` | tag or `*` | | OPC UA status `Bad` and no value; Modbus exception 04 |
| `DELAY` | tag or `*` | `delayMs` (required) | Values arrive late, with their original time stamp |
| `CONNECTION_DROP` | `OPCUA`, `MODBUS` or `*` | | Connections are closed and refused |
| `PUMP_TRIP` | `PumpStation1.Pump1` or `.Pump2` | | The pump does not run even if commanded |
| `ALARM_FLOOD` | numeric tag or `*` | `periodMs`, and for one tag `threshold`, `amplitude` | The value jumps across an alarm threshold |

Only `PUMP_TRIP` changes the physical plant; the rest change what clients see. `actualValue` in
`/api/state` is always the value without faults. A fault lasts `durationSeconds`, or until it is
removed if that is omitted.

```sh
# Cut both protocols for 10 seconds
curl -X POST localhost:8091/api/faults -H 'Content-Type: application/json' \
  -d '{"type":"CONNECTION_DROP","target":"*","durationSeconds":10}'

# Make the level cross 80 % several times a second, and stop it
curl -X POST localhost:8091/api/faults -H 'Content-Type: application/json' \
  -d '{"type":"ALARM_FLOOD","target":"PumpStation1.Tank.Level","parameters":{"threshold":80,"amplitude":2,"periodMs":400}}'
curl -X DELETE localhost:8091/api/faults/f2     # one, by id
curl -X DELETE localhost:8091/api/faults        # all
```

## Other web sites

There are no users, so any page open in your browser could try to call this API. Three checks stop
that: the `Host` header has to be in `simulator.allowed-hosts` (403 otherwise, even for reads, which
defeats DNS rebinding), an action with an `Origin` other than that host is refused (403), and every
`POST` has to declare `Content-Type: application/json`, **even without a body** (415). If you reach
the simulator by another name, add it:
`--simulator.allowed-hosts=127.0.0.1,localhost,my-host`.

## Recordings

```sh
curl -X POST localhost:8091/api/recordings/start -H 'Content-Type: application/json'
curl -X POST localhost:8091/api/recordings/stop -H 'Content-Type: application/json'
```

`POST /api/recordings/start` and `/stop` write what clients see, faults included, to a JSON Lines
file in `data/`. `POST /api/recordings/{id}/replay?speed=2` serves it again on every protocol while
the plant is paused; further faults can be added on top. Connection drops are not recorded, and
`PUMP_TRIP` has no visible effect during a replay.

## Settings

Any property of [application.yml](src/main/resources/application.yml) can be passed as an argument
(`scripts/run-simulator.sh --simulator.seed=7`) or as an environment variable. The same seed and the
same commands at the same steps give the same plant.

If it runs where clients reach it by another name, such as a container network, set the three bind
addresses (`server.address`, `simulator.opcua.bind-address`, `simulator.modbus.bind-address`) and
`simulator.opcua.advertised-host`, the host that OPC UA clients are told to connect to.

## Limitations

- No authentication or encryption on any protocol, which is why it only listens on `127.0.0.1`.
  The checks above keep other web sites out, not other programs.
- Simple physics, meant to look plausible and not to size anything. Time runs at real speed.
- One plant with fixed tags. State is not persistent: a restart begins again with the tank at 50 %.
- Values are recalculated every 200 ms, so nothing changes faster than that.
- Modbus registers are unsigned; a value out of range, for example due to noise, is clamped.
- Recordings stop by themselves after one hour and are never deleted.
