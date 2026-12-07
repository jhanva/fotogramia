# Rendimiento

Nada se declara cumplido sin medición. Cada fila indica dispositivo, fecha y cómo se midió.

## Dispositivos

| Dispositivo | SoC | Android | Rol |
|---|---|---|---|
| Galaxy S23 Ultra (SM-S918B) | Snapdragon 8 Gen 2 | 17 (API 37) | Referencia |
| Gama media | Pendiente | Pendiente | Pendiente de conseguir |

## Mediciones

| Fecha | Dispositivo | Caso | Resultado | Método |
|---|---|---|---|---|
| 2026-12-07 | S23 Ultra | Export 5 s, 3840x2160, 60 fps, HEVC, una imagen con brillo animado | 2388 ms (2,1 veces tiempo real), `c2.qti.hevc.encoder` | `ExportPocTest.export4k60Hevc`, `SystemClock.elapsedRealtime` |
| 2026-12-07 | S23 Ultra | Arranque en frío de la app (pantalla de capacidades) | 523 ms | `adb shell am start -W` |

Limitaciones de estas cifras: la fuente es una imagen fija, sin decodificación de video ni
varias capas; sirven para confirmar que la cadena 4K60 funciona por hardware, no como objetivo
de producto. Las mediciones de preview, seek, memoria, temperatura y energía empiezan en la Fase 1.
