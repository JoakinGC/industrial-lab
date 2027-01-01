# industrial-lab: especificación común

Tres aplicaciones independientes en un monorepo. Interfaz de usuario en español; código, nombres e identificadores en inglés; README en inglés.

| Carpeta | Aplicación | HTTP | Otros puertos |
|---|---|---|---|
| `simulator/` | Simulador de plantas con inyección de fallos | 8091 | OPC UA 4840, Modbus TCP 5020 |
| `gateway/` | Pasarela OPC UA -> MQTT | 8093 | cliente MQTT |
| `alarms/` | Motor de alarmas y avisos | 8092 | cliente OPC UA |

Broker MQTT de desarrollo: Mosquitto en 1884. Todos los puertos se publican SOLO en 127.0.0.1.

Con Docker Compose (`docker compose up --build`) las aplicaciones escuchan en la interfaz de su contenedor y el equipo publica esos mismos puertos, todos solo en 127.0.0.1. El servidor OPC UA anuncia `127.0.0.1`, que es lo que necesita un cliente del equipo; la pasarela y las alarmas no hacen caso de lo anunciado y usan la dirección configurada (`opc.tcp://simulator:4840`). Un cliente en otro contenedor que sí siga lo anunciado necesita `SIMULATOR_OPCUA_ADVERTISED_HOST=simulator`.

## Protección frente a otras webs
No hay usuarios, así que cualquier página abierta en el navegador del equipo podría intentar llamar a las API. Las tres aplicaciones se protegen igual:

| | simulador y alarmas | pasarela (solo lectura) |
|---|---|---|
| `Host` fuera de la lista permitida (*DNS rebinding*) | 403 en todo, también lecturas | 403 |
| Acción (todo lo que no sea `GET`, `HEAD`, `OPTIONS`) con un `Origin` distinto del `Host` | 403 | no tiene acciones |
| `POST` sin `Content-Type: application/json`, **también sin cuerpo** | 415 | no tiene acciones |

- La lista es `simulator.allowed-hosts`, `gateway.allowed-hosts` o `alarms.allowed-hosts`: nombres sin puerto; por defecto `127.0.0.1`, `localhost` y `[::1]`.
- El `POST` sin cuerpo también lo exige porque un formulario o un `fetch` sin permiso de otra web pueden enviarlo, pero no con ese tipo de contenido: para eso el navegador pregunta antes (*preflight*) y no hay CORS. `DELETE` siempre se pregunta antes, así que no lo necesita.
- Un programa que no es un navegador no manda `Origin` y no se ve afectado, salvo por tener que declarar el tipo en los `POST`: `curl -X POST -H 'Content-Type: application/json' …`.
- En desarrollo, el proxy de Vite tiene que conservar el `Host`: `proxy: { '/api': { target: 'http://127.0.0.1:8092', changeOrigin: false } }`. La forma corta, `'/api': 'http://…'`, lo cambia y las acciones darían 403.

## Tecnología
Java 21, Spring Boot 4.2.x, Maven (módulo por aplicación, POM padre en la raíz), Eclipse Milo 1.2.x para OPC UA, `com.digitalpetri.modbus` 2.2.x para Modbus. Paneles con React + TypeScript + Vite en `<app>/ui`, servidos por Spring Boot en producción. Sin base de datos salvo H2/SQLite en `alarms`. Paquete raíz `dev.industriallab`.
Las versiones de librería se comprueban en su documentación o en Maven Central, no de memoria.

## Planta simulada: estación de bombeo `PumpStation1`
Modelo físico sencillo y determinista (semilla y reloj inyectables): caudal de entrada variable -> depósito -> dos bombas -> salida.
Namespace OPC UA `urn:industrial-lab:plant`; NodeId de tipo string. El índice del namespace no es fijo: el cliente lo resuelve por URI.
Endpoint `opc.tcp://127.0.0.1:4840`, política de seguridad None y usuario anónimo.

