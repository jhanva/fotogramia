# fotogramia

Editor de video profesional para Android que funciona 100 % sin conexión: sin servidores, sin
cuentas, sin publicidad, sin marcas de agua y sin telemetría. Todo el procesamiento, incluida la
IA, ocurre en el dispositivo y nunca se modifican los archivos originales.

Estado: **versión 0.5.0, Fase 5 cerrada** (producción: robustez, rendimiento, accesibilidad,
regresión visual y distribución). Cambios por versión en [CHANGELOG.md](CHANGELOG.md); ver también
[docs/ROADMAP.md](docs/ROADMAP.md) y [docs/PROGRESS.md](docs/PROGRESS.md).

## Objetivo

Edición multipista para Reels, TikTok, Shorts, YouTube y publicidad: recortes, capas, texto,
transiciones, keyframes, efectos GPU, LUT, máscaras, audio multipista, subtítulos automáticos y
herramientas de IA local, con preview y export coherentes.

## Pila técnica

Kotlin, Jetpack Compose y Material 3 con sistema de diseño propio; Media3 (Transformer,
CompositionPlayer, ExoPlayer); MediaCodec, OpenGL ES y EGL; NDK y C++ donde se justifique;
Hilt, Coroutines y Flow, Room, DataStore y kotlinx-serialization; whisper.cpp, MediaPipe y
LiteRT para IA local. Detalle y versiones verificadas en [docs/RESEARCH.md](docs/RESEARCH.md).

## Documentación

- [AGENTS.md](AGENTS.md): reglas de trabajo.
- [docs/repo-workflow.md](docs/repo-workflow.md): ramas, commits, PR y versiones.
- [docs/RESEARCH.md](docs/RESEARCH.md): entorno, versiones, alcance de Media3 y viabilidad.
- [docs/ROADMAP.md](docs/ROADMAP.md): fases y pruebas de concepto.
- [docs/adr/](docs/adr/): decisiones de arquitectura.
- [docs/FEATURE_MATRIX.md](docs/FEATURE_MATRIX.md): estado de cada requisito.
- [docs/PERFORMANCE.md](docs/PERFORMANCE.md): mediciones en dispositivo.
- [docs/TESTING.md](docs/TESTING.md): tipos de prueba y regresión visual.
- [docs/RELEASE.md](docs/RELEASE.md): firma, AAB y comprobaciones antes de publicar.
- [docs/LICENSES.md](docs/LICENSES.md): inventario de licencias.
- [docs/PROGRESS.md](docs/PROGRESS.md): registro de progreso entre sesiones.

## Compilación

Requisitos: JDK 17 y Android SDK con la plataforma 37.1 (Compose 1.13 la exige) y build-tools
36. El NDK r30 LTS y CMake se usarán desde la Fase 4. Gradle se descarga con el wrapper.

1. Crear `local.properties` con la ruta del SDK, por ejemplo
   `sdk.dir=C\:\\Users\\<usuario>\\AppData\\Local\\Android\\Sdk`.
2. Compilar, pasar lint y pruebas unitarias:

   ```powershell
   .\gradlew.bat build
   ```

3. Pruebas instrumentadas (exportan videos sintéticos y verifican sus cuadros) con un
   dispositivo conectado:

   ```powershell
   .\gradlew.bat :engine:export:connectedDebugAndroidTest
   ```

4. Instalar la app de depuración: `.\gradlew.bat :app:installDebug`.
5. Versión de publicación (APK y AAB): ver [docs/RELEASE.md](docs/RELEASE.md).

## Licencia

El código de fotogramia se distribuye bajo la [licencia Apache 2.0](LICENSE); los avisos están
en [NOTICE](NOTICE). Las licencias de terceros se registran en `docs/LICENSES.md`.
