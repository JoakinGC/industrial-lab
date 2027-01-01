# industrial-lab

**Una estación de bombeo que se avería cuando se lo pides**, para ver qué hace una cadena OPC UA →
MQTT → alarmas cuando un sensor se congela, una bomba se dispara o el broker desaparece, sin tener
un PLC en la mesa.

![Panel del simulador con cuatro fallos activos](docs/screenshots/simulator-1440-dark.png)

Son tres aplicaciones pequeñas, que funcionan juntas o por separado:

- **[simulator](simulator/README.md)**: depósito y dos bombas por OPC UA y Modbus TCP, con fallos
  inyectables desde un panel web o por HTTP.
- **[gateway](gateway/README.md)**: pasarela OPC UA → MQTT 5 que guarda en disco lo que aún no puede
  enviar.
- **[alarms](alarms/README.md)**: reglas, reconocimiento, silencios y escalado; avisos al registro,
  a un webhook o a Telegram.

Es una herramienta de desarrollo y pruebas con datos inventados. **No es un sistema de seguridad,
no debe controlar una planta real y no se ha usado en producción.**

## Arrancar

Solo hace falta Docker con Compose.

```sh
docker compose up --build        # o scripts/demo.sh, que espera e imprime las direcciones
```

Simulador en <http://127.0.0.1:8091>, alarmas en <http://127.0.0.1:8092> y pasarela en
<http://127.0.0.1:8093>. MQTT en `127.0.0.1:1884`, OPC UA en `opc.tcp://127.0.0.1:4840` y Modbus en
`127.0.0.1:5020`; todo se publica solo en `127.0.0.1`. `docker compose down` para y conserva los
datos; con `--volumes` los borra. Los ajustes opcionales están en [.env.example](.env.example).

Si Compose falla con `fork/exec …/docker-buildx: no such file or directory`, hay un enlace roto en
`~/.docker/cli-plugins`: bórralo o antepón `COMPOSE_BAKE=false` a la orden.

## Demo rápida

1. En el simulador, pon las bombas en **Manual**, inyecta **Disparo de bomba** en la bomba 1 y pulsa
   **Arrancar**.
2. `docker compose exec broker mosquitto_sub -v -t lab/demo/PumpStation1/Pump1/Command -t lab/demo/PumpStation1/Pump1/Running`
   enseña lo que ve un SCADA: orden `true`, marcha `false`.
3. En las alarmas aparece «Bomba 1 ordenada pero parada»: reconócela.
4. `docker compose stop broker`: la pasarela acumula mensajes y las alarmas siguen funcionando.
   `docker compose start broker`: se envían en orden.

El guion completo de tres minutos y las decisiones técnicas están en el [README en inglés](README.md).

## Pruebas

`scripts/mvn.sh clean verify` (Java), `npm run lint && npm run typecheck && npm test && npm run e2e`
en cada `ui/`, `scripts/e2e-gateway.sh`, `scripts/e2e-alarms.sh`, `scripts/e2e-all.sh` (todo sobre
Compose) y `scripts/soak.sh 10` (resistencia, con la duración en minutos).

## Límites

- Sin autenticación ni cifrado: por eso solo escucha en `127.0.0.1`.
- Una sola planta inventada; no se ha probado con un PLC real ni con un servidor OPC UA comercial.
- Lo que ocurre mientras no hay conexión con la planta no se ve. Un sensor congelado parece sano.
- Probado durante minutos, no durante días.

## Licencia

El [simulador](simulator/LICENSE) es de código abierto (MIT). Todo lo demás, incluidas la pasarela y
las alarmas, tiene todos los derechos reservados: se puede leer y probar, pero otros usos necesitan
permiso. Detalles en [LICENSE.md](LICENSE.md).