| NodeId | Tipo | Unidad | Escritura | Modbus |
|---|---|---|---|---|
| `PumpStation1.Tank.Level` | Double | % | no | input reg 0 (x100) |
| `PumpStation1.Tank.Temperature` | Double | °C | no | input reg 1 (x100) |
| `PumpStation1.Inflow` | Double | m3/h | no | input reg 2 (x10) |
| `PumpStation1.Outflow` | Double | m3/h | no | input reg 3 (x10) |
| `PumpStation1.Pressure` | Double | bar | no | input reg 4 (x100) |
| `PumpStation1.Pump1.Running` / `Pump2.Running` | Boolean | | no | discrete in 0 / 1 |
| `PumpStation1.Pump1.Command` / `Pump2.Command` | Boolean | | sí | coil 0 / 1 |
| `PumpStation1.Pump1.Current` / `Pump2.Current` | Double | A | no | input reg 5 / 6 (x100) |
| `PumpStation1.AutoMode` | Boolean | | sí | coil 2 |

En automático las bombas arrancan y paran por nivel con histéresis: Pump1 arranca al 70 % y para al 30 %; Pump2 (reserva) arranca al 85 % y para al 50 %. Una orden manual escrita en automático se acepta y dura hasta el siguiente umbral.
Registros Modbus de 16 bits sin signo. Modbus no tiene calidad: leer una etiqueta con calidad Bad devuelve la excepción 04; una dirección sin etiqueta, la 02.

## Fallos inyectables
`SENSOR_FREEZE` (valor congelado), `SENSOR_NOISE` (ruido), `BAD_QUALITY` (StatusCode Bad), `DELAY` (valores retrasados N ms), `CONNECTION_DROP` (corta las conexiones OPC UA y Modbus durante N s), `PUMP_TRIP` (la bomba no arranca aunque se ordene), `ALARM_FLOOD` (oscilación rápida alrededor de los umbrales). Cada uno con objetivo, duración opcional y parámetros. Los fallos no alteran el estado físico real salvo PUMP_TRIP.

Cuerpo de `POST /api/faults`: `{"type","target","durationSeconds"?,"parameters"?}`.

| Tipo | `target` | `parameters` |
|---|---|---|
| `SENSOR_FREEZE`, `BAD_QUALITY` | etiqueta o `*` | |
| `SENSOR_NOISE` | etiqueta Double o `*` | `stdDev` |
| `DELAY` | etiqueta o `*` | `delayMs` (obligatorio, 1 a 300000) |
| `CONNECTION_DROP` | `OPCUA`, `MODBUS` o `*` (por defecto) | |
| `PUMP_TRIP` | `PumpStation1.Pump1` o `PumpStation1.Pump2` | |
| `ALARM_FLOOD` | etiqueta Double o `*` | `periodMs`; con una sola etiqueta, también `threshold` y `amplitude` |

Con calidad Bad el valor es nulo. `DELAY` conserva la marca de tiempo original de la muestra.

## API HTTP del simulador
- `GET /api/state`: valores, calidad, marca de tiempo y fallos activos
- `GET /api/stream`: lo mismo por SSE, 1 vez por segundo
- `GET /api/faults`, `POST /api/faults`, `DELETE /api/faults/{id}`, `DELETE /api/faults`
- `POST /api/tags/{tag}`: escribe una etiqueta escribible; cuerpo `{"value":true}`
- `POST /api/recordings/start|stop`, `GET /api/recordings`, `POST /api/recordings/{id}/replay`, `POST /api/recordings/replay/stop`: sin cuerpo, pero con `Content-Type: application/json`
- `GET /actuator/health`

Estado: `{"timestamp","mode":"LIVE|REPLAY","tags":[{"tag","type","unit","writable","value","quality":"GOOD|BAD","sourceTimestamp","actualValue"}],"faults":[{"id","type","target","parameters","startedAt","expiresAt"}],"links":{"OPCUA":"UP|DOWN","MODBUS":"UP|DOWN"},"recordingId","replay":{"id","speed","positionMs","durationMs"}}`. `value` es lo que ven los clientes; `actualValue`, el valor sin fallos. `recordingId` y `replay` son nulos si no hay. En SSE cada evento es ese objeto, sin nombre de evento.
Grabación: `{"id","startedAt","durationMs","sizeBytes","active"}`. `replay` acepta `?speed=` (0.1 a 100). Durante una reproducción la planta se pausa y no admite escrituras.
Errores: `application/problem+json` con la explicación en `detail`. 400 petición incorrecta, 403 etiqueta de solo lectura, host u origen no permitido, 404 no existe, 409 incompatible con el estado actual, 415 si un `POST` no declara JSON.

