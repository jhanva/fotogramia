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

Cómo repetir las mediciones de rendimiento integral (2026-12-16). Todas instalan solo el paquete
de prueba de su módulo (`dev.fotogramia.<módulo>.test`), no la app; no ejecutar `:app` ni
`:benchmark` en el teléfono personal. Con `ANDROID_SERIAL` fijado al dispositivo:

```text
gradlew :engine:playback:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=dev.fotogramia.engine.playback.PreviewLatencyTest
gradlew :core:media:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=dev.fotogramia.core.media.ThumbnailPerfTest
gradlew :engine:ai:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=dev.fotogramia.engine.ai.SegmenterTimingTest
gradlew :feature:editor:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=dev.fotogramia.feature.editor.ScrubbingFrameTest
```

y leer `adb logcat -s PERF:W SCRUB:W FotogramiaIA:I`. Para la base se usa un clon de `develop`
fuera del repo con las dos pruebas nuevas copiadas y los assets ignorados de `engine/ai` (el
manifiesto de modelos); `mismoProyectoNoRecarga` falla en la base porque esa versión recarga.

Resultado (2026-12-16, S23 Ultra SM-S918B, Android 17, debug, ADB inalámbrico, batería, teléfono
personal en uso; rondas alternadas base, rama, base, rama con estado térmico 2; la columna
"rama" incluye una ronda previa con estado térmico 1 cuando se indica):

| Medición | Base `develop` (2 rondas) | Rama (2 rondas) |
| --- | --- | --- |
| Segmentación vertical 256x256, mediana | 105,5 / 120,8 ms | 17,0 / 16,6 ms (10,1 ms con térmico 1) |
| Miniatura de imagen 4000x3000, 8 peticiones simultáneas | 634 / 1164 ms, 8 decodificaciones | 305 / 302 ms, 1 decodificación |
| Miniatura de imagen guardada (altura pedida 144) | 250x187, 182 KB | 193x144, 108 KB |
| Miniatura de video en frío, p50 | 18,1 / 31,4 ms | 31,9 / 28,6 ms |
| Salto hasta el primer cuadro, 1 carril, p50 | 117 / 171 ms | 126 / 177 ms |
| Salto hasta el primer cuadro, 2 carriles, p50 | 263 / 390 ms | 253 / 374 ms |
| Edición hasta el primer cuadro, 1 carril, p50 | 197 / 282 ms | 199 / 279 ms |
| Edición hasta el primer cuadro, 2 carriles, p50 | 268 / 362 ms | 262 / 348 ms |
| Mismo proyecto publicado de nuevo | recarga el reproductor | 0,1 ms, sin recarga |
| Arrastre, p50 y cuadros sobre 16,7 ms | 15,5 ms 30,3 % / 15,3 ms 30,5 % | 15,9 ms 35,3 % / 15,3 ms 29,5 % |
| Memoria PSS tras salto con 1 carril | 168 / 167 MB | 174 / 186 MB |

Lectura: la segmentación en CPU baja de forma clara (la conversión de entrada dominaba el
tiempo) y las peticiones simultáneas de miniaturas comparten una decodificación con 40 % menos de
bytes por imagen. Salto, edición, miniatura de video en frío, arrastre y memoria quedan dentro
del ruido entre rondas (la segunda ronda de ambas versiones es más lenta por temperatura): la
caché de maquetación de texto de la línea de tiempo no muestra mejora medible en esta prueba y se
retiró en la segunda ronda.

Segunda ronda (2026-12-16): el preview compara la clave `PreviewKey` en lugar del documento
completo, así que renombrar, bloquear una pista o importar un medio sin usarlo no recargan el
reproductor (mismo efecto que el proyecto idéntico: sin recompilar). Medición en el S23 Ultra,
debug, ADB inalámbrico, estado térmico 0, `PreviewLatencyTest` (p50 de 10 repeticiones en
caliente):

| Caso | Rama | Experimento: mismo reproductor con dos carriles | Experimento: `bufferForPlaybackMs` 100 |
| --- | --- | --- | --- |
| Bloquear y renombrar | 0,1 ms, sin recarga, cuadro correcto | 0,1 ms | 0,1 ms |
| Salto, 1 carril | 137 ms | 145 ms | 136 ms |
| Salto con modo de arrastre, 1 carril | 125 ms | 142 ms | 143 ms |
| Salto, 2 carriles | 256 ms | falla: el visor sigue en el cuadro anterior | 261 ms |
| Edición, 1 carril | 242 ms | 238 ms | 208 ms |
| Edición, 2 carriles | 259 ms | falla: el visor sigue en el cuadro anterior | 254 ms |
| Memoria PSS tras salto, 1 carril | 156 MB | 144 MB | sin medir |

Experimentos descartados:

- Saltar y recargar en el mismo `CompositionPlayer` con dos secuencias (PoC 1): en Media3 1.11.1
  el visor no vuelve a dibujar ni tras el salto ni tras la edición (las dos pruebas fallan por
  color). Se mantiene un reproductor nuevo por salto o edición con dos carriles.
- Modo de arrastre de Media3 en saltos de un carril: 125 a 143 ms frente a 136 a 145 ms sin él,
  dentro del ruido. El editor ya lo usa al arrastrar; no hay mejora que aplicar en saltos sueltos.
- `DefaultLoadControl` con 100 ms de búfer para empezar (por defecto 1000 ms): la edición de un
  carril baja a 208 ms, dentro del ruido de las rondas anteriores (197 a 282 ms), y salto y dos
  carriles no cambian. Se descarta: no hay mejora fuera del ruido y aumenta el riesgo de cortes al
  reproducir. La latencia de una edición real la fija la reconstrucción del grafo de Media3 tras
  `setComposition` (unos 100 ms más que un salto), no la compilación del documento.

Arrastre de la línea de tiempo tras la segunda ronda (`ScrubbingFrameTest`): p50 14,1 ms, p90
16,6 ms, 9,6 % sobre 16,7 ms, sin regresión frente a la primera ronda.
Limitaciones: debug, sin repetir en frío, un solo dispositivo de gama alta y la fuente es
sintética.

Limitaciones de estas cifras: la fuente es una imagen fija, sin decodificación de video ni
varias capas; sirven para confirmar que la cadena 4K60 funciona por hardware, no como objetivo
de producto. Pendiente: memoria, temperatura y energía, y un dispositivo de gama media.
