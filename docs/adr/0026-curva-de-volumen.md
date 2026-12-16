# ADR-0026: Curva de volumen en la línea de tiempo

Estado: Aceptada. Fecha: 2026-12-16. Posterior a la Fase 6.

## Contexto

El volumen del clip ya es animable con keyframes (ADR-0018) y el motor lo aplica en la vista
previa y en el export, pero solo se edita desde el panel Volumen: llevar el cabezal, poner un
keyframe y mover un deslizador. Premiere Pro y Final Cut Pro dibujan una línea de volumen sobre
la onda del clip, con puntos que se crean con un clic y se arrastran.

Los carriles de las pistas libres miden 34 dp de alto; un punto arrastrable necesita 48 dp de
área táctil, así que la línea no cabe dentro del carril con precisión.

## Decisión

- Modo Curva: un botón en la barra de los clips con sonido abre el panel Curva de volumen.
  Mientras está abierto, la línea de tiempo crece hasta al menos 164 dp y dibuja sobre el clip
  seleccionado una banda ampliada con su onda, la línea de volumen, los puntos y las asas de
  fundido. Lo demás se atenúa. El clip no se mueve ni se recorta con los gestos normales; el
  desplazamiento, el cabezal y el zoom siguen igual.
- Gestos: un toque sobre la línea añade un punto con el volumen que la curva ya tiene ahí;
  arrastrar un punto cambia su volumen y su tiempo, sin pasar a sus vecinos; un doble toque lo
  quita; las asas de las esquinas superiores cambian los fundidos de entrada y salida. Cada
  arrastre es un solo paso de deshacer. El punto se pega a 0 dB con vibración y al cabezal.
- Escala vertical en dB, de −40 dB (abajo, silencio) a +6 dB (el máximo del modelo, 200 %), con
  una guía en 0 dB. Mientras se arrastra se muestra la lectura en dB y en porcentaje.
- El modelo no cambia: los puntos son los keyframes de `Clip.volume` en tiempo de clip y los
  fundidos, `fadeInUs` y `fadeOutUs`. Todo se guarda con `SetClipAudio`, igual que el panel
  Volumen. Entre puntos el motor interpola la ganancia lineal, como hasta ahora.
- La lógica (escala, edición de puntos y fundidos) vive en `VolumeCurve`, sin Compose, y se prueba
  en JVM.

## Consecuencias

- Las curvas Bézier entre puntos que ya admite el modelo no se editan desde la línea; se pueden
  añadir después con un toque largo sobre el tramo.
- La línea de tiempo cambia de alto al entrar y salir del modo, lo que mueve un poco la vista
  previa mientras está abierto.
- `VolumeCurveTest` (JVM) cubre la escala, el pegado a 0 dB, añadir, mover y quitar puntos y los
  fundidos; `MixerExportTest` mide en el export un clip con puntos y una captura de referencia
  guarda el modo Curva.
