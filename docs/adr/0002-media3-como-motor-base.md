# ADR-0002: Media3 Transformer y CompositionPlayer como motor base

Estado: Aceptada. Confirmada el 2026-12-07 por las PoC 2, 4 y 5 en el S23 Ultra; las PoC 1 y 3
(preview) se repiten en la Fase 1 con el reproductor real. Fecha: 2026-12-07.

## Contexto

Media3 resuelve decodificación, composición multi-secuencia, efectos GPU, codificación y muxing, y es Apache 2.0. `CompositionPlayer` se publicó como experimental.

## Decisión

Se usa Media3 detrás de interfaces propias `PreviewEngine` y `ExportEngine`. Plan B si fallan las PoC 1 a 3: pipeline propio con MediaCodec, EGL y MediaMuxer detrás de las mismas interfaces.

## Consecuencias

Las actualizaciones de Media3 se hacen en ramas propias con pruebas de export. La UI no importa clases de Media3 directamente.
