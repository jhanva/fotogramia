# fotogramia

Editor de video profesional para Android que funciona 100 % sin conexión: sin servidores, sin
cuentas, sin publicidad, sin marcas de agua y sin telemetría. Todo el procesamiento, incluida la
IA, ocurre en el dispositivo y nunca se modifican los archivos originales.

Estado: **Fase 0 cerrada**; empieza la Fase 1 (editor mínimo real). Todavía no hay editor
utilizable. Ver [docs/ROADMAP.md](docs/ROADMAP.md) y [docs/PROGRESS.md](docs/PROGRESS.md).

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
- [docs/LICENSES.md](docs/LICENSES.md): inventario de licencias.
- [docs/PROGRESS.md](docs/PROGRESS.md): registro de progreso entre sesiones.

## Compilación

Se documentará al crear el proyecto Gradle en la Fase 0. Requisitos previstos: JDK 17,
Android SDK con plataformas 36 y 37, build-tools 36, NDK r30 LTS y CMake.

## Licencia

Pendiente de decidir antes de la primera publicación. Las licencias de terceros se registran en
`docs/LICENSES.md`.
