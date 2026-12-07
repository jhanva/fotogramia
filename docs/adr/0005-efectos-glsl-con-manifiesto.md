# ADR-0005: Efectos como shaders propios con manifiesto

Estado: Aceptada. Fecha: 2026-12-07.

## Contexto

Se requieren muchos efectos combinables, animables y un catálogo extensible.

## Decisión

Cada efecto es un `GlShaderProgram` de Media3 con un manifiesto declarativo de parámetros (nombre, tipo, rango, valor por defecto, animable). OpenGL ES 3.x. Vulkan solo si un benchmark lo justifica.

## Consecuencias

Cada efecto tiene prueba golden de cuadros exportados.
