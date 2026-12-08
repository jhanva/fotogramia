# ADR-0015: Velocidad, rampas, congelar y reversa

Estado: Aceptada. Fecha: 2026-12-08. Bloque A de la Fase 3.

## Contexto

`Clip.speed` existe desde la Fase 0, pero el compilador rechaza cualquier valor distinto de 1.
La Fase 3 pide velocidad variable con rampas, congelar un cuadro y reproducir en reversa, igual
en la vista previa y en el export.

Media3 1.11.1 ofrece `EditedMediaItem.Builder.setSpeed(SpeedProvider)`. `CompositionPlayer` lo
aplica en todas las secuencias con `SpeedChangingMediaSource` y Transformer en el export, más
`SpeedChangingAudioProcessor` para el audio. El `SpeedProvider` es escalonado: una velocidad
constante hasta el siguiente cambio, con el tiempo contado desde el inicio del tramo recortado.
Media3 calcula la duración resultante sumando cada escalón con la velocidad en `float` y
redondeando hacia abajo (`SpeedProviderUtil.getDurationAfterSpeedProviderApplied`).
`SpeedParameters`, que permite conservar el tono, es `@ExperimentalApi`.

Media3 no reproduce hacia atrás.

## Decisión

Velocidad y rampas:

- `Clip.speed` sigue siendo la velocidad constante. `Clip.speedRamp` (`SpeedRamp`), opcional,
  la sustituye por una curva: puntos con posición relativa en el tramo de fuente (0 a 1) y
  velocidad, unidos con una transición suave. Hay rampas predefinidas (montaje, héroe, bala,
  acelerar, frenar) y la curva se edita moviendo sus puntos.
- `SpeedMap` (en `engine/model`) es la única fuente de verdad del tiempo: discretiza la curva en
  escalones de un cuadro de fuente a 30 fps, convierte entre tiempo de clip y tiempo de fuente y
  calcula la duración en la timeline con la misma fórmula que Media3. El compilador entrega esos
  mismos escalones a Media3 como `SpeedProvider`, así timeline, vista previa y export coinciden.
- Velocidad entre 0,1x y 10x. Solo en clips de video con medio de video y en clips de audio; las
  imágenes y los textos se alargan recortando.
- `Clip.keepPitch` (por defecto verdadero) conserva el tono con `SpeedParameters`; se acepta la
  API experimental y se aísla en el compilador.
- Dividir un clip con rampa parte la curva en dos, con el valor del corte como nuevo extremo.
  Recortar conserva las posiciones relativas, así la curva se estira con el tramo.

Congelar:

- El editor extrae el cuadro bajo el cabezal a un PNG dentro de la carpeta del proyecto
  (`frames/`), lo registra como medio de imagen y ejecuta `FreezeFrame`, que divide el clip e
  inserta entre las dos mitades un clip de imagen de 3 s. Es un comando puro y se deshace como
  cualquier otro.

Reversa:

- `Clip.reversed` usa un proxy invertido del medio completo, guardado en `proxies/` dentro del
  proyecto y reutilizado por todos los clips del mismo medio. El tramo `[s, e]` de la fuente
  corresponde a `[D - e, D - s]` en el proxy.
- El proxy se genera en dos pasos sin decodificar hacia atrás: Transformer recodifica el video
  con todos los cuadros como clave (intervalo 0) y luego se remultiplexan las muestras en orden
  inverso con marcas de tiempo nuevas, porque cada cuadro se decodifica solo. El audio se
  decodifica a PCM, se invierte y se codifica en AAC con `MediaCodec`.
- Mientras el proxy no existe, el clip queda marcado y el editor muestra el progreso; el export
  exige el proxy.

## Consecuencias

- Los documentos del esquema 2 siguen siendo válidos: los campos nuevos son opcionales.
- Una rampa con muchos escalones cambia la velocidad del audio en cada cuadro; Sonic lo admite.
- El proxy invertido ocupa más que el original (todo intra); se borra con el proyecto.
- Las transiciones sobre clips con velocidad usan `SpeedMap` para recortar cada parte del carril.
