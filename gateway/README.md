# OPC UA to MQTT gateway

Subscribes to a list of **OPC UA** nodes and publishes every change as JSON over **MQTT 5**. When
the broker is away, messages wait in a bounded buffer on disk and are sent later, in order.

> This is a development and testing tool. It does not replace a safety system and must never control
> a real plant. The examples use an invented plant, the one of the [simulator](../simulator).

## Run it

The whole laboratory starts with `docker compose up --build` from the root (see the
[main README](../README.md)). To work on this application alone:

Only Docker is needed; Maven and Java 21 run in a container.

```sh
scripts/mvn.sh package      # `verify` adds the integration tests
scripts/run-broker.sh       # Mosquitto on 127.0.0.1:1884
scripts/run-simulator.sh    # each in its own terminal
scripts/run-gateway.sh      # Ctrl+C to stop

curl -s localhost:8093/api/status
docker exec industrial-lab-broker mosquitto_sub -v -t 'lab/demo/#'
```

```
lab/demo/$status {"state":"ONLINE","opcua":"UP","timestamp":"2026-01-01T10:00:00.120Z"}
lab/demo/PumpStation1/Tank/Level {"value":51.3,"quality":"GOOD","sourceTimestamp":"2026-01-01T10:00:01.200Z","unit":"%"}
```

The messages and the HTTP API (`/api/status`, `/api/stream`, `/actuator/health`) are described in
[docs/SPEC.md](../docs/SPEC.md). It starts, and the API answers, even if the server or the broker
are missing. Whatever is in `gateway/ui/dist` when it is built is served at `/`.

The HTTP API only answers if the `Host` header is in `gateway.allowed-hosts` (`127.0.0.1`,
`localhost` and `[::1]` by default), so that another web site cannot read it through a name of its
own that resolves to your machine. It is read-only: there is nothing else to protect.

## Web panel

In Spanish, served at `http://127.0.0.1:8093/`: the route from the plant to the broker with the state
of each link, the buffer with a chart of the pending messages, and the tags with their topics. It is
built from [ui/](ui) and needs Node 22.

```sh
scripts/build-ui.sh gateway && scripts/mvn.sh package   # panel inside the jar
cd gateway/ui && npm run dev                  # development, proxying to 127.0.0.1:8093
npm run lint && npm run typecheck && npm test   # panel checks
npm run e2e          # browser test against the packaged jars; it starts and stops the broker,
                     # the simulator and the gateway itself (ports 1884, 4840, 8091 and 8093 free)
npm run screenshots  # refreshes docs/screenshots
```

## Configuration

The [default settings](src/main/resources/application.yml) publish every tag of the simulator. For
your own, write only what changes and pass the file in `GATEWAY_CONFIG`; the list of tags is
replaced as a whole. Invalid settings stop the start with a list of what is wrong.

```yaml
gateway:
  site: lab1
  opcua:
    endpoint: opc.tcp://192.0.2.10:4840
    namespace-uri: urn:example:line    # for tags without their own
  mqtt:
    host: 192.0.2.20
    port: 8883
  tags:
    - { node-id: s=Oven.Temperature, topic: Oven/Temperature, label: Oven temperature, unit: "°C", sampling-interval: 250ms }
    - { node-id: i=1234, namespace-uri: "urn:example:other", topic: Oven/Door }
```

Each level of the topic goes between slashes, so that a consumer can ask for `lab/lab1/Oven/#`. In
the API the tag is called the same with dots, `Oven.Temperature`, and `label` is an optional name for
people, shown in the panel.

Namespaces are given by URI because their index can change when a server restarts. Credentials and
TLS come from the environment, and are never logged or shown in the API:

| Variable | |
|---|---|
| `GATEWAY_MQTT_USERNAME`, `GATEWAY_MQTT_PASSWORD` | |
| `GATEWAY_MQTT_TLS_ENABLED` | `true` to use TLS; the name in the certificate is checked |
| `GATEWAY_MQTT_TLS_CAFILE` | PEM of a private authority; without it, the usual public ones |

## Guarantees

- **At least once, in order.** Every sample received is written to disk first, and removed only when
  the broker confirms it. After a cut, the messages that were not confirmed are sent again: at most
  100, or fewer if the broker limits them. A repeated message is identical to the first one.
- **Crashes.** The buffer survives a restart or a sudden death of the process; a last line left half
  written is skipped and counted. A power cut can also lose the last second or so.
- **Full buffer.** It takes up to `gateway.buffer.max-size` (256 MB; the simulator needs less than
  0.2 GB a day). Then the *oldest* messages are deleted, a sixteenth of the buffer at a time, and
  counted in `discarded`: the latest values matter most, and the last one of each tag has to end up
  retained.
- **Lost server.** Every tag is published as `BAD` without a value, and `$status` says
  `"opcua":"DOWN"`. If the gateway itself dies, the broker publishes the Last Will in `$status`, but
  the retained values stay: **trust a value only if it is `GOOD` and `$status` is `ONLINE`.**

QoS is 1 because 0 confirms nothing; 2 is accepted, but repeats messages after a crash all the same.
Messages are retained so that a new consumer has the state at once and not after the next change.

## Limits

- What changes in the plant while OPC UA is down is lost; after reconnecting, the current values are
  sent. The connection is always rebuilt from scratch, which also covers expired sessions and
  restarted servers.
- OPC UA with security policy None and anonymous only. There is no authentication in the HTTP API
  either, which is why it only listens on `127.0.0.1`.
- If the broker refuses a message (for example, no permission for its topic), sending stops there,
  with the reason in `lastError`, until it is solved in the broker; meanwhile the buffer fills up.
  Only a message that breaks a limit of the broker, such as its maximum size, is discarded.
- Structures, `NaN` and infinite values have no JSON form: the tag is published as `BAD`.
- One gateway for each buffer directory and MQTT client id (`industrial-lab-gateway-<site>`).

## Tests

`scripts/mvn.sh verify` runs everything against a real OPC UA server (Milo) and a real broker
(HiveMQ Community Edition) embedded in the tests, because Maven runs in a container without access
to Docker. `scripts/e2e-gateway.sh` repeats the important part with the packaged jars and Mosquitto,
with password and TLS, and checks that the messages published and received match one by one.
