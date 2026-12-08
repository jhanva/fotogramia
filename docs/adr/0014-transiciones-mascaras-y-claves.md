# ADR-0014: Catálogo de transiciones, máscaras y claves de color

Estado: Aceptada. Fecha: 2026-12-08. Amplía ADR-0005 y ADR-0013 para el bloque B de la Fase 2.

## Contexto

La Fase 1 dejó dos transiciones: el fundido, que el compositor resuelve variando la opacidad del
carril superior, y la cortinilla, una máscara sobre el clip del carril superior. Los carriles se
alternaban en cada transición, así que el clip entrante podía estar arriba o abajo. Una
transición que solo enmascara el carril superior no sirve para empujes o zooms, donde el clip
entrante tiene que verse aunque esté en el carril inferior.

Un primer diseño aplicaba a los dos clips un shader con regiones disjuntas (cada píxel tenía un
único dueño), independiente del carril. Las pruebas de export en el S23 lo descartaron:
`DefaultVideoCompositor` empareja el cuadro de cada entrada secundaria por la marca de tiempo más
cercana y los efectos de cada carril calculan el progreso con la marca de su propio cuadro. Los
dos carriles quedaban desfasados unos dos cuadros (0,11 de progreso en una transición de 0,6 s),
y donde las regiones no coincidían aparecían franjas vacías o dobles.

La Fase 2 pide además máscaras geométricas y claves de color (chroma y luma key).

## Decisión

Carriles:

- `LaneLayout` pone en el carril superior el cuerpo de cada clip, desde su inicio hasta que
  empieza la transición con el siguiente, y en el inferior solo las colas: el tramo final de un
  clip que se solapa con el entrante. Durante cualquier transición el entrante está encima y el
  saliente debajo.
- Solo el carril superior decide qué se ve, con su alfa. El saliente queda opaco y como mucho
  cambia de dónde muestrea (empujes, recortado al borde) o se pixela. Un desfase entre carriles
  ya no deja huecos: como mucho mueve un borde un par de cuadros.
- Un clip no puede tener transiciones de entrada y salida que sumen más que su duración
  (`ProjectValidator.TransitionsOverlap`, `SetTransition`, `relayout` y el límite del panel).

Transiciones:

- `TransitionType` crece a 21 tipos agrupados en `TransitionCategory`: básicas (fundido, a negro
  y a blanco), cortinillas (cuatro direcciones, iris, reloj, persianas), movimiento (empuje y
  deslizamiento en cuatro direcciones) y efectos (acercar, alejar y pixelado). La dirección del
  nombre es el lado por el que entra el clip nuevo. Los valores existentes conservan su nombre
  serializado; no cambia el esquema.
- El fundido sigue en el compositor. El resto es un único shader (`TransitionEffect`) con papel
  entrante o saliente y su ventana de tiempo. "Alejar" empieza con el entrante ampliado 1,6 veces
  y aparece con su alfa, porque reducir al saliente exigiría que fuera transparente.
- Los fundidos a color cubren al saliente con el color en la primera mitad y descubren al
  entrante en la segunda. El pixelado corta a mitad de la transición, oculto por el bloque máximo.
- La matemática vive también en Kotlin puro (`TransitionMath`), que es la referencia: la prueban
  las pruebas JVM, la usa la vista previa del panel y `TransitionCatalogExportTest` compara los
  cuadros exportados de los 21 tipos contra ella.

Máscaras y claves:

- `Clip.mask` (`ClipMask`): rectángulo, elipse o lineal (semiplano), con centro, tamaño,
  rotación, suavizado e inversión, en coordenadas normalizadas del medio tras su recorte. Se
  aplica antes del ajuste al lienzo, así acompaña al clip cuando se mueve o escala.
- `Clip.key` (`ClipKey`): chroma key (color, similitud, suavidad y reducción del derrame en
  CbCr BT.601) o luma key (umbral, suavidad, conservar oscuros). También antes del ajuste.
- Los dos son opcionales, solo en pistas de video, así que los documentos del esquema 2 siguen
  siendo válidos. Los parámetros son estáticos; animarlos llega con el editor de keyframes en la
  Fase 3.

## Consecuencias

- Un clip con transición de entrada lleva un `TransitionEffect` en su cuerpo; su cola lleva otro
  solo si la transición del siguiente mueve o pixela al saliente.
- El fondo desenfocado recibe los mismos efectos de transición que su clip.
- Un desfase entre carriles puede adelantar o retrasar un borde de transición unos dos cuadros, o
  emborronar el borde del saliente en un empuje. No se ve a velocidad normal.
- Pendiente: cuentagotas sobre el visor para elegir el color de la clave y editar la máscara con
  gestos.
