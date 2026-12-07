# Progreso

Registro entre sesiones. La entrada más reciente va arriba.

## 2026-12-07 - Fase 1: editor mínimo real

Hecho y verificado en el S23 Ultra:
- Proyectos: crear con formato, renombrar, duplicar, borrar. Importación desde el selector de
  fotos con lectura de metadatos y huella de archivo; relocalización de medios faltantes.
- Editor: preview con `CompositionPlayer`, timeline táctil propia (zoom, arrastre, recorte por
  asas, mover, dividir, duplicar, unir, borrar, fundido), silenciar pista, deshacer y rehacer,
  autoguardado.
- Export desde la app con servicio en primer plano, progreso, cancelación y guardado en
  `Movies/fotogramia`. Probado: exportar, cancelar sin dejar archivo parcial, resultado de
  12,5 s en H.264 sin audio. Compartir no se probó en el teléfono para no mostrar contactos.
- Interfaz según `docs/DESIGN.md`: tarjetas de formato para empezar, miniatura real de cada
  proyecto, botón ancho "Nuevo proyecto", píldora de tiempo sobre el cabezal, asas con flechas y
  botón "+" al final de la pista.
- Editor según `docs/DESIGN.md`: cabecera con resolución y fps, transporte con el tiempo al centro
  y deshacer/rehacer, controles flotantes (silencio, pantalla completa), cabecera de pista, barra
  contextual y panel de transiciones con vista previa animada, duración y "Aplicar a todos" (un
  solo paso de deshacer). El visor se redibuja al cambiar de tamaño en pausa.
- PoC 1, 3 y 9 superadas (ver `docs/RESEARCH.md` y `docs/PERFORMANCE.md`).
- Corregido: servicio de export rechazado en Android 17 por el tipo "none" (máscara de
  `ServiceCompat`); el texto de la pantalla de export dice "sin audio" cuando no lo hay.

Limitaciones conocidas: con dos carriles el visor solo se actualiza al soltar el arrastre;
historial de deshacer en memoria (ADR-0004).

## 2026-12-07 - Fase 0 cerrada

- Pruebas instrumentadas ejecutadas en el S23 Ultra: 7 de 7 superadas (fundido, cortinilla,
  keyframes con base de tiempos, cancelación, duración, códecs y export 4K60 HEVC). Resultados en
  `docs/RESEARCH.md` y `docs/PERFORMANCE.md`.
- Media3 queda confirmado como motor base (ADR-0002): no hace falta el plan B.
- La app se instaló y abrió en el S23; la captura mostró texto ilegible sobre fondo oscuro y se
  corrigió envolviendo la pantalla en un `Surface` del tema.
- PoC 1, 3 y 9 pasan a la Fase 1; PoC 7 y 8 a la Fase 4 (ver `docs/ROADMAP.md`).

Siguiente paso: Fase 1 (importación, reproducción, timeline inicial, edición básica,
persistencia y export desde la app).

## 2026-12-07 - Fase 0 en curso: esqueleto y motor base

Hecho y verificado con `.\gradlew.bat build` (compila, lint sin errores, 26 pruebas unitarias):
- Proyecto Gradle 9.6.0 con AGP 9.5.3, Kotlin integrado, convention plugins en `build-logic/` y
  catálogo `gradle/libs.versions.toml` con versiones resueltas en Maven.
- Módulos `app`, `core:designsystem`, `engine:model`, `engine:rendering`, `engine:timeline`,
  `engine:export`.
- `engine:model`: documento de proyecto versionado, tiempos en microsegundos, mapeo de tiempo de
  proyecto, clip y fuente, keyframes con interpolaciones lineal, hold, Bézier, ease, spring y
  bounce, validación y serialización con control de esquema.
- `engine:timeline`: compilador del documento a `Composition` de Media3. Las transiciones con
  solapamiento real se resuelven repartiendo los clips en dos carriles y variando la opacidad
  del carril superior (fundido) o aplicándole una máscara (cortinilla).
- `engine:rendering`: shaders propios con base común (`TimedShaderProgram`), brillo animable por
  keyframes y máscara de cortinilla.
- `engine:export`: motor de export con progreso y cancelación, y detección de códecs.
- `app`: pantalla de capacidades del dispositivo (códecs, 1080p60, 4K30, 4K60, HDR).
- Verificación de permisos prohibidos en el manifiesto fusionado en cada build; se elimina
  `ACCESS_NETWORK_STATE`, que declaraba media3-common. APK alineado a 16 KB (`zipalign -P 16`).
- Se instaló además la plataforma android-37.1: Compose 1.13.1 exige compilar contra ella.

Pendiente para cerrar la Fase 0:
- Ejecutar las pruebas instrumentadas (`ExportPocTest`: fundido, cortinilla, keyframes con
  base de tiempos, cancelación, códecs). Están escritas y compilan, pero **no se han ejecutado**:
  no hay dispositivo conectado y el emulador no arranca porque la virtualización está
  desactivada en el firmware del PC (`VirtualizationFirmwareEnabled = False`).
- PoC 1, 3, 5, 6 y 9 requieren el dispositivo físico para medir.
- PoC 7 (whisper.cpp) y 8 (segmentación) requieren autorización para agregar modelos de IA.

## 2026-12-07 - Entorno instalado

- Instalados con permiso del autor: plataformas android-36 y android-37.0, build-tools 36.0.0,
  NDK 30.0.16248370, CMake 4.1.2 y Android Studio Rabbit 2 (2026.2.2 Patch 3).
- Integridad verificada: hash del instalador y firmas de Google LLC (ver `docs/RESEARCH.md`).

Siguiente paso: crear el esqueleto Gradle y empezar las PoC 1 a 3.

## 2026-12-07 - Inicio del repositorio

- Plan por fases aprobado (ver `docs/ROADMAP.md`) e investigación inicial en
  `docs/RESEARCH.md`.
- Creados las reglas de trabajo (`AGENTS.md`, `CLAUDE.md`), el flujo del repo
  (`docs/repo-workflow.md`), `.gitattributes`, `.gitignore`, `.editorconfig` y los ADR
  iniciales en `docs/adr/`.
- Sin código todavía. No hay proyecto Gradle.

Siguiente paso: autorizar e instalar plataformas 36 y 37, build-tools 36, NDK r30 y CMake;
crear el esqueleto Gradle y empezar las PoC 1 a 3.

Pendiente de decidir: visibilidad del repositorio en GitHub (público, privado o solo local) y
licencia del proyecto.
