# ADR-0027: Orden visual de las capas y gestión manual de pistas

Estado: Aceptada. Fecha: 2026-12-21. Posterior a la Fase 6.

## Contexto

La línea de tiempo mostraba la pista principal arriba y, debajo, las superposiciones, el texto y
el audio. Los editores de video (CapCut, InShot, Premiere, DaVinci Resolve) ponen las capas que
se dibujan encima del video arriba y el audio abajo, de modo que el orden vertical coincide con el
de la composición. Además, las pistas libres solo se creaban al añadir un clip (ADR-0013) y
desaparecían al quedar vacías; no había forma de crear una pista vacía, reordenar capas, bloquear,
renombrar o eliminar pistas. `Track.locked` existía en el modelo sin interfaz.

El compilador ya dibuja el texto siempre sobre todo el video (efecto de composición) y las
superposiciones de video en el orden del documento, la última encima (ADR-0013). Las pistas de
audio no se dibujan.

## Decisión

- El orden de `Project.tracks` sigue siendo el de composición y no cambia. El orden visual es una
  vista (`TrackOrder.visual`): de arriba abajo, textos, superposiciones de video, la pista
  principal y el audio. Dentro de textos y superposiciones, la capa de más arriba es la última del
  documento. Los proyectos existentes se leen igual y se ven en el nuevo orden sin migrar nada.
- Las pistas solo se reordenan dentro de su grupo (`MoveTrack`): el texto no puede ponerse bajo el
  video porque la composición no lo permite, y la principal (la primera pista de video) no se
  mueve. Reordenar ocupa los mismos huecos del documento, así que la principal sigue siendo la
  primera de video.
- `Track` gana `name` (vacío: nombre por defecto con el número de la capa desde la más baja) y
  `manual`. Una pista creada a mano (`AddEmptyTrack`) sobrevive vacía; las creadas al añadir un
  clip siguen desapareciendo al quedar vacías (`updateTrack`). Esquema 5; la migración desde 4
  solo cambia el número, porque ambos campos tienen valor por defecto.
- Comandos nuevos, todos con deshacer: `AddEmptyTrack`, `RenameTrack`, `SetTrackLocked`,
  `MoveTrack` y `DeleteEmptyTrack`. Ocultar y silenciar siguen siendo `SetTrackHidden` y
  `SetTrackMuted`. Una pista bloqueada rechaza cambios en sus clips (recortar, mover, borrar,
  añadir, también al añadir de forma automática, y cambiar el estilo o volver a agrupar los
  subtítulos, ADR-0022), pero puede ocultarse, silenciarse, reordenarse
  y renombrarse. Solo se eliminan pistas vacías y desbloqueadas; los clips se borran con `Delete`.
  Crear una superposición exige pista principal. Máximo 64 pistas (`ProjectSanity`).
- `PreviewKey` ignora `name`, `manual`, `locked` y las pistas libres vacías: renombrar, bloquear o
  crear una pista vacía no recompila ni recarga el reproductor. El orden de las capas sí cuenta.
  La exportación usa el mismo compilador y el mismo documento, así que preview y export coinciden.
- Interfaz: un toque en la cabecera oculta la pista (video y texto) o silencia la de audio y la
  principal, y una pulsación larga abre el menú de la pista (subir, bajar, ocultar, silenciar,
  bloquear, renombrar, eliminar si está vacía, nueva pista de texto, superposición o audio). Las
  pistas bloqueadas llevan velo y candado y solo se seleccionan. Las pistas vacías muestran su
  nombre en su fila. La regla y la píldora del cabezal quedan fijas arriba cuando la zona se
  desplaza en vertical, y la zona muestra la principal al abrirse, la fila del clip elegido y la
  pista recién creada. Mover un clip entre carriles sigue siendo con pulsación larga y arrastre, y
  ahora puede soltarse en una pista vacía o creada a mano.

## Consecuencias

- Los archivos guardados con el esquema 5 no se abren en versiones anteriores, igual que en los
  cambios de esquema previos.
- Los nombres por defecto cambian de número si se reordenan capas; el nombre del usuario no.
- Un clip nuevo entra en la primera pista libre del tipo donde cabe, incluidas las creadas a mano.
