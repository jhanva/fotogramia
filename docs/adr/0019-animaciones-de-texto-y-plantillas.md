# ADR-0019: Animaciones de texto y plantillas

Estado: Aceptada. Fecha: 2026-12-08. Bloque E de la Fase 3.

## Contexto

Desde la Fase 2 el texto se dibuja con `TextPainter` sobre un `Canvas` de Android, dentro de un
`OverlayEffect` de Media3 (`TextLayerOverlay`), con estilo propio y transformación animable con
keyframes (ADR-0016). La Fase 3 pide animaciones de entrada, salida y bucle, plantillas de estilo
y plantillas de proyecto que funcionen sin conexión.

## Decisión

- Modelo (`TextMotion.kt`): `TextSpec` gana `animationIn`, `animationOut` (tipo y duración, de
  0,1 a 5 s) y `loop`. Los campos tienen valor por defecto, así que el esquema sigue en 3.
  - Entrada y salida: fundido, subir, caer, deslizar, zoom, rebote, máquina de escribir, palabra
    a palabra y barrido. La salida es la entrada recorrida al revés.
  - Bucles: latido (escala ±6 % cada 0,8 s), flotar (vaivén vertical cada 2 s) y parpadeo.
  - `TextMotion.at` es una función pura del tiempo del clip y su duración que devuelve un
    `TextFrame` (opacidad, desplazamiento, escala, fracción revelada y barrido). Entrada y salida
    se acortan a la mitad del clip cuando no caben. Se compone encima de la transformación con
    keyframes, no la sustituye.
- Render: `TextPainter` aplica el `TextFrame`. La máquina de escribir dibuja el texto completo
  recortado hasta el último carácter revelado, para que cada letra aparezca en su sitio final y
  la caja no cambie; el barrido recorta de izquierda a derecha sobre los límites exteriores
  (trazo y sombra incluidos). Vista previa y export usan el mismo código.
- El shader de superposiciones de Media3 mezcla con alfa sin premultiplicar (`rgb * a`), pero un
  `Canvas` de Android dibuja premultiplicado: `TextLayerOverlay` copia cada cuadro con texto a un
  bitmap sin premultiplicar antes de entregarlo (comprobado en el shader de media3-effect
  1.11.1 y en el export).
- Dividir un texto deja la entrada en la primera parte y la salida en la segunda.
- Plantillas de estilo (`TextTemplates`): seis integradas en código (título, subtítulo, rótulo
  inferior, cita, neón y palabra a palabra). Aplicar una cambia estilo, animaciones y posición y
  conserva el texto.
- Plantillas de proyecto (`ProjectTemplates`, `TemplateStore`): un `Project` sin medios en
  `files/templates`, con el mismo formato y respaldo que los proyectos (ADR-0004). Guarda
  lienzo, fondo (el desenfoque pasa a color, porque depende del medio), mezcla maestra y las
  pistas de texto con sus clips; deja la pista principal vacía. `TemplateStore` rechaza
  cualquier plantilla con medios.

## Consecuencias

- Una plantilla nunca contiene URI de fotos o videos del usuario: se puede copiar o compartir
  sin exponer la galería, y sirve en cualquier dispositivo.
- Las animaciones son deterministas y se prueban en la JVM; el export las reproduce cuadro a
  cuadro igual que la vista previa.
- Palabra a palabra cuenta palabras separadas por espacios; en idiomas sin espacios se comporta
  como un único bloque.
- Las plantillas de estilo integradas no se pueden editar ni ampliar desde la app; las de
  proyecto sí, guardando de nuevo.
