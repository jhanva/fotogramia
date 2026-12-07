# ADR-0007: Niveles de API y ABI

Estado: Aceptada. Fecha: 2026-12-07.

## Contexto

Play exige targetSdk 36 desde 2026-08-31. Tone mapping HDR por OpenGL requiere API 29. LiteRT requiere API 24.

## Decisión

minSdk 29, targetSdk 36, compileSdk 37. Producción solo arm64-v8a; x86_64 adicional en debug para el emulador.

## Consecuencias

Decisión reversible si se necesita cubrir dispositivos más antiguos.
