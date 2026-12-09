# Investigación técnica

Fecha de la investigación: 2026-12-07. Cada dato indica su fuente. Lo que no se pudo verificar
se marca como pendiente; no se completa de memoria.

## 1. Entorno de desarrollo (máquina del autor, 2026-12-07)

| Componente | Estado | Acción |
|---|---|---|
| JDK | OpenJDK 17.0.18 (Microsoft), `JAVA_HOME` definido | Suficiente: AGP 9.5 exige JDK 17 |
| Android SDK | `%LOCALAPPDATA%\Android\Sdk`, sin `ANDROID_HOME` | Usar `local.properties` |
| Plataformas | android-34, 35, 36 y 37.0 | Instaladas 36 y 37.0 el 2026-12-07 |
| Build-tools | 34.0.0, 35.0.0, 36.0.0, 37.0.0 | Instalada 36.0.0 el 2026-12-07 |
| cmdline-tools | 12.0 | Suficiente |
| platform-tools | adb 37.0.0 | Suficiente |
| Emulador | 36.4.10, AVD Pixel 6 con imagen android-37 de 16 KB (x86_64) | Útil para 16 KB; no sirve para medir codecs |
| NDK | r30 LTS `30.0.16248370` | Instalado el 2026-12-07 |
| CMake | 4.1.2 (del SDK) | Instalado el 2026-12-07 |
| Gradle | Sin instalación global | Wrapper con Gradle 9.6.0 |
| Android Studio | Rabbit 2, 2026.2.2 Patch 3 (build 262.10968.63.2622.17032966) | Instalado con winget el 2026-12-07 |
| Dispositivo físico | Ninguno conectado | Galaxy S23 Ultra necesario para medir |

Las instalaciones requieren permiso explícito del autor (ver `AGENTS.md`). Verificación de
integridad de lo instalado el 2026-12-07: el instalador de Android Studio coincide con el SHA-256
del manifiesto de winget (`0e790c95...29134c7fd`) y `studio64.exe`, `cmake.exe` y `clang.exe`
del NDK tienen firma Authenticode válida de Google LLC. Los paquetes del SDK se descargaron con
`sdkmanager` desde el repositorio oficial de Google.

## 2. Versiones verificadas

| Pieza | Versión estable | Fuente |
|---|---|---|
| Media3 | 1.11.1; pre-release 1.12.0-rc01 (2026-11-25) | developer.android.com/jetpack/androidx/releases/media3 |
| Android Gradle Plugin | 9.5.x; Gradle 9.6.0; JDK 17; API máx. 37; NDK por defecto 28.2.13676358 | developer.android.com/build/releases/gradle-plugin |
| NDK | r30 LTS `30.0.16248370`; r31 beta 1 | developer.android.com/ndk/downloads |
| Kotlin | 2.5.0 (2026-12-02) | kotlinlang.org/docs/releases.html |
| Compose | ui/foundation/runtime 1.13.1; material3 1.5.0 | tabla de versiones de Jetpack (2026-12-03) |
| Android Studio | Rabbit 2, 2026.2.2 Patch 3 | developer.android.com/studio/releases |
| LiteRT | `com.google.ai.edge.litert:litert:2.3.0`, `litert-gpu` (API 24+) | developers.google.com/edge/litert |
| MediaPipe Tasks | `com.google.mediapipe:tasks-vision` (versión no fijada en la página) | developers.google.com/edge/mediapipe |
| whisper.cpp | Licencia MIT; ejemplo `examples/whisper.android` | github.com/ggml-org/whisper.cpp |
| ONNX Runtime | Licencia MIT; versión Android pendiente | github.com/microsoft/onnxruntime |
| FFmpeg | 9.1 "Gauss" (2026-11-20) | ffmpeg.org/download.html |

Pendientes de resolver contra Maven al crear `gradle/libs.versions.toml`: BOM de Compose, Hilt,
Room, DataStore, kotlinx-serialization, ONNX Runtime Android y MediaPipe Tasks.