## Pasarela
Se suscribe a nodos OPC UA configurados en YAML y publica JSON por MQTT 5 en `lab/{site}/{tag}`. Reconexión automática en ambos lados, buffer acotado en disco, Last Will, API y panel de estado. TLS y usuario/contraseña de MQTT por variables de entorno.

### Mensajes MQTT
- `lab/{site}/{tag}`: `{"value","quality","sourceTimestamp","unit"}`, retenido y con QoS 1. `{tag}` es el NodeId de la planta con barras en lugar de puntos, por ejemplo `lab/demo/PumpStation1/Tank/Level`; así se puede pedir una parte con `lab/demo/PumpStation1/Tank/#`. `quality` es `GOOD|UNCERTAIN|BAD`; con `BAD`, `value` es nulo. `unit` es nulo si no hay.
- `lab/{site}/$status`: `{"state":"ONLINE|OFFLINE","opcua":"UP|DOWN|UNKNOWN","timestamp"}`, retenido. Es también el Last Will, `{"state":"OFFLINE","opcua":"UNKNOWN","timestamp":null}`.
- Solo se publica cuando cambia el valor o la calidad.

Un valor es fiable si su `quality` es `GOOD` **y** el último `$status` es `ONLINE`: si la pasarela muere, los valores retenidos se quedan como estaban y solo cambia `$status`. Si se pierde OPC UA, la pasarela publica cada etiqueta con `BAD`, valor nulo y la hora en que lo detectó, y `$status` con `opcua: DOWN`.
Entrega al menos una vez y en orden. Tras un corte pueden repetirse mensajes: son iguales byte a byte, así que se reconocen por el tema y el contenido. `$status` no pasa por el buffer; mientras se reenvía lo pendiente, los datos llegan con su hora original.

### API HTTP de la pasarela
- `GET /api/status`: estado completo
- `GET /api/stream`: lo mismo por SSE, 1 vez por segundo y sin nombre de evento
- `GET /actuator/health`: `DOWN` solo si falla la propia pasarela, no si faltan el servidor o el broker

```
{"timestamp","startedAt","site",
 "links":{"OPCUA":LINK,"MQTT":LINK},
 "messages":{"published","buffered","discarded"},
 "buffer":{"sizeBytes","maxBytes"},
 "tags":[{"tag","label","topic","nodeId","namespaceUri","unit","samplingIntervalMs","value","quality","sourceTimestamp","error"}],
 "lastError":ERROR}
LINK  = {"status":"UP|DOWN","endpoint","since","reconnections","lastError":ERROR}
ERROR = {"source":"OPCUA|MQTT|BUFFER","message","timestamp"} o nulo
```
- `messages`: `published` (confirmados por el broker) y `discarded` se cuentan desde el arranque; `buffered` es lo que espera confirmación ahora, y con el broker conectado es normal que oscile entre 0 y unos pocos. `$status` no se cuenta.
- `buffer.sizeBytes`: lo que ocupan los mensajes pendientes.
- `tags`: en el orden de la configuración. `tag` lleva puntos, como en la planta; `label` es un nombre para personas, o nulo. `value`, `quality` y `sourceTimestamp` son lo último recibido de OPC UA, esté enviado o no; nulos hasta que se sabe algo. `value` puede ser número, booleano, texto, lista o nulo. `error` explica por qué no se puede leer la etiqueta, o es nulo.
- `since`: desde cuándo está en ese estado; nulo si nunca ha conectado. `reconnections`: veces que ha vuelto tras haber estado conectado.
- `lastError`: el más reciente. Se conserva, con su hora, aunque ya esté resuelto: para saber si hay un problema ahora se mira `status`.

