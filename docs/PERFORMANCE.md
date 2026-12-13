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
| 2026-12-11 | S23 Ultra | Segmentador de selfies en CPU (XNNPACK, 4 hilos), hilo propio | 256x256: mediana 44 ms; 256x144: mediana 25 ms. La GPU no es posible: el delegado de LiteRT 1.4.2 no admite la operación `Convolution2DTransposeBias` del modelo | `SegmenterTimingTest`, 30 repeticiones |
| 2026-12-11 | S23 Ultra | Vista previa con recorte de persona, video vertical 1080x1920 a 30 fps | Antes (espera la máscara en cada cuadro): 18 a 23 cuadros/s. Ahora (segmentador en su hilo): 30 cuadros/s con 15 máscaras/s | `PersonPreviewFpsTest`, diagnóstico del efecto cada 2 s |
| 2026-12-11 | S23 Ultra | Export de una foto de 16320x12240 (200 MP) a 1080x1920, 2 s | 1201 ms, sin agotar la memoria (Media3 reduce la imagen al decodificar) | `HugeImageExportTest` |
| 2026-12-11 | S23 Ultra | Arranque en frío hasta la lista de proyectos, release, 10 iteraciones | Sin compilar: mediana 264 ms (230 a 282). Con perfil de referencia: mediana 247 ms (227 a 256) | `StartupBenchmark` (Macrobenchmark 1.5.0, `timeToInitialDisplayMs`), con traza de Perfetto por iteración |
| 2026-12-12 | S23 Ultra | Arrastre de la línea de tiempo (30 clips, 3 pistas), debug, 120 Hz, 3 corridas | Fase 6: p50 14,3 a 14,8 ms, p90 17,1 a 17,6 ms, 12 a 16 % sobre 16,7 ms. Antes de la Fase 6 (`eee5357`): p50 14,2 a 14,5 ms, p90 16,8 a 17,2 ms, 10 a 14 % sobre 16,7 ms. Sin diferencia fuera del ruido entre corridas | `ScrubbingFrameTest` (`FrameMetrics.TOTAL_DURATION`, eventos reales cada 8 ms) |

Aviso: las pruebas conectadas de `:benchmark` instalan la app real. Hasta el 2026-12-11 Gradle
la desinstalaba al terminar y con ella se borraban los proyectos del teléfono;
`gradle.properties` fija `android.injected.androidTest.leaveApksInstalledAfterRun=true` para
evitarlo (comprobado: el proyecto de prueba sigue tras una ejecución).

Cómo repetir las mediciones del bloque C: `./gradlew :app:generateBaselineProfile` regenera el perfil
de referencia (arranque y lista de proyectos) y `./gradlew :benchmark:connectedBenchmarkReleaseAndroidTest`
mide el arranque; las trazas de Perfetto quedan en `benchmark/build/outputs/connected_android_test_additional_output`.

Cómo repetir la medición del arrastre (Fase 6, bloque G): `./gradlew :feature:editor:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=dev.fotogramia.feature.editor.ScrubbingFrameTest`
y leer la línea `SCRUB` de `adb logcat`. Mide solo la interfaz en debug (los medios no existen), sirve
para comparar antes y después, no como cifra absoluta.

Limitaciones de estas cifras: la fuente es una imagen fija, sin decodificación de video ni
varias capas; sirven para confirmar que la cadena 4K60 funciona por hardware, no como objetivo
de producto. Pendiente: memoria, temperatura y energía, y un dispositivo de gama media.