## 3. Requisitos de Google Play que condicionan el diseño

- Desde el 2026-08-31 las apps nuevas y actualizaciones deben tener targetSdk 36
  (developer.android.com/google/play/requirements/target-sdk).
- Páginas de 16 KB: desde el 2027-02-01 no se pueden publicar actualizaciones sin soporte en
  apps con target 35+. NDK r28+ y AGP 8.5.1+ (con bibliotecas sin comprimir) alinean por
  defecto (developer.android.com/guide/practices/page-sizes). Verificación:
  - `zipalign -c -P 16 -v 4 app.apk`
  - `llvm-objdump -p lib.so | grep LOAD` (alineación 2**14 o mayor)
  - `bundletool dump config --bundle=app.aab | grep alignment` (`PAGE_ALIGNMENT_16K`)
  - `adb shell getconf PAGE_SIZE` en el dispositivo de prueba
- Media3 1.9 subió su minSdk a 23; la página de versiones menciona además 24 sin fecha.
  LiteRT exige 24. Decisión del proyecto: minSdk 29 (ADR-0007).

## 4. Qué resuelve Media3

Según developer.android.com/media/implement/editing-app, /media/media3/transformer y las notas
de versión:

- `Composition` con varias `EditedMediaItemSequence` que combinan video, imágenes y audio;
  `EditedMediaItem` con `Effects`; recorte con `MediaItem.ClippingConfiguration`.
- Preview en tiempo real de la misma `Composition` con `CompositionPlayer`. Se publicó en 1.9
  como `@ExperimentalApi`; las notas posteriores no aclaran si dejó de serlo. Se trata como
  inestable.
- Composición de secuencias con `VideoCompositorSettings` (el demo de composición hace 2x2 y
  PiP). `Composition.Builder.setVideoFrameAggregationParameters` (1.12.0-alpha01) corrige
  caídas de cuadros en multi-secuencia.
- Efectos: `Presentation`, `ScaleAndRotateTransformation`, `Crop`, `MatrixTransformation`,
  `OverlayEffect` con `TextOverlay`, `DrawableOverlay` y `LottieOverlay` (módulo
  `media3-effect-lottie` desde 1.10). Efectos propios con `GlEffect`, `GlShaderProgram` y
  `BaseGlShaderProgram`.
- Velocidad: `EditedMediaItem.Builder#setSpeed()` (1.9) y `setSpeed(SpeedParameters)` con
  conservación de tono (1.11).
- Audio: cadenas de `AudioProcessor`, `ChannelMixingAudioProcessor`, `DefaultAudioMixer`.
- HDR: `HDR_MODE_KEEP_HDR`, tone mapping por OpenGL (API 29+) o por MediaCodec. La
  documentación se contradice sobre la API mínima para conservar HDR: API 31 con
  `FEATURE_HdrEditing` en una página y API 33 en otra. Se detectará en tiempo de ejecución.
- Muxers: `InAppMp4Muxer` e `InAppFragmentedMp4Muxer`; edit lists MP4 experimentales
  (`experimentalSetMp4EditListTrimEnabled`).
- Extracción de cuadros: `androidx.media3.inspector.frame.FrameExtractor`
  (`media3-inspector-frame`, 1.10+).
- Codificador con fallback: `DefaultEncoderFactory`.
- Media3 es Apache 2.0 (github.com/androidx/media).

## 5. Qué necesita motor propio

1. Documento de proyecto, pistas, EDL e historial: Media3 no los tiene. El motor propio compila
   el documento a una `Composition`.
2. Transiciones con solapamiento real: no hay API documentada. Se plantea colocar los clips
   solapados en secuencias distintas y mezclarlos en un compositor GPU propio.
3. Keyframes e interpolaciones (Bézier, spring, bounce, hold).
4. Máscaras, chroma y luma key, modos de fusión, LUT .cube y catálogo de efectos con
   manifiesto, como `GlShaderProgram` propios.
