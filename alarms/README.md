# Alarm engine

Reads **OPC UA** tags, judges them with rules written in YAML and keeps the life of each alarm:
raised, acknowledged, back to normal, closed. It tells people through the log, a webhook and
Telegram, and escalates what nobody acknowledges.

> This is a development and testing tool. **It is not a safety system**: it must not protect people
> or equipment, nor be the only way to learn that something is wrong. The default rules are for an
> invented plant, the one of the [simulator](../simulator).

## Run it

The whole laboratory starts with `docker compose up --build` from the root (see the
[main README](../README.md)). To work on this application alone:

Only Docker is needed; Maven and Java 21 run in a container.

```sh
scripts/mvn.sh package      # `verify` adds the integration tests
scripts/run-simulator.sh    # each in its own terminal
scripts/run-alarms.sh       # Ctrl+C to stop

# Trip a pump, order it to run, and acknowledge the alarm
curl -X POST localhost:8091/api/faults -H 'Content-Type: application/json' \
  -d '{"type":"PUMP_TRIP","target":"PumpStation1.Pump1"}'
curl -X POST localhost:8091/api/tags/PumpStation1.Pump1.Command \
  -H 'Content-Type: application/json' -d '{"value":true}'
curl -s localhost:8092/api/alarms
curl -X POST localhost:8092/api/alarms/1/acknowledge \
  -H 'Content-Type: application/json' -d '{"by":"Ana","comment":"on my way"}'

# Half an hour without notices of one rule; the alarm is still recorded
curl -X POST localhost:8092/api/silences -H 'Content-Type: application/json' \
  -d '{"ruleId":"pump1-not-running","durationMinutes":30,"reason":"maintenance","by":"Ana"}'
```

The HTTP API is in [docs/SPEC.md](../docs/SPEC.md). Whatever is in `alarms/ui/dist` when it is built
is served at `/`. Data is kept in `data/alarms/alarms.db`.

## Web panel

In Spanish, served at `http://127.0.0.1:8092/`: the open alarms in the order to attend them, with
acknowledgement and silences, the history, the rules and the notices of each channel. The name typed
is remembered in the browser. It is built from [ui/](ui) and needs Node 22. In development the Vite
proxy keeps the `Host` header (`changeOrigin: false`); otherwise every action would get a 403.

```sh
scripts/build-ui.sh alarms && scripts/mvn.sh package   # panel inside the jar
cd alarms/ui && npm run dev                  # development, proxying to 127.0.0.1:8092
npm run lint && npm run typecheck && npm test   # panel checks
npm run e2e          # browser test against the packaged jars; it starts and stops the
                     # simulator and the alarms itself (ports 4840, 8091 and 8092 free)
npm run screenshots  # refreshes docs/screenshots
```

## Rules

The [default settings](src/main/resources/application.yml) watch the whole simulated station. For
your own, write only what changes and pass the file in `ALARMS_CONFIG`; the lists of tags and of
rules are replaced as a whole. Invalid settings stop the start with a list of what is wrong.

```yaml
alarms:
  rules:
    - { id: level-high, type: HIGH, tag: PumpStation1.Tank.Level, threshold: 90, hysteresis: 3,
        activation-delay: 5s, normalization-delay: 10s, priority: HIGH, message: Tank level high }
    - { id: pump1-stopped, type: BOOLEAN, tag: PumpStation1.Pump1.Running, active-when: false,
        only-while: { tag: PumpStation1.Pump1.Command, value: true },
        activation-delay: 3s, priority: CRITICAL, message: Pump 1 does not run, escalate-after: 5m }
```

| Type | Alarm when |
|---|---|
| `HIGH`, `LOW` | the value reaches `threshold`; it ends beyond `hysteresis` |
| `BOOLEAN` | the value is `active-when` |
| `BAD_QUALITY` | the server gives the tag any quality but good, or it cannot be read |
| `NO_COMMUNICATION` | there is no contact with the server; it has no `tag` |

