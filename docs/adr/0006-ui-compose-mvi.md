# ADR-0006: UI en Compose con MVI y sistema de diseño propio

Estado: Aceptada. Fecha: 2026-12-07.

## Contexto

La UI debe ser fluida, accesible y con identidad propia; la timeline no puede recomponerse entera por cambios pequeños.

## Decisión

Compose y Material 3 con tokens propios en `core/designsystem`. Flujo unidireccional por pantalla (estado inmutable, intents, efectos). La timeline se dibuja en `Canvas` con capas separadas para que el playhead no invalide los clips.

## Consecuencias

Macrobenchmark valida el rendimiento de la timeline.