5. Texto avanzado (multi-estilo, por letra, karaoke): render propio a textura.
6. Timeline táctil con miniaturas y formas de onda.
7. Reversa (pre-render con MediaCodec) y congelar cuadro (`FrameExtractor`).
8. Curvas de velocidad: `setSpeed` es constante por ítem; se aproxima por segmentos o remapeo
   temporal propio.
9. Estabilización: estimación de movimiento propia.
10. DSP de audio: EQ, compresor, limitador, ducking, normalización, BPM y medidores.
11. Gestor de modelos, transcripción y segmentación.
12. Persistencia atómica, recuperación y relocalización de medios.

## 6. FFmpeg

- FFmpegKit (arthenica) quedó archivado el 2026-07-02 y retirado oficialmente: descartado.
- FFmpeg es LGPL 2.1+ salvo que se compile con partes GPL. Para usarlo en LGPL: sin
  `--enable-gpl` ni `--enable-nonfree`, enlace dinámico, distribuir la fuente correspondiente
  y cumplir la lista de ffmpeg.org/legal.html. La misma página advierte sobre patentes.
- El módulo `decoder_ffmpeg` de Media3 solo decodifica audio (`FfmpegAudioRenderer`) y su
  build documentado es para Linux o macOS con FFmpeg 6.0.
- Decisión: no incluir FFmpeg salvo que la PoC 6 lo justifique (ADR-0010).

## 7. IA local

- whisper.cpp (MIT): tabla oficial de disco y memoria: tiny 75 MiB / ~273 MB, base 142 MiB /
  ~388 MB, small 466 MiB / ~852 MB, medium 1.5 GiB / ~2.1 GB. Cuantización q5_0 documentada.
  Timestamps por palabra con `-ml 1`, marcado como experimental. VAD con Silero.
- MediaPipe Tasks para Android: Face Detector, Face Landmarker, Image Segmenter, Interactive
  Segmenter, Object Detector, Pose Landmarker, Audio Classifier, entre otras. Internamente
  ejecutan LiteRT.
- Image Segmenter: SelfieSegmenter 256x256 (latencia en Pixel 6 según Google: ~33 ms CPU),
  HairSegmenter, SelfieMulticlass, DeepLab-V3. La página no indica licencias de los modelos:
  se verificarán una por una antes de integrarlos.
- LiteRT 2.3.0 con aceleración CPU, GPU y NPU.
- ONNX Runtime (MIT): solo si un modelo necesario no existe en formato LiteRT.
- 2026-12-09: `tasks-core` 1.3.0 de MediaPipe depende de `transport-backend-cct` 3.1.0, que
  declara `INTERNET`; su `libmediapipe_tasks_jni.so` pesa 16,6 MB en arm64-v8a. `litert` 2.4.1
  no declara permisos y `libLiteRt.so` pesa 5,9 MB. Decisión: LiteRT sin MediaPipe (ADR-0021).
- 2026-12-09: desde 2.1.0 `litert` depende de la entrega de IA de Play (licencia propietaria de
  Play Core y servicios de Google Play). Se fija `litert` y `litert-gpu` 1.4.2 (Apache 2.0, sin
  dependencias ni permisos, alineados a 16 KB): 4,3 y 2,5 MB en arm64-v8a.

## 8. Viabilidad en un móvil

Viable con trabajo propio: núcleo de edición, multipista, texto, efectos GPU, LUT, máscaras
geométricas, chroma key, transiciones, keyframes, audio multipista con DSP básico, plantillas,
subtítulos con whisper base o small, segmentación de personas, detección facial, reencuadre por
detección, eliminación de silencios, BPM, cortes por reglas, export 1080p y 4K donde el
codificador lo soporte.

Viable con limitaciones a medir:
- Preview de proyectos complejos: resolución reducida o proxies. El export no hereda la
  reducción, pero puede ser más lento que tiempo real.