Priorities are `LOW`, `MEDIUM`, `HIGH` and `CRITICAL`. `only-while` adds a condition to the first
three types. `escalate-after: 0s` means never.

## States

| | Condition met | Condition over | Acknowledge |
|---|---|---|---|
| `ACTIVE_UNACKED` | | `NORMAL_UNACKED` | `ACTIVE_ACKED` |
| `ACTIVE_ACKED` | | `CLOSED` | no change |
| `NORMAL_UNACKED` | `ACTIVE_UNACKED` | | `CLOSED` |
| `CLOSED` | a new alarm | | error 409 |

- **Back before being acknowledged:** the same alarm, with one more in `occurrences` and no new
  notice. A rule never has two open alarms.
- **Acknowledged twice:** the first name, time and comment stay.
- **Unreliable value** (quality not good, or nothing received yet): it neither raises nor ends an
  alarm. A wait to raise one goes on, but only a good value completes it; a wait to return to normal
  starts again.
- **Lost communication:** one alarm, `NO_COMMUNICATION`. The others stay as they were, because
  nothing is known of them.
- **Restart:** open alarms, silences, escalations and the queue of notices go on where they were.
  Only the delays that were running start again. If the rule of an open alarm has been removed, the
  alarm returns to normal, to be acknowledged or closed.
- **Silence:** it needs an end (24 h at most by default) and a reason. If the alarm is still active
  and unacknowledged when it ends, it is notified then; what came and went meanwhile is only
  recorded.
- **Escalation:** one more notice, to every channel whatever its `min-priority`, when nobody has
  acknowledged in `escalate-after` since the first one, even if the alarm is already back to normal.

## Notices

Each channel has its own queue on disk and its own thread, so one that is down delays nobody.
Secrets come from the environment, and are never logged, stored or shown in the API:

| Variable | |
|---|---|
| `ALARMS_WEBHOOK_URL` | where to post JSON; without it there is no webhook |
| `ALARMS_WEBHOOK_TOKEN` | optional, sent as `Authorization: Bearer` |
| `ALARMS_TELEGRAM_TOKEN`, `ALARMS_TELEGRAM_CHAT_ID` | Telegram is off unless both are given |

- **Retries:** 10 attempts by default, waiting from 5 s to 5 min. The result of each notice is in
  `/api/notices`.
- **Floods:** after 5 notices in 30 s, the rest are told in one summary every 30 s. `CRITICAL` ones
  are never grouped and go first.
- **At least once:** if the process dies between sending a notice and recording it, that notice is
  sent again. The webhook gets the same `id` and `Idempotency-Key`; Telegram has nothing like it.
- Redirects are not followed, and each attempt has 10 s in all.

A change of an alarm and its notice are written to disk before anybody is told, with SQLite in WAL
mode and `synchronous=FULL`: they survive a sudden death and, if the disk is honest, a power cut.
SQLite was chosen over H2 for that well-defined durability, and because any tool can open the file.

## Limits

- No users: the name in an acknowledgement is whatever was typed. That is why it only listens on
  `127.0.0.1`. Other web sites are kept out by checking `Host`, `Origin` and the type of the content.
- What happens in the plant while there is no connection, or while the application is stopped, is
  not seen. Neither is a frozen sensor, whose value looks good.
- There is no notice when an alarm returns to normal or is acknowledged.
- Nobody watches this application. If it stops there are no alarms: monitor `/actuator/health`.
- One process for each database file. Closed alarms are deleted after `alarms.retention` (365 days);
  open ones never.
- After 100 occurrences, an oscillating alarm keeps counting but does not add to its history.
- OPC UA with security policy None and anonymous only.

## Tests

`scripts/mvn.sh verify` runs the engine with a clock moved by the tests, and the whole application
against a real OPC UA server and a local HTTP server that plays the webhook and Telegram.
`scripts/e2e-alarms.sh` repeats the important part with the packaged jars of the simulator and the
alarms. Nothing is ever sent outside the machine.
