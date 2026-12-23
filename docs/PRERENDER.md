# Prerenderizado selectivo del preview

Motor offline que convierte el proyecto, o un rango, en archivos MP4 planos para reproducir sin
carga de composición. Vive en `engine/export`, paquete `dev.fotogramia.engine.export.prerender`.
No toca el reproductor, la UI ni el documento: entrega un `Project` derivado y temporal que la app
carga en el motor de preview como cualquier otro proyecto.

## Por qué

El preview en vivo recompone en cada cuadro: siete cortes a 2,5x, textos dibujados encima y varias
pistas de audio con cadena de mezclador. El prerender hace ese trabajo una vez, con la misma
`CompositionCompiler` y el mismo `ExportEngine` del export final (ADR-0002: preview y export salen
del mismo modelo), y deja un video por segmento que el reproductor solo decodifica.

## Qué hace

1. **Plan** (`PrerenderPlanner`): parte el proyecto en segmentos de unos 4 s, cortando solo en
   uniones duras (sin transición) de la pista principal. Cada segmento tiene una ventana del
   documento original recortada y llevada a cero (`RangeWindow`, que reutiliza `EditCommand.Split`:
   keyframes, curvas de velocidad, fundidos y animaciones de texto se reparten como en el editor).
2. **Clave** (`PrerenderKeys`): SHA-256 del contenido de la ventana reducido a lo que la compilación
   lee (`PreviewKey`), más el perfil de codificación y su sal. La clave es el nombre del archivo.
3. **Render**: cada segmento que falta se exporta con `ExportEngine.export` a 720 px de lado corto
   (por omisión), H.264, SDR, con audio. Efectos, velocidad, texto y mezcla se aplican una vez, dentro
   del archivo.
4. **Caché** (`PrerenderCache`): disco limitado (256 MiB y 48 archivos por omisión), LRU, con
   publicación atómica por renombrado.
5. **Unión** (`SegmentJoiner`, en la app `Mp4SegmentJoiner`): si hay dos o más segmentos, se crea un
   solo MP4 temporal en la misma caché (ver abajo).
6. **Preview derivado** (`PrerenderPreview`): un `Project` con una sola pista de video y un clip
   plano (el archivo único) o, como respaldo, un clip por segmento.

## Unión en un archivo continuo

El reproductor detiene la imagen entre 120 y 300 ms en cada cambio de archivo, y cada segmento trae
su propio cebado y relleno AAC (unos 31 a 34 ms sin sonido por empalme, medidos en el S23). Por eso:

- **Video: remux sin recodificar** con `MediaExtractor` y `MediaMuxer` de la plataforma. Cada
  segmento empieza en la suma de las duraciones planeadas anteriores, así que no hay deriva. Exige
  el mismo códec, tamaño, giro, color y `csd-0/1/2`, que cada tramo empiece en cuadro clave y que no
  queden cuadros reordenados más allá de su duración.
- **Audio: un solo export de solo sonido** (AAC) de todo el intervalo cubierto, copiado con sus
  marcas de tiempo, incluida la marca negativa del cebado. El sonido de los segmentos se descarta:
  empalmar paquetes AAC codificados por separado no se puede hacer con precisión de muestra.
- **Claves**: el audio no incluye las pistas de texto, así que editar un rótulo lo reutiliza. La
  unión tiene clave propia (segmentos, duraciones y audio). Editar invalida la unión; se rehace en el
  siguiente prerender.
- **Respaldo**: si la unión no es posible (formatos distintos, sin espacio o sin cupo en la caché,
  fallo del codificador o del muxer), `PrerenderOutcome.join.failure` lo explica y el preview usa los
  segmentos; si tampoco se pueden reproducir, el original. La cancelación no deja parciales y
  conserva los segmentos.
- El archivo es temporal (`cacheDir`), cuenta para los límites, se reserva mientras se reproduce y
  nunca se guarda en el proyecto ni lo usa el export.

## Contrato para la app

```kotlin
val engine = PrerenderEngine(Media3ExportEngine(context), PrerenderCache(File(context.cacheDir, "prerender")))

// 1. Estado barato, sin renderizar (para pintar "listo hasta aquí" en la timeline).
val status: PrerenderStatus = engine.status(project)            // readyIntervals en tiempo del original

// 2. Preview si todo lo pedido ya está listo; null significa "usa el original".
val ready: PrerenderPreview? = engine.preview(project, range)

// 3. Renderizar lo que falte, con progreso global y cancelación por corrutina.
val outcome = engine.prerender(project, range) { progress -> /* percent 0..100, segmentsDone/ToRender */ }

// 4. Cargar el derivado y mapear posiciones.
previewEngine.setProject(outcome.preview.project)
val previewPos = outcome.preview.toPreviewUs(originalPos)       // null si queda fuera de coverage
val originalPos = outcome.preview.toOriginalUs(previewPos)
// 5. Al descargarlo del reproductor:
outcome.preview.close()
```