- Reversa, estabilización y rampas de velocidad finas: pre-render o proxies.
- Transcripción: small necesita ~852 MB; en gama media se usará base o tiny.
- Timestamps por palabra experimentales: el karaoke puede requerir ajuste manual.
- HDR real según API, codificador y `FEATURE_HdrEditing`.
- Seguimiento: viable para caras y personas; objeto arbitrario requiere evaluar un modelo.
- Reducción de ruido de audio: DSP clásico o modelo pequeño con licencia verificada.

Probablemente no viable o solo experimental, pendiente de benchmark (no se elimina del
alcance): superresolución de video completo, interpolación de cuadros e inpainting de video.

## 9. Riesgos

| Riesgo | Mitigación |
|---|---|
| `CompositionPlayer` experimental; 1.12 ya elimina APIs | Aislar tras `PreviewEngine`, fijar versión, plan B con pipeline propio |
| Transiciones sin API pública suficiente | PoC 2 al inicio; si falla, compositor EGL propio |
| Fragmentación de codecs | `MediaCodecList`, fallback del encoder, matriz de dispositivos |
| Memoria nativa (texturas, modelos) | Límites por proyecto, liberación explícita, Perfetto |
| Licencias de modelos y fuentes | `docs/LICENSES.md` con origen y hash |
| Un solo dispositivo de referencia | Conseguir uno de gama media; documentar la cobertura real |
| Patentes de codecs | Codecs del sistema vía MediaCodec |

## 10. Resultados de pruebas de concepto

Ejecutadas el 2026-12-07 en Galaxy S23 Ultra (SM-S918B, Snapdragon 8 Gen 2, Android 17, API 37)
con `.\gradlew.bat :engine:export:connectedDebugAndroidTest`: 7 pruebas, 0 fallos. Los colores
se leen del archivo exportado con `MediaMetadataRetriever`.

| PoC | Estado | Evidencia |
|---|---|---|
| 1. Multipista en preview | **Superada con limitación** | Fase 1: con un carril y con dos (fundidos) el visor coincide con el clip bajo el cabezal tras salto, arrastre y reproducción. Con dos carriles el visor se actualiza al soltar el arrastre (ver hallazgos de la Fase 1) |
| 2. Transición con solapamiento real | **Superada** | Fundido rojo a azul: rgb(255,1,0) a 1,0 s, rgb(129,1,128) a 2,5 s, rgb(1,0,255) a 4,0 s. Cortinilla a 2,5 s: izquierda rgb(1,0,255), derecha rgb(255,1,0) |
| 3. Coherencia preview/export | **Superada** | `PreviewCoherenceTest` (2 de 2): píxel central del preview frente al export, tolerancia 16 por canal. Un carril a 3 s: rgb(40,200,60) frente a rgb(39,200,61). Fundido a 1,75 s: rgb(135,120,50) frente a rgb(129,124,50) |
| 4. Keyframes en shader propio | **Superada** | Gris 40 con brillo de 0 a 0,5 en 2 s, clip que empieza en 1 s: 44 a 1,05 s, 104 a 2,0 s, 166 a 3,5 s (esperado 41, 104, 168). Confirma que la base de tiempos de los efectos es el inicio del clip en la timeline |
| 5. Export 4K60 HEVC | **Superada** | 5 s de 3840x2160 a 60 fps con efecto animado en 2388 ms con `c2.qti.hevc.encoder`. Fuente sintética fija: no incluye decodificación de video real |
| 6. Formatos de entrada | Detección superada | Decodificadores por hardware para H.264, HEVC, VP9 y AV1, todos hasta 4K60. Prueba con archivos reales en Fase 1 (importación) |
| 7. whisper.cpp | Pasa a Fase 4 | Requiere autorización para agregar el modelo |
| 8. Segmentación | Pasa a Fase 4 | Requiere autorización para agregar el modelo |
| 9. Timeline con 200 clips | **Superada** | Build release, desplazamiento continuo a 120 Hz: 3,7 % de cuadros lentos, p50 5 ms, p90 9 ms, p99 12 ms (`dumpsys gfxinfo`). En debug sale 28 %: medir siempre en release |

