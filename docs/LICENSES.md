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

## Modelos de IA, fuentes, LUT y recursos

Ninguno todavía.

## Licencia del proyecto

Apache 2.0, con el texto oficial en `LICENSE` y los avisos en `NOTICE`. Todas las dependencias
incluidas en la app usan Apache 2.0; JUnit (EPL 1.0) solo se usa en las pruebas y no se
distribuye.
