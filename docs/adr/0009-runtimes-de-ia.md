# ADR-0009: Runtimes de IA local

Estado: Aceptada; ADR-0021 la modifica (visión con LiteRT sin MediaPipe Tasks).
Fecha: 2026-12-07.

## Contexto

Se requiere transcripción y visión en el dispositivo con aceleración disponible.

## Decisión

whisper.cpp (MIT) compilado con el NDK para voz. MediaPipe Tasks y LiteRT para visión. ONNX Runtime solo si un modelo necesario no existe en formato LiteRT.

## Consecuencias

Cada modelo se registra en `docs/AI_MODELS.md` y `docs/LICENSES.md` con tamaño, versión, licencia y checksum.
