# ADR-0001: Modelo de proyecto propio como fuente de verdad

Estado: Aceptada. Fecha: 2026-12-07.

## Contexto

Media3 no ofrece documento de proyecto, pistas, historial ni EDL serializable, y el editor necesita edición no destructiva, recuperación y el mismo modelo para preview y export.

## Decisión

El documento de proyecto vive en `engine/model`, sin dependencias de Android, serializado con kotlinx-serialization (JSON) y con versión de esquema. Los tiempos son `Long` en microsegundos y se distinguen tiempo de proyecto, tiempo de fuente y tiempo relativo del clip. Un compilador puro traduce el documento a una `Composition` de Media3 para preview y export; nunca se reconstruye el documento desde Media3.

## Consecuencias

El modelo se prueba en JVM. Cada función nueva exige su traducción a `Composition` y una prueba de export.
