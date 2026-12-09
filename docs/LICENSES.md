# Inventario de licencias

Toda dependencia, modelo, fuente, LUT o recurso de terceros se registra aquí antes de
integrarse. La licencia se lee del POM publicado en Maven (o de la fuente oficial indicada).
Última revisión: 2026-12-09.

## Dependencias incluidas en la app

| Artefacto | Versión | Licencia | Origen |
|---|---|---|---|
| androidx.media3:media3-transformer | 1.11.1 | Apache 2.0 | Google Maven |
| androidx.media3:media3-effect | 1.11.1 | Apache 2.0 | Google Maven |
| androidx.media3:media3-common | 1.11.1 | Apache 2.0 | Google Maven |
| androidx.compose (BOM) | 2026.12.00 | Apache 2.0 | Google Maven |
| androidx.compose.material3:material3 | 1.5.0 | Apache 2.0 | Google Maven |
| androidx.activity:activity-compose | 1.13.0 | Apache 2.0 | Google Maven |
| androidx.core:core-ktx | 1.19.1 | Apache 2.0 | Google Maven |
| androidx.lifecycle:lifecycle-runtime-compose | 2.11.1 | Apache 2.0 | Google Maven |
| org.jetbrains.kotlin:kotlin-stdlib | 2.5.0 | Apache 2.0 | Maven Central |
| org.jetbrains.kotlinx:kotlinx-serialization-json | 1.13.0 | Apache 2.0 | Maven Central |
| org.jetbrains.kotlinx:kotlinx-coroutines-android | 1.11.0 | Apache 2.0 | Maven Central |
| com.google.dagger:hilt-android | 2.61 | Apache 2.0 | Maven Central |
| androidx.navigation:navigation-compose | 2.10.2 | Apache 2.0 | Google Maven |
| androidx.hilt:hilt-navigation-compose | 1.4.0 | Apache 2.0 | Google Maven |
| androidx.lifecycle:lifecycle-viewmodel-compose | 2.11.1 | Apache 2.0 | Google Maven |
| com.google.ai.edge.litert:litert | 1.4.2 | Apache 2.0 | Google Maven (sin dependencias) |
| com.google.ai.edge.litert:litert-gpu | 1.4.2 | Apache 2.0 | Google Maven (litert-api y litert-gpu-api, sin dependencias) |

Las dependencias transitivas de AndroidX y Media3 son de Google y publican Apache 2.0; se
generará un inventario transitivo automático antes de la primera publicación (Fase 5).

## Solo para compilar o probar (no se distribuyen)

| Artefacto | Versión | Licencia |
|---|---|---|
| com.android.tools.build:gradle | 9.5.3 | Apache 2.0 |
| Gradle (wrapper) | 9.6.0 | Apache 2.0 |
| junit:junit | 4.13.2 | Eclipse Public License 1.0 |
| com.google.truth:truth | 1.4.5 | Apache 2.0 (POM padre) |
| androidx.test.ext:junit | 1.3.0 | Apache 2.0 |
| androidx.test:runner | 1.7.0 | Apache 2.0 |
| org.jetbrains.kotlinx:kotlinx-coroutines-test | 1.11.0 | Apache 2.0 |
| com.google.dagger:hilt-compiler (procesador KSP) | 2.61 | Apache 2.0 |
| org.jetbrains.kotlin:kotlin-metadata-jvm (procesador de Hilt) | 2.5.0 | Apache 2.0 |
| com.google.devtools.ksp (plugin) | 2.3.15 | Apache 2.0 |

## Bibliotecas nativas

| Biblioteca | Origen | Alineación 16 KB |
|---|---|---|
| libandroidx.graphics.path.so | androidx.graphics (transitiva de Compose), Apache 2.0 | APK verificado con `zipalign -c -P 16` |
| libfotogramia_whisper.so | whisper.cpp v1.9.6 (MIT) compilado con el NDK 30 junto con el puente JNI propio; el código fuente se descarga en el build y se verifica por SHA-256 | Enlazada con `-z max-page-size=16384`; segmentos LOAD alineados a 16 KB |
| libtensorflowlite_jni.so | `com.google.ai.edge.litert:litert:1.4.2`, Apache 2.0 | Segmentos LOAD alineados a 16 KB en el AAR |
| libtensorflowlite_gpu_jni.so | `com.google.ai.edge.litert:litert-gpu:1.4.2`, Apache 2.0 | Segmentos LOAD alineados a 16 KB en el AAR |

## Modelos de IA, fuentes, LUT y recursos

Modelos autorizados el 2026-12-09, con tamaño, fuente y SHA-256 en `docs/AI_MODELS.md`:

| Modelo | Licencia |
|---|---|
| whisper base q5_1 (incluido) y small q5_1 (opcional, desde archivo) | MIT |
| Silero VAD 6.2.0 | MIT |
| MediaPipe selfie_segmenter (cuadrado y horizontal) | Apache 2.0 |
| MediaPipe blaze_face_full_range | Apache 2.0 |
| Real-ESRGAN general x4v3 (LiteRT) | BSD-3-Clause |

No se usa MediaPipe Tasks: su dependencia `com.google.android.datatransport:transport-backend-cct`
3.1.0 declara el permiso `INTERNET` (ADR-0021).

## Licencia del proyecto

Apache 2.0, con el texto oficial en `LICENSE` y los avisos en `NOTICE`. Las dependencias
incluidas hoy en la app usan Apache 2.0; los modelos y bibliotecas autorizados para la Fase 4
usan MIT, Apache 2.0 o BSD-3-Clause, compatibles con ella. JUnit (EPL 1.0) solo se usa en las
pruebas y no se distribuye.