Reglas de integración:

- `PrerenderPreview.project` es solo para vista previa. **Nunca se exporta ni se guarda**: el export
  y el documento siempre parten del proyecto original (id con prefijo `prerender-`, pista
  `prerender-video`).
- El derivado empieza en cero y cubre `coverage` (el rango pedido ampliado a límites de segmento).
  Si el rango pedido cae dentro de un segmento, se prerenderiza el segmento entero.
- El derivado no lleva efectos, velocidad, textos, transiciones, pistas de audio, mezclador ni
  limitador maestro (se fija neutro: ganancia 0 dB, limitador apagado). Nada se aplica dos veces.
- Mientras el preview derivado esté en uso hay que mantenerlo abierto: `close()` libera la
  reserva de sus archivos. Cerrado, la caché puede borrarlos.
- Una edición del documento no invalida el preview abierto; la app decide cuándo volver al
  original (lo normal: al editar, descargar el derivado y reproducir el original hasta que
  `status` vuelva a marcar listo el intervalo).
- `prerender` serializa las llamadas: una segunda espera a la primera.
- El `ExportEngine` de Media3 debe poder usar el Looper principal (`Media3ExportEngine` ya cambia
  de hilo por su cuenta).

## Invalidación selectiva

La clave depende del contenido, así que **una edición no borra nada: cambia la clave** de los
segmentos que toca y los demás se reutilizan. Deshacer vuelve a una clave ya renderizada.

| Cambio | Segmentos que se re-renderizan |
|---|---|
| Texto, efecto, velocidad o transformación de un clip | Solo los segmentos que contienen ese clip (dos si cruza un límite) |
| Medio sustituido (huella o URI distinta) | Los segmentos que usan ese medio |
| Orden de clips dentro de un segmento | Solo ese segmento |
| Lienzo, fondo, bus maestro, frecuencia de cuadros | Todos |
| Perfil de codificación o `salt` del perfil | Todos |
| Nombre del proyecto, bloqueo de pistas, medios sin uso | Ninguno |

Dependencias entre pistas: el sonido de una pista con ducking depende de otra pista hasta 2 s antes
y 4 s después de cada tramo, y una ventana recortada no la vería. Con ducking en cualquier pista
el proyecto es **un solo segmento** (sin recorte, mismo sonido que el export).

El contexto global de invalidación es `PrerenderProfile.salt`: súbelo con la versión de la app o de
Media3 para invalidar toda la caché sin borrarla a mano.

## Caché temporal limitada

- Solo existen archivos `<clave>.mp4` y `<clave>.meta`. Un segmento solo es visible si ambos
  existen y el tamaño coincide; los parciales (`<clave>.part.mp4`) se borran al crear la caché.
- Al terminar cada segmento se recorta a los límites: primero lo que ya no está vigente en el plan
  actual (`markLive`), luego lo menos usado. No se borra lo reservado por un preview abierto ni lo
  que el prerender en curso necesita; en ese caso `TrimReport.overLimit` lo informa (los límites son
  suaves solo para eso).
- Antes de codificar se estima el peso (tasa pedida más 192 kb/s de audio) y se lanza
  `PrerenderTooLargeException` si lo que debe caber a la vez no entra en el tope o si el disco libre
  es menor que el doble de la estimación.
- Borrado seguro: solo archivos con nombre `<64 hex>.mp4|.meta|.part.mp4` dentro del directorio de
  la caché; nunca un medio original. Un borrado que falla (archivo abierto) queda pendiente.
- `invalidate`, `retainOnly` y `clear` borran en cuanto nadie tiene reservado el archivo.

## Respaldo (fallback)

El original siempre es el respaldo y nunca se modifica. La app reproduce el proyecto original si:

- `preview(...)` devuelve `null` (algo no está listo o fue invalidado);
- `prerender` lanza `PrerenderFailedException` (codificador, duración incoherente, archivo no
  guardable), `PrerenderTooLargeException` o `NothingToPrerenderException`;
- el rango pedido contiene una zona no cubierta (hay que reproducir por tramos: usar
  `status.readyIntervalAt(posición)`).

Tras un fallo o una cancelación no queda ningún archivo parcial y los segmentos ya terminados siguen
en la caché: volver a llamar solo renderiza lo que faltaba.

## Garantías temporales