Hallazgos de las pruebas:
- El brillo aditivo da 40 + 0,25 x 255 = 104 exacto: en SDR los shaders propios reciben el
  color con la codificación de pantalla (no lineal), al contrario de lo que sugiere la
  documentación de los shaders internos de Media3. Los efectos de color se diseñarán con esa
  convención y una prueba golden por efecto.
- Codificadores por hardware del S23 Ultra: `c2.qti.avc.encoder` y `c2.qti.hevc.encoder` hasta
  4K60; `c2.qti.hevc.encoder.hdr` es el único con `FEATURE_HdrEditing`. AV1 y VP9 solo por
  software.
- HDR con Media3 1.11.1 en el S23 (bloque F, ADR-0020): conservar HLG funciona con un solo carril
  de video HDR, también con escala, máscara y efectos propios. Con varias secuencias, los cuadros
  SDR de relleno de los huecos lanzan `IllegalArgumentException` ("SDR to HDR tonemapping is not
  supported") en otro hilo y cierran el proceso; el texto (`CanvasOverlay`) y las imágenes SDR
  hacen fallar el export.
- El shader de superposiciones de Media3 mezcla con alfa sin premultiplicar, pero los bitmaps de
  Android están premultiplicados (bloque E, ADR-0019).
- El emparejamiento por depuración inalámbrica crea dos transportes adb para el mismo teléfono;
  Gradle falla con dos. Se deja uno solo con `adb disconnect <ip:puerto>`.

Hallazgos verificados en el código fuente de Media3 1.11.1:
- `DefaultVideoCompositor` dibuja la primera secuencia encima, con mezcla alfa, y la usa como
  primaria para los tiempos y el tamaño de salida. Por eso ambos carriles cubren toda la
  duración con huecos (`EditedMediaItemSequence.Builder.addGap`).
- `VideoCompositorSettings.getOverlaySettings(inputId, presentationTimeUs)` permite variar la
  opacidad por cuadro (`StaticOverlaySettings.setAlphaScale`), suficiente para fundidos.
- `ExportResult.durationMs` está obsoleto; se usa `approximateDurationMs`.
- Compose 1.13.1 exige `compileSdk` 37 con revisión menor 1 (`compileSdkMinor = 1`).

Hallazgos de la Fase 1 (Media3 1.11.1, S23 Ultra, Android 17):
- `CompositionPlayer` usa por defecto `SingleInputVideoGraph`, que rechaza
  `VideoCompositorSettings`. Una composición de dos secuencias necesita
  `CompositionPlayer.Builder.setVideoGraphFactory(MultipleInputVideoGraph.Factory())`.
- Con `MultipleInputVideoGraph`, después de un salto el reproductor informa READY pero deja de
  entregar cuadros. Volver a cargar la composición en el mismo reproductor no lo resuelve; crear
  un reproductor nuevo en la posición pedida sí (20 a 27 ms). Por eso el compilador solo abre un
  segundo carril cuando hay transiciones, el proyecto sin transiciones usa el grafo de una
  entrada, y con dos carriles cada salto recrea el reproductor. Limitación: con dos carriles el
  visor no sigue el dedo durante el arrastre, solo al soltar.
- `ServiceCompat.startForeground` de androidx.core 1.19.1 enmascara el tipo con `0x40000FFF`
  (tipos de API 34) y borra `mediaProcessing` (`0x2000`); Android rechaza entonces el servicio
  con tipo "none" (`InvalidForegroundServiceTypeException`). Se llama a
  `Service.startForeground(id, notificación, tipo)` directamente. En API 34 se usa `dataSync`,
  porque `mediaProcessing` existe desde API 35.
- Hilt 2.61 trae kotlin-metadata-jvm 2.3, que no lee metadatos de Kotlin 2.5: se fija
  kotlin-metadata-jvm 2.5.0 en `ksp` y `annotationProcessor`.
- KSP 2.3.15 falla de forma intermitente con compilación incremental ("Number of loaded files in
  snapshots differs"): `ksp.incremental=false`.

Hallazgos de la Fase 2 (Media3 1.11.1, comprobados con `javap` sobre los artefactos):
- `CompositionPlayerInternal.setCompositionInternal` pasa `Composition.effects` al grafo de
  preview (`setCompositionEffects` para video y `setAudioProcessors` para audio), así que los
  efectos de composición (fondo y texto) se ven igual en preview y export.
- `GainProcessor` con un `GainProvider` propio aplica volumen y fundidos por clip. El contador de
  muestras arranca en `StreamMetadata.positionOffsetUs` en cada vaciado; si
  `isUnityUntil(0)` devuelve `C.TIME_END_OF_SOURCE` el procesador queda inactivo.
- `GaussianBlur(sigma)` y `Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP` bastan para el fondo
  desenfocado compilando la pista principal dos veces. `GaussianBlurWithFrameOverlaid` no sirve
  sin perder resolución, porque superpone el cuadro nítido escalado desde la entrada ya recortada.
- `CanvasOverlay(useInputFrameSize = true)` dibuja con `android.graphics` sobre un mapa de bits
  del tamaño del cuadro, base del texto (`TextLayerOverlay`).
- `CompositionPlayer` calcula la duración de cada secuencia con
  `EditedMediaItem.getPresentationDurationUs`, que exige `setDurationUs` con la duración completa
  del medio; sin ella falla con `IllegalStateException` al cargar la composición. Transformer no
  la necesita, por eso las pruebas de export pasaban. El compilador la fija en videos y audios.
- Con varias secuencias, volver a cargar la composición en el mismo `CompositionPlayer` no
  redibuja el visor (el mismo síntoma que los saltos en la PoC 1); se recrea el reproductor.
- Fuentes en el Galaxy S23 Ultra (medido con `TextFontTest`): `Typeface.SERIF`, `MONOSPACE`,
  `create("serif")` y `sans-serif-condensed` miden igual que la sans del sistema, y
  `create(SANS_SERIF, BOLD)` o `create(DEFAULT, 400, true)` no cambian el dibujo. Funcionan
  `Typeface.createFromFile` sobre `/system/fonts` (Noto Serif, Droid Sans Mono, Roboto variable
  con `wdth` 75) y `create("sans-serif", estilo)`. `SystemTypefaces` usa esas vías.
- `DefaultVideoCompositor` elige el cuadro de cada entrada secundaria por la marca de tiempo más
  cercana a la de la principal, y `getOverlaySettings(inputId, pts)` recibe la marca del cuadro de
  esa entrada, no la de salida. Medido en el S23 con imágenes y con video: las entradas
  secundarias van unos dos cuadros desfasadas (0,11 de progreso en una transición de 0,6 s). Los
  huecos de una secuencia son cuadros vacíos a 30 fps (`GapSignalingAssetLoader`). Por eso solo
  el carril superior decide la visibilidad en las transiciones (ADR-0014).

Hallazgos de la Fase 3, bloque A (Media3 1.11.1, leídos en las fuentes y medidos en el S23):
- `EditedMediaItem.Builder.setSpeed(SpeedProvider)` aplica la velocidad en `CompositionPlayer`
  (`SpeedChangingMediaSource`) y en Transformer (`SpeedChangingAudioProcessor` y el ajuste de
  marcas de video). El proveedor recibe el tiempo desde el inicio del tramo recortado.
  `SpeedParameters(provider, shouldMaintainPitch)` es experimental y decide el tono del audio.
- La duración resultante la calcula `SpeedProviderUtil.getDurationAfterSpeedProviderApplied`:
  suma cada tramo dividido por su velocidad en `float` y redondea hacia abajo. `SpeedMap` usa la
  misma fórmula para que la timeline y el archivo coincidan.
- Reversa: no hay inversión en Media3. Se recodifica con todos los cuadros clave
  (`VideoEncoderSettings.setiFrameIntervalSeconds(0f)`, que además fuerza la transcodificación)
  y se remuxan las muestras en orden inverso con `MediaExtractor` y `MediaMuxer`; el audio se
  decodifica a PCM, se lee al revés y se codifica a AAC.
- Una vez, tras reinstalar con una sesión abierta, el visor falló con
  `IllegalStateException: Source not found` en `DefaultAudioMixer.getSourceById` al llegar al
  final y desplazar. No se reprodujo en tres intentos; el visor recrea el reproductor una vez.

Hallazgos de la Fase 3, bloque B (medidos en el S23 con `KeyframeExportTest`):
- El codificador de Transformer descarta el canal alfa de la salida del compositor sin mezclarlo
  con negro: un cuadro blanco con alfa 0,3 sale blanco. Por eso el fondo sólido se rellena siempre
  con `BackgroundFillEffect`, también el negro por defecto.
- Con `setSpeed`, los efectos de video reciben marcas de tiempo ya cambiadas de velocidad (tiempo
  de proyecto): la base `timelineStartUs` del clip sirve para evaluar los keyframes también a 2x y
  en un clip invertido.

Hallazgos de la Fase 3, bloque C (Media3 1.11.1, leídos con `javap` y medidos en el S23):
- Los modos de fusión no se pueden aplicar a capas de video: `DefaultCompositorGlProgram` es
  interno y fija la mezcla alfa normal, `Transformer.Builder` no expone una fábrica de grafo de
  video y solo `CompositionPlayer.Builder.setVideoGraphFactory` existe. Por eso la fusión se
  limita a imágenes, dibujadas como efecto de composición sobre la salida del compositor
  (ADR-0017).
- Con `precision mediump float`, un hash de ruido basado en `sin()` de coordenadas de píxel
  queda casi constante en la GPU del S23 y desplazó la media del grano 63 niveles. Los shaders
  con ruido usan `highp` y un hash aritmético sin `sin()`.
- Las LUT se suben como un atlas 2D RGBA8 de cortes azules con `GL_LINEAR`; la interpolación
  entre cortes se hace en el shader. Con una tabla de gamma de 9 puntos el export queda dentro
  de la tolerancia de 12 niveles de la prueba respecto de la interpolación trilineal en Kotlin.

Hallazgos de la Fase 3, bloque D (Media3 1.11.1, leídos con `javap` y medidos en el S23 con
`MixerExportTest`):
- Los procesadores de audio de `Composition.Builder.setEffects` se aplican sobre la mezcla en el
  export (`AudioGraph`) y en la vista previa (`CompositionPlayerInternal` los pasa a
  `PlaybackAudioGraphWrapper.setAudioProcessors`). No hay procesadores por secuencia.
- `AudioGraph` configura el mezclador con el formato de salida de la primera entrada registrada
  (PCM de 16 bits al decodificar) y `AudioGraphInput` adapta cada entrada a ese formato con un
  `ChannelMixingAudioProcessor`. La suma se recorta antes de los procesadores de la composición:
  dos tonos de 0,8 en fase salieron con RMS 0,757, que es una onda recortada en 1 y luego bajada
  al techo de -1 dBFS (0,85 por 0,891). Con 12 dB de margen por clip el limitador deja 0,63, lo
  esperado. Si la primera entrada fuera mono, las demás se reducirían a mono: por eso la cadena
  de cada clip sale siempre en estéreo.
- `GainProcessor` y los procesadores propios cuentan las muestras desde el `positionOffsetUs` del
  vaciado; la base de tiempos de clip de la Fase 2 sigue valiendo para la atenuación y los
  keyframes de volumen.
