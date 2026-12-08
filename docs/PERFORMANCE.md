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
| 2026-12-07 | S23 Ultra | Arranque en frío, build release (lista de proyectos) | 535 ms | `adb shell am start -W` |
| 2026-12-07 | S23 Ultra | Timeline con 200 clips, desplazamiento continuo, release, 120 Hz | 3,7 % cuadros lentos; p50 5 ms, p90 9 ms, p99 12 ms | `dumpsys gfxinfo` tras `reset` |
| 2026-12-07 | S23 Ultra | Mismo caso en debug | 28 % cuadros lentos; p50 10 ms | `dumpsys gfxinfo` |
| 2026-12-07 | S23 Ultra | Salto con dos carriles (reproductor nuevo) | 20 a 27 ms | `SystemClock.elapsedRealtime`, log `FotogramiaPreview` |
| 2026-12-07 | S23 Ultra | Export desde la app, 12,5 s, 1080x1920, 30 fps, H.264, 8 imágenes con fundidos | Archivo de 1 MB en `Movies/fotogramia`, menos de 10 s | Flujo manual en la app |

Limitaciones de estas cifras: la fuente es una imagen fija, sin decodificación de video ni
varias capas; sirven para confirmar que la cadena 4K60 funciona por hardware, no como objetivo
de producto. Pendiente: memoria, temperatura y energía, y un dispositivo de gama media.