- Los segmentos cubren `[0, durationUs)` sin huecos ni solapes, y cada clip, texto y clip de audio
  cae en exactamente un segmento o se divide en un punto de corte con trozos de al menos un cuadro a
  30 fps (33,334 ms). Un trozo más corto va entero al lado donde está su punto medio.
- Los cortes del plan están siempre en uniones duras de la pista principal: nunca dentro de una
  transición.
- La duración que se reproduce de cada archivo es `min(planeada, medida)`. Se acepta una desviación
  de hasta `max(250 ms, 5 %)` de la duración planeada; mayor, el segmento se rechaza y no se publica.
  La duración medida es la que informa el muxer (milisegundos), no una medición por cuadro.
- `toPreviewUs` y `toOriginalUs` mapean por segmento: si un archivo sale algo más corto, el desfase
  no se acumula entre segmentos.
- Duración total del derivado: suma de las duraciones reproducidas. Con archivos de la duración
  planeada coincide con el original.
- Sin garantía de latencia (ver Medición en dispositivo).

## Limitaciones conocidas

- **Audio en los empalmes.** Solo en el respaldo por segmentos queda un hueco de unos 31 a 34 ms
  por empalme. El archivo único no lo tiene: sus huecos son los mismos (3 a 5 ms en algunos cortes
  acelerados) que los del export continuo.
- Un preview que junta intervalos preparados en llamadas distintas no tiene archivo único para el
  conjunto y usa los segmentos hasta que se prepare ese intervalo entero.
- El sonido continuo se codifica aparte: en el caso medido añade unos 3,6 a 3,8 s al primer
  prerender.
- El cuadro anterior a un empalme dura menos que los demás si el segmento no es múltiplo exacto del
  cuadro (en el caso medido no ocurre: 33,333 a 33,334 ms en todas las uniones).
- El perfil de preview es SDR a 720 px (nunca amplía el lienzo): no sirve para juzgar HDR ni
  detalle a resolución de entrega.
- Los archivos externos referidos por URI (tablas LUT, imágenes superpuestas) entran en la clave
  por su URI, no por su contenido.
- El preview derivado recodifica una vez más el resultado (pérdida generacional de preview; el
  export siempre parte de los originales).
- Un único segmento muy largo (un clip de varios minutos sin cortes) puede no caber en el límite de
  la caché; falla antes de codificar y la app reproduce el original.

## Medición en dispositivo

S23 Ultra (SM-S918B, Android 17), fuente sintética de `FluidezPlaybackTest` (HEVC 4K60, 7 cortes a
2,5x, 15 s, texto y audio), derivado de 1280x720 H.264, 3 ciclos con pasada en frío y en caliente.
Cadencia por PixelCopy (SurfaceFlinger no da señal en Android 17). Promedios:

| Medida (frío / caliente) | Segmentado | Unido |
| --- | --- | --- |
| Pausas interiores de 100 ms o más por reproducción | 3 / 3, en las uniones | 0 / 0 |
| Pausas de arranque | 1 / 1 | 1 / 1 |
| Peor intervalo alrededor de cortes (ms) | 198 / 253 | 58 / 157 (arranque en caliente) |
| Cuadros no mostrados de 450 | 9,0 / 9,7 | 5,7 / 1,0 |
| fps | 29,4 / 28,9 | 29,6 / 29,8 |
| Preparar el reproductor (ms) | 191 | 205 |

En caliente hay además en el segmentado una pausa de cola o reinicio (cambio desde el final de la
reproducción anterior). La pausa de arranque (138 a 216 ms) es igual en ambos.

| Coste (ms) | Segmentado | Unido |
| --- | --- | --- |
| Primer prerender | 11 139 | 15 317 (audio 3 606, remux 785) |
| Todo en caché | 22 | 23 |
| Editar solo el último rótulo (1 segmento) | 1 659 | 2 332 (remux 665, audio reutilizado) |
| Tamaño (MB) | 8,3 | 6,7 |

Sobre archivo (`f1`): 450 cuadros de 450, intervalo de 33,333 a 33,334 ms también en las uniones,
mismos códigos de cuadro que el export continuo, 75 de 75 marcas de audio con 0,0 ms de diferencia
frente al continuo (sesgo común de 28 ms respecto al video, el mismo del export). Seek (`f2`): nueve
saltos, también a 100 ms de cada unión, con el cuadro visible a lo sumo un cuadro de fuente del
esperado.

No medido: otros dispositivos, gama media, HEVC como perfil del derivado, proyectos largos, sonido
por el altavoz (la continuidad de audio se comprobó sobre archivo) y sincronía percibida durante la
reproducción más allá de la posición del motor (sesgo de unos -60 ms en ambos).
