# ADR-0013: Composición multipista

Estado: Aceptada. Fecha: 2026-12-07. Amplía ADR-0001 y ADR-0002 para la Fase 2.

## Contexto

La Fase 2 pide pistas de video, imagen, texto y audio; capas, PiP y pantalla dividida;
transformaciones; fondos; audio con volumen y fundidos. Media3 1.11.1 ofrece (comprobado con
`javap` sobre los artefactos del caché de Gradle):

- `Composition.Builder(List<EditedMediaItemSequence>)` con `setVideoCompositorSettings` y
  `setEffects` (efectos de composición). `CompositionPlayerInternal.setCompositionInternal`
  pasa los efectos de video y audio de la composición al grafo de preview, así que preview y
  export aplican lo mismo.
- `VideoCompositorSettings.getOverlaySettings(inputId, presentationTimeUs)` con
  `StaticOverlaySettings` (opacidad, escala, rotación, anclas).
- `MatrixTransformation`, `ScaleAndRotateTransformation`, `Crop` y `Presentation`.
- `GainProcessor` con `DefaultGainProvider.Builder(gain).addFadeAt(posUs, durUs, fade)` y los
  fundidos `FADE_IN_LINEAR` y `FADE_OUT_LINEAR`.
- `GaussianBlur(sigma)`, `OverlayEffect` y `CanvasOverlay.onDraw(canvas, presentationTimeUs)`.

## Decisión

Modelo (esquema 2, la migración desde 1 solo cambia el número):

- `TrackKind` pasa a `VIDEO`, `AUDIO` y `TEXT`. La primera pista de video es la principal
  (magnética, con transiciones). Las demás pistas son libres: cada clip tiene su posición, no se
  reacomodan y no admiten transiciones. Orden de dibujo: el de la lista de pistas; las pistas de
  video posteriores quedan encima y el texto siempre encima del video.
- `Clip` gana `transform` (posición en coordenadas normalizadas del lienzo, escala, rotación,
  volteos, recorte y opacidad, todos `AnimatedValue` constantes en esta fase para que la Fase 3
  añada keyframes sin migrar), `fadeInUs`, `fadeOutUs` y `text` (solo en pistas de texto, sin
  medio).
- `Project` gana `background`: sólido, degradado lineal o desenfoque del propio clip.

Compilación (sigue siendo la única puerta entre modelo y Media3):

- Cada pista de video visible se compila en uno o dos carriles (dos solo si tiene
  transiciones, ADR de Fase 1). Las secuencias de video van primero, de arriba abajo, y el
  compositor dibuja el índice 0 encima. Las pistas de audio van al final como secuencias solo de
  audio para no alterar los índices del compositor.
- Las transformaciones se aplican por clip como efectos de matriz después de ajustar al
  lienzo; fuera del cuadro transformado el píxel queda transparente y el compositor mezcla por
  alfa (la cortinilla de la Fase 1 ya depende de esa mezcla).
- Volumen y fundidos de cada clip, y el fundido de audio durante una transición, con
  `GainProcessor` por `EditedMediaItem`.
- Fondo sólido y degradado: efecto de composición que rellena donde el alfa es menor que 1.
  Fondo desenfocado: la pista principal se compila otra vez debajo con
  `Presentation` en modo recortar y `GaussianBlur`; cuesta un decodificador más por carril y
  solo se paga si se elige ese fondo.
- Texto: efecto de composición `OverlayEffect` con un `CanvasOverlay` que dibuja los clips de
  texto activos en cada cuadro con `android.graphics`, sin fuentes descargadas.

## Consecuencias

- Toda composición con más de una secuencia de video usa el grafo de varias entradas y, por la
  PoC 1, el preview crea un reproductor nuevo en cada salto. Las pistas de audio y el texto no
  cuentan como secuencias de video.
- Las suposiciones de transparencia y de base de tiempos de los efectos de composición se
  comprueban con pruebas instrumentadas que leen píxeles del archivo exportado.
- Los modos de fusión (multiplicar, pantalla, etc.) necesitan un compositor propio porque el de
  Media3 solo mezcla por alfa; se pasan a la Fase 3 junto al catálogo de shaders.
