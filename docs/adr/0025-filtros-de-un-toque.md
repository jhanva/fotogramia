# ADR-0025: Filtros de un toque

Estado: Aceptada. Fecha: 2026-12-16. Posterior a la Fase 6.

## Contexto

El catálogo de efectos (ADR-0017) permite construir cualquier aspecto, pero hay que hacerlo efecto
por efecto. Los editores móviles ofrecen además filtros con nombre que se aplican con un toque y se
regulan con una sola intensidad. La Fase 6 dejó pendientes los "filtros de un toque"
(ROADMAP, decisión del 2026-12-12).

Media3 1.11.1 no trae un extractor de cuadros con efectos dentro de `media3-transformer`, así que
las miniaturas con el filtro aplicado no pueden pedirse al pipeline de export sin agregar una
biblioteca.

## Decisión

- Un filtro es una receta de efectos del catálogo con valores fijos (`FilterCatalog` en
  `engine:model`). No se incluyen LUT de terceros: no hay licencias ni checksums nuevos. Las
  recetas solo usan efectos de color, viñeta, grano y nitidez.
- En el proyecto, un filtro es un `EffectInstance` con `effectId = "filter"`, `resource` igual al
  id de la receta y un único parámetro `intensity` (0 a 1, animable con keyframes). Un clip lleva
  como mucho un filtro; aplicar otro lo reemplaza y queda primero en la lista, antes de los
  efectos manuales.
- `Clip.renderEffects` expande el filtro en los efectos de su receta. Para cada parámetro con un
  valor neutro conocido, el valor efectivo es `neutro + (receta - neutro) * intensidad`; como es
  una función lineal se aplica a cada keyframe y conserva las curvas. Los parámetros de forma
  (suavidad de la viñeta) se toman tal cual de la receta. El compilador solo ve efectos del
  catálogo, así que vista previa y export salen del mismo modelo.
- El validador rechaza un filtro con receta desconocida, con otros parámetros o con más de un
  filtro por clip.
- Miniaturas: `EffectStillRenderer` (`engine:rendering`) aplica la cadena expandida a un cuadro
  pequeño en un contexto EGL propio, con los mismos fragment shaders de `assets/effects` y el
  mismo vértice que `TimedShaderProgram`. La miniatura muestra el filtro sobre el cuadro original
  del clip, sin sus demás efectos.
- UI: pestaña Filtros en el panel Efectos con miniaturas, Intensidad con keyframes, Aplicar a
  todos (un solo paso de deshacer), Ajustar (convierte el filtro en sus efectos sueltos) y Quitar.
  Mantener pulsada la vista previa del panel compara con el original.

## Consecuencias

- Looks que necesitan una LUT (por ejemplo tonos divididos) no son posibles con recetas; si se
  agregan, serán LUT generadas por código dentro del proyecto.
- Al ajustar un filtro se pierde su identidad: pasa a ser una lista de efectos normales.
- `FilterCatalogTest` (JVM) cubre recetas, expansión, intensidad animada y validación.
  `EffectCatalogExportTest.filtroIgualaASuCadena` compara el export de un filtro con el de su
  cadena expandida, y `EffectStillRendererTest` compara la miniatura con la fórmula.
