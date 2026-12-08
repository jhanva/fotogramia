# ADR-0017: Catálogo de efectos, LUT .cube y modos de fusión

Estado: Aceptada. Fecha: 2026-12-08. Bloque C de la Fase 3.

## Contexto

ADR-0005 decidió efectos como shaders propios con manifiesto de parámetros. Hasta ahora solo
existía el brillo, cableado a mano en el compilador. La Fase 3 pide un catálogo, tablas LUT
`.cube` y modos de fusión.

Media3 1.11.1 trae `SingleColorLut.createFromCube`, pero con enteros de 8 bits, sin intensidad y
sin lector de `.cube`. Para fusionar capas, `DefaultVideoCompositor` solo mezcla por opacidad
(`OverlaySettings` no tiene modo de fusión). Su programa de composición
(`DefaultCompositorGlProgram`) es interno, y `Transformer.Builder` no ofrece cambiar el grafo de
video: solo `CompositionPlayer.Builder.setVideoGraphFactory` lo hace, así que un compositor
propio solo serviría para la vista previa (comprobado con `javap` sobre los artefactos).

## Decisión

- Manifiestos en `engine:model` (`EffectCatalog`): identificador serializado, nombre, categoría
  y parámetros con rango, valor por defecto, unidad y si se anima. El shader del mismo
  identificador vive en `engine:rendering/assets/effects/<id>.frag` y recibe cada parámetro como
  `u_<id>`, más `uTexelSize` y `uTime` (segundos de clip). `CatalogEffect` es el único programa
  genérico; los parámetros en píxeles se refieren a un cuadro de 1080 de lado corto.
- Catálogo inicial. Color: brillo, contraste, saturación, exposición, temperatura, tinte, blanco y
  negro, sepia e invertir. Estilo: viñeta, pixelado, grano, aberración cromática, nitidez,
  posterizar y desenfoque (el `GaussianBlur` de Media3, con radio fijo por clip). Los efectos se
  aplican en el orden de la lista, antes del recorte y la máscara.
- Los parámetros se animan con keyframes en tiempo de clip, igual que la transformación
  (ADR-0016): dividir, recortar, cambiar la velocidad y congelar tratan toda la animación del clip.
- LUT: lector propio de `.cube` 3D (`CubeLut`, con `TITLE`, `DOMAIN_MIN` y `DOMAIN_MAX`, de 2 a 65
  puntos) y shader propio con intensidad animable. La tabla se sube como un atlas 2D de cortes de
  azul en rejilla casi cuadrada, bilineal en rojo y verde e interpolada entre cortes. Al importar,
  el archivo se copia a `luts/` del proyecto y se valida; el efecto guarda su URI en
  `EffectInstance.resource`.
- Modos de fusión (Normal, Multiplicar, Trama, Superponer, Luz suave, Oscurecer, Aclarar, Sumar y
  Diferencia) solo en imágenes de pistas de capas, por decisión del autor. Esas imágenes no entran
  en el compositor: `BlendedImageEffect` las dibuja sobre su salida, después del fondo y antes del
  texto, con la misma colocación que `LayerTransformation` (ajuste, recorte, volteos, escala,
  rotación, desplazamiento y opacidad, con keyframes). Una imagen fusionada no admite efectos,
  máscara ni clave.

## Consecuencias

- Una imagen fusionada queda encima de todas las capas de video, aunque su pista esté debajo de
  otra. Los videos se mezclan siempre en Normal; si Media3 abre el compositor, se reconsidera.
- La LUT se cuantiza a 8 bits por canal en el atlas; basta para SDR.
- `EffectCatalogTest` (JVM) cubre catálogo, validación, animación al dividir y unir, lector
  `.cube` y fórmulas de fusión. `EffectCatalogExportTest` (S23) compara cada efecto exportado con
  su fórmula en Kotlin, además de la LUT y cinco modos de fusión.
