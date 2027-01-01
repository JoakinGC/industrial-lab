# Validación: ¿alguien lo usaría?

El objetivo no es convencer a nadie, sino averiguar si el problema existe, para quién y cuánto
pesa. Que a alguien le parezca bonito no cuenta.

## A quién enseñarlo

Perfiles, por orden de probabilidad de que les sirva:

1. **Integradores de automatización** que conectan PLC con SCADA, MQTT o la nube y tienen que probar
   averías antes de ir a la instalación.
2. **Quien programa pasarelas, paneles o alarmas** sobre OPC UA o Modbus y no tiene hardware con el
   que provocar fallos.
3. **Técnicos de mantenimiento o automatización** de instalaciones pequeñas (agua, riego,
   industria local) que sufren alarmas que no llegan o que llegan a montones.
4. **Profesorado y alumnado** de automatización, para practicar diagnóstico. Sirve para saber si es
   útil; difícilmente para saber si alguien pagaría.

Conviene empezar por gente con un proyecto entre manos, no por quien solo opina sobre herramientas.

## Ocho preguntas

Primero las preguntas y después, si acaso, la demo: al revés, las respuestas se amoldan a lo que se
ha visto. Se pregunta por lo que ya ha pasado, no por lo que harían.

1. Cuéntame la última vez que lo que se veía en pantalla no era lo que pasaba en la instalación.
   ¿Cómo os disteis cuenta?
2. ¿Qué hicisteis entonces, quién intervino y cuánto duró?
3. Antes de poner en marcha un cambio en el SCADA, la pasarela o las alarmas, ¿cómo lo probáis?
4. ¿Qué es lo último que solo descubristeis en la instalación, ya en marcha?
5. ¿Qué habéis usado o buscado para simular una planta o sus fallos? ¿Qué pasó con ello?
6. ¿Qué os costó ese último problema: horas, desplazamientos, paradas?
7. La última vez que incorporasteis una herramienta de desarrollo o de pruebas, ¿quién lo decidió,
   de dónde salió el dinero y cuánto tardó?
8. ¿Qué tenéis ahora entre manos donde esto importe? (Si la respuesta es «nada», también sirve.)

No preguntar «¿te parece útil?», «¿lo usarías?» ni «¿cuánto pagarías?»: casi siempre se responde
por cortesía. Apuntar las respuestas con sus palabras.

**Señales que cuentan:** pide probarlo con su propio servidor o proyecto, dedica una tarde, cuenta
un caso concreto con su coste, presenta a otra persona con el mismo problema, pregunta por
condiciones o precio sin que se lo ofrezcan. **No cuentan:** «qué interesante», una estrella en el
repositorio, «avísame cuando esté».

## Mensajes para foros

Muchas comunidades limitan o prohíben la autopromoción. Antes de publicar: leer las normas, usar el
hilo semanal o la sección de proyectos si la hay, preguntar a la moderación si no está claro, decir
que es propio, publicar en un sitio cada vez y contestar. Si las normas no admiten enlaces, se
quita el enlace y se ofrece a quien lo pida.

### Español

> **¿Cómo probáis qué pasa cuando falla un sensor o se cae el broker?**
>
> Cuando tocáis el SCADA, una pasarela o las alarmas, ¿cómo comprobáis los casos malos (sensor
> congelado, calidad mala, corte de comunicación, avalancha de alarmas) antes de ir a planta?
>
> Para probarlo yo he hecho un pequeño laboratorio que simula una estación de bombeo por OPC UA y
> Modbus y deja provocar esos fallos (es proyecto propio, de pruebas, no para controlar nada real).
> Me interesa más saber cómo lo hacéis vosotros que enseñarlo; si a alguien le sirve verlo, paso el
> enlace.

### English

> **How do you test what happens when a sensor freezes or the broker goes away?**
>
> When you change a SCADA screen, a gateway or an alarm setup, how do you check the bad cases
> (frozen sensor, bad quality, lost link, alarm flood) before touching the site?
>
> I built a small lab for this: a simulated pumping station over OPC UA and Modbus where you can
> inject those faults. It is my own project, a testing tool and not something to control a plant
> with. I am more interested in how you do it today than in showing it; happy to share the link if
> anyone wants it.

## Registro

Una línea por conversación, sin datos personales en el repositorio: fecha, perfil, el caso que
contó, su coste si lo dijo, y si pidió probarlo (sí o no).

## Criterio de decisión

**Si un mes después de enseñarlo por primera vez nadie quiere probarlo con un proyecto real, se
queda como pieza de portafolio** y no se le añaden funciones pensando en clientes. «Querer probarlo
con un proyecto real» es pedir conectarlo a su propio servidor o usarlo en un trabajo que ya tiene,
y ponerle fecha.

Si alguien lo pide, lo siguiente que se construye es lo que esa persona necesite para conectarlo, no
lo que parezca que falta.
