# ADR-0024: Separar el audio de un video y clips anclados

Estado: Aceptada. Fecha: 2026-12-14. Posterior a la Fase 6.

## Contexto

Quitar el sonido de un video, o usar su sonido sin la imagen, es una operación básica de edición.
Hasta ahora fotogramia solo permitía bajar el volumen del clip a cero en el panel Volumen, y el
botón Audio no dejaba elegir videos, aunque el motor ya sabía reproducir y exportar solo el sonido
de un video colocado en una pista de audio (`CompositionCompiler.audioSequence` con
`setRemoveVideo`).

Se revisó cómo lo resuelven otros editores:

- CapCut, Clipchamp, iMovie y Final Cut Pro dejan el video mudo y crean un clip de audio propio,
  en el mismo instante, que se mueve, recorta o borra por separado.
- CapCut (con su vinculación de pistas), iMovie y Final Cut Pro mantienen ese audio conectado al
  clip de video: lo acompaña cuando la pista principal se reacomoda.
- Premiere Pro y DaVinci Resolve desvinculan los clips y señalan cuánto se desincronizaron.
- InShot y VN, además, permiten extraer el sonido de otro video como si fuera música.

En fotogramia la pista principal es magnética (ADR-0013) y las pistas libres conservan posiciones
absolutas. Un audio separado sin vínculo quedaría fuera de sincronía al borrar, insertar, reordenar
o recortar cualquier clip anterior de la pista principal, sin ningún aviso.

## Decisión

- `Clip.anchor` (opcional) ancla un clip de una pista libre a un clip de video del mismo medio:
  `ClipAnchor(clipId, offsetUs)`. La sincronía se define por contenido: el instante de fuente con
  que empieza el clip anclado debe sonar `offsetUs` después del momento en que el clip ancla lo
  muestra (`Clip.projectTimeOfSource`, que extrapola con la velocidad del extremo). Así el ancla
  sobrevive a recortes del video y del propio clip anclado, a la velocidad y a la reversa.
- `Anchors.follow` recoloca los clips anclados después de cada comando, en `EditHistory.execute`,
  que es el único punto por el que pasan las ediciones. Es idempotente.
  - Si el clip choca con otro de su pista, pasa a otra pista libre del mismo tipo donde quepa o a
    una nueva (`<pista>-2`, `<pista>-3`...). Nunca se encima.
  - Si su contenido caería antes del cero, se recorta su inicio. Si no queda un cuadro, o tiene
    curva de velocidad, se deja en cero sin ancla.
  - Si el clip ancla se borra, o el anclado termina en la pista principal, el ancla se quita y el
    clip queda donde está.
  - Las pistas bloqueadas no se mueven.
- `MoveInTime` sobre un clip anclado conserva el ancla y guarda el desfase nuevo (cortes en J y en
  L). `SetAnchorOffset(clipId, 0)` ("Resincronizar") lo devuelve a la sincronía. `Duplicate` crea
  la copia sin ancla.
- `DetachAudio(clipId, newClipId, newTrackId)` deja mudo el clip de video (volumen 0, sin
  fundidos) y crea un clip de audio anclado con el mismo tramo, velocidad, curva, tono, reversa,
  volumen y fundidos, en la primera pista de audio donde quepa o en una nueva.
- Editor:
  - Para un clip de video con audio, "Separar audio" y "Quitar audio" ("Sin audio" cuando ya no
    suena; otro toque vuelve a volumen 1) se agregan al final del grupo de edición, sin mover
    ninguna herramienta (ADR-0023). Tras separar queda seleccionado el clip de audio.
  - Un clip anclado muestra dos eslabones en la línea de tiempo y, si tiene desfase, su valor
    ("+0.5 s"). Con desfase aparece "Resincronizar".
  - El botón general Audio acepta también videos: se agrega solo su sonido, sin ancla.
- El esquema del proyecto pasa a la versión 4. La migración desde la 3 solo cambia el número:
  el campo nuevo es opcional.

## Consecuencias

- El ancla no participa en la vista previa ni en el export: ambos leen posiciones ya resueltas
  en el documento, así que no hay código aparte que mantener en sincronía.
- Si después se cambia la velocidad o la reversa del video, el audio separado no las copia: el
  ancla solo garantiza que coincidan en su inicio.
- Recortar automáticamente el inicio de un audio que cae antes del cero no se revierte si luego
  el video se corre a la derecha; se recupera con deshacer o alargando el clip.
- Las anclas sirven también para texto y capas, que hoy tienen el mismo problema al reacomodarse
  la pista principal. Por ahora solo las crea `DetachAudio` y exigen el mismo medio; extenderlas
  requiere otra regla de sincronía y queda para otro cambio.
- Pruebas: `AnchorsTest` y `LayerCommandsTest` (JVM), `EditorViewModelTest` y
  `DetachAudioExportTest`, que mide en el archivo exportado que el sonido suena una vez y en su
  sitio, también después de borrar un clip anterior.