## Alarmas
Reglas en YAML con histéresis, retardos y prioridad; ciclo de vida con reconocimiento, escalado y silencios; avisos por registro local, webhook y Telegram. Base de datos SQLite en `data/alarms/`. El comportamiento en los casos difíciles está en `alarms/README.md`.

- Tipos de regla: `HIGH`, `LOW`, `BOOLEAN`, `BAD_QUALITY`, `NO_COMMUNICATION`. Prioridades, de menor a mayor: `LOW`, `MEDIUM`, `HIGH`, `CRITICAL`.
- Estados: `ACTIVE_UNACKED` (activa sin reconocer), `ACTIVE_ACKED` (activa reconocida), `NORMAL_UNACKED` (normalizada sin reconocer), `CLOSED` (cerrada). Abierta es cualquiera que no esté cerrada. Cada regla tiene como mucho una alarma abierta.
- Solo un valor `GOOD` activa o normaliza una alarma de proceso.

### API HTTP de las alarmas
Consultas:
- `GET /api/status`: estado completo; lo que necesita la pantalla principal
- `GET /api/stream`: lo mismo por SSE, 1 vez por segundo y sin nombre de evento
- `GET /api/alarms`: alarmas abiertas, `[ALARM]`, primero las más prioritarias y, a igualdad, las más recientes
- `GET /api/alarms/{id}`: `{"alarm":ALARM,"events":[EVENT],"notices":[NOTICE]}`, abierta o cerrada
- `GET /api/history`: `PAGE` de `ALARM`, abiertas y cerradas, la más reciente primero. Filtros opcionales: `state` y `priority` (se pueden repetir), `ruleId`, `tag`, `from` (incluido) y `to` (no incluido), sobre `raisedAt` y en ISO 8601 con zona
- `GET /api/rules`: `[RULE]`, en el orden de la configuración
- `GET /api/silences`: `PAGE` de `SILENCE`, todos los que ha habido, el último primero; filtro `ruleId`. Los vigentes están en el estado
- `GET /api/notices`: `PAGE` de `NOTICE`, el último primero. Filtros: `status` (se puede repetir), `channel`, `alarmId`
- `GET /actuator/health`: `DOWN` solo si falla la propia aplicación, no si faltan la planta o un canal

Acciones:
- `POST /api/alarms/{id}/acknowledge` con `{"by","comment"?}`: devuelve `ALARM`. Reconocer otra vez una abierta no cambia nada y devuelve quién lo hizo primero; una cerrada da 409
- `POST /api/silences` con `{"ruleId","durationMinutes","reason","by"}`: 201 y `SILENCE`. Sustituye al vigente de esa regla, si lo hay. Duración de 1 minuto a `alarms.max-silence` (24 h)
- `POST /api/silences/{id}/end` con `{"by"}`: devuelve `SILENCE`; 409 si ya había terminado

`by` tiene hasta 80 caracteres en una línea; `comment` y `reason`, hasta 500. Las páginas se piden con `page` (desde 0) y `size` (1 a 200, por defecto 50).

```
STATUS  = {"timestamp","startedAt","links":{"OPCUA":LINK},
           "counts":{"ACTIVE_UNACKED","ACTIVE_ACKED","NORMAL_UNACKED"},
           "alarms":[ALARM],"silences":[SILENCE],"channels":[CHANNEL],
           "tags":[{"tag","unit","value","quality","sourceTimestamp","error"}],
           "databaseError":ERROR}
ALARM   = {"id","ruleId","type","tag","unit","threshold","priority","message","state",
           "raisedAt","raisedValue","activatedAt","occurrences","normalizedAt",
           "acknowledgedAt","acknowledgedBy","acknowledgedComment","closedAt",
           "notifiedAt","escalatedAt","live":LIVE}
LIVE    = {"value","quality","condition","silencedUntil"}
EVENT   = {"at","type":"RAISED|REACTIVATED|NORMALIZED|ACKNOWLEDGED|NOTIFIED|ESCALATED",
           "state","value","by","detail"}
RULE    = {"id","type","tag","unit","threshold","hysteresis","activeWhen","onlyWhile":{"tag","value"},
           "activationDelayMs","normalizationDelayMs","escalateAfterMs","priority","message",
           "condition","pendingSince","alarmId","silence":SILENCE}
SILENCE = {"id","ruleId","reason","createdBy","createdAt","expiresAt","endedAt","endedBy"}
CHANNEL = {"name":"LOG|WEBHOOK|TELEGRAM","enabled","disabledReason","target","minPriority",
           "waiting","failed","lastDeliveryAt","lastError":ERROR}
NOTICE  = {"id","channel","kind":"RAISED|ESCALATED|SUMMARY","priority",
           "status":"PENDING|HELD|GROUPED|DELIVERED|FAILED","alarmId","summaryId","text",
           "createdAt","attempts","nextAttemptAt","finishedAt","lastError"}
PAGE    = {"items":[...],"page","size","total"}
LINK    = {"status":"UP|DOWN","endpoint","since","reconnections","lastError":ERROR}
ERROR   = {"message","timestamp"} o nulo
```
- Lo que no se aplica o no se sabe es nulo. Los datos de la regla en `ALARM` (umbral, prioridad, mensaje) son los que tenía al activarse.
- `raisedAt` es la primera activación y `activatedAt` la última; `occurrences` cuenta cuántas ha habido sin que nadie reconociera.
- `live` es lo que se sabe ahora de una alarma abierta; nulo en `/api/history` y en las cerradas. `condition` es `MET`, `NOT_MET` o `UNKNOWN`: con `UNKNOWN` no hay un dato fiable y la alarma se queda como estaba, algo que conviene mostrar. `silencedUntil` es nulo si no está silenciada.
- `notifiedAt`: cuándo pasó a los canales; nulo si hasta ahora ha estado silenciada. La entrega en cada canal está en los avisos.
- `pendingSince`: desde cuándo corre un retardo de activación o de normalización.
- `HELD` espera a un resumen; `GROUPED` ya va en el resumen `summaryId`; `FAILED` agotó los intentos. `lastError` de un aviso es un texto.
- `waiting` y `failed` son avisos de ese canal en la base de datos; `lastDeliveryAt` y `lastError`, desde el arranque. `lastError` se conserva aunque ya esté resuelto.
- `target` solo lleva el servidor, nunca la dirección completa, que puede ser secreta.

Errores: `application/problem+json` con la explicación, en inglés, en `detail`. 400 petición incorrecta, 403 origen no permitido, 404 no existe, 409 incompatible con el estado actual, 415 si una acción no llega como `application/json`, 503 si no se puede escribir en la base de datos (la acción no se ha hecho).

Las comprobaciones de `Host`, `Origin` y tipo de contenido son las de «Protección frente a otras webs».

### Webhook
`POST` con `application/json`: `{"id","kind","createdAt","text","alarm":ITEM,"summary":SUMMARY}`. En un resumen `alarm` es nulo; en el resto lo es `summary`. Cualquier respuesta 2xx vale como entrega. Un aviso puede llegar repetido, con el mismo `id` y la misma cabecera `Idempotency-Key`.

```
ITEM    = {"id","kind":"RAISED|ESCALATED","ruleId","type","priority","message","tag","value","unit","raisedAt","state"}
SUMMARY = {"total","active","byPriority":{"HIGH":3,...},"items":[ITEM],"omitted"}
```
`items` lleva las 20 más prioritarias y `omitted` dice cuántas faltan.

## Reglas de calidad y seguridad
- Pruebas automáticas de lo importante contra servidores reales locales, sin dormir tiempos fijos cuando se pueda esperar por condición.
- Nada de secretos en el repositorio. No se envían avisos reales en las pruebas: se usa un servidor HTTP falso.
- Sin autenticación en el MVP: por eso solo escucha en 127.0.0.1 por defecto, y se documenta.
- Es una herramienta de desarrollo y pruebas. No sustituye a un sistema de seguridad ni debe controlar una planta real; decirlo en los README.
- Solo datos inventados: ninguna planta, empresa ni cliente real.
