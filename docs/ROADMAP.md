# Hoja de ruta

Plan aprobado el 2026-12-07. Cada fase termina con: compila, pruebas verdes, APK instalable,
export verificado automáticamente y `docs/PROGRESS.md` actualizado. Ningún requisito se
elimina; lo no viable se documenta con su experimento en `docs/FEATURE_MATRIX.md`.

## Fase 0 - Fundamentos e investigación ejecutable

- Instalar las herramientas aprobadas (plataformas 36 y 37, build-tools 36, NDK r30, CMake).
- Esqueleto Gradle Kotlin DSL con `build-logic/` (convention plugins) y
  `gradle/libs.versions.toml` con versiones resueltas contra Maven.
- Módulos base: `app`, `core/*`, `engine/model`, `engine/playback`, `engine/rendering`,
  `engine/export`.
- Pruebas de concepto, cada una con criterio medible:
  1. **Multipista en preview**: 3 videos 1080p + 1 imagen + texto en `CompositionPlayer` con
     compositor propio. Éxito: 30 fps sostenidos en S23 Ultra (Perfetto) y seek < 150 ms.
  2. **Transición con solapamiento real** (crossfade y wipe por shader) en preview y export,
     validando automáticamente los cuadros exportados.
  3. **Coherencia preview/export**: PSNR mínimo acordado entre cuadros y desfase A/V menor a
     un cuadro.
  4. **Keyframes en un efecto propio** animado por curva Bézier, idéntico en el export.
  5. **Export 4K60 HEVC** y detección de capacidades con `MediaCodecList`; tiempo y
     temperatura.
  6. **Cobertura de formatos de entrada** con MediaCodec (H.264, HEVC, VP9, AV1, AAC, MP3,
     Opus, FLAC, HDR10, HLG). Decide ADR-0010.
  7. **whisper.cpp en arm64**: base y small cuantizados, español e inglés, factor de tiempo
     real, memoria pico, timestamps por palabra, alineación 16 KB.
  8. **Segmentación de personas por cuadro** aplicada como máscara en el export.
  9. **Timeline Compose** con 200 clips a 60 fps en scroll y zoom (Macrobenchmark).
- Puerta de decisión: si fallan las PoC 1 a 3, se activa el plan B de ADR-0002 antes de
  seguir.

## Fase 1 - Editor mínimo real

Incluye las PoC 1, 3 y 9 trasladadas desde la Fase 0 (preview multipista, coherencia
preview/export y timeline con 200 clips), que necesitan el reproductor y la timeline reales.

Photo Picker y SAF; modelo de proyecto y EDL con pruebas; comandos con undo/redo; timeline de
una pista con recortar, dividir, unir, borrar y duplicar; preview y seek; persistencia atómica
y recuperación; export 1080p H.264/AAC con progreso, cancelación, notificación, falta de espacio,
galería y Sharesheet.

## Fase 2 - Multipista y composición

Pistas de video, imagen, texto y audio; capas, PiP y pantalla dividida; transformaciones y
aspectos; fondos sólido, degradado y desenfocado; transiciones con solapamiento; máscaras
geométricas y chroma key; texto con estilos; audio multipista con volumen y fades; miniaturas y
formas de onda.

Se entrega en dos bloques: A (multipista, capas, transformaciones, aspectos, fondos, texto,
audio, miniaturas y formas de onda) y B (máscaras, chroma key, resto del catálogo de
transiciones y sus categorías). Los modos de fusión pasan a la Fase 3 (ADR-0013).

## Fase 3 - Animación y acabado

Keyframes con editor de curvas; catálogo de shaders con manifiestos; LUT .cube; velocidad
variable y rampas; modos de fusión; congelar y reversa; mezclador con EQ, compresor, limitador y ducking;
animaciones de texto; plantillas y guardar como plantilla; export 4K, HEVC y HDR según
capacidades.

Se entrega en bloques: A (velocidad constante, rampas, congelar y reversa), B (keyframes con
editor de curvas), C (catálogo de efectos con manifiestos, LUT .cube y modos de fusión), D
(mezclador de audio con EQ, compresor, limitador y ducking), E (animaciones de texto y
plantillas) y F (export 4K, HEVC y HDR según capacidades).

## Fase 4 - IA local

Incluye las PoC 7 y 8 trasladadas desde la Fase 0 (whisper.cpp y segmentación), que
requieren autorizar los modelos.

Gestor de modelos (tamaño, versión, licencia, SHA-256, memoria, aceleración); subtítulos con
whisper.cpp, SRT/VTT y karaoke; quitar o cambiar el fondo con segmentación; reencuadre por caras;
superresolución x4 solo con medición favorable en el dispositivo. Visión con LiteRT sin
MediaPipe Tasks (ADR-0021); modelos en `docs/AI_MODELS.md`.

Bloques:

| Bloque | Contenido |
|---|---|
| A | Gestor de modelos y runtimes (whisper.cpp, LiteRT) |
| B | Subtítulos automáticos: audio a 16 kHz, whisper con VAD, clips de texto, SRT y VTT |
| C | Subtítulos karaoke: tiempos por palabra y resaltado en vista previa y export |
| D | Quitar o desenfocar el fondo con segmentación de personas cuadro a cuadro |
| E | Reencuadre por caras al pasar a 9:16, con suavizado |
| F | Superresolución x4: medición en el S23 e integración en fotos |

Diseño de los bloques B a F en ADR-0022.

Fuera de alcance por decisión del 2026-12-09: quitar silencios, BPM, escenas, cortes por reglas,
estabilización, interpolación e inpainting.

## Fase 5 - Producción

Rendimiento (Macrobenchmark, Perfetto), seguridad (archivos malformados, zips, URIs),
accesibilidad, compatibilidad, regresión visual, APK y AAB firmados, auditoría de 16 KB y de
licencias, documentación completa y matriz de funciones.

Bloques:

| Bloque | Contenido |
|---|---|
| A | Funciones pendientes: export solo audio, presets para redes y lienzo de tamaño libre |
| B | Robustez y seguridad: archivos malformados, proyectos dañados, URIs revocadas |
| C | Rendimiento: Macrobenchmark, perfil de referencia, Perfetto y recorte de persona más rápido |
| D | Accesibilidad: lector de pantalla, tamaños de letra, contraste y áreas táctiles |
| E | Regresión visual de pantallas y export en el S23 Ultra |
| F | Distribución: AAB, configuración de firma, auditoría de 16 KB y de licencias, documentación |

Decisiones del 2026-12-11: la compatibilidad se verifica solo en el S23 Ultra; la firma con
clave de subida queda para después (se prepara la configuración y se sigue firmando con la de
depuración).

Estado al 2026-12-11: bloques A a F completos (A #19, B #20, C #22, D #23, E #24 y F en su PR).

## Fase 6 - Experiencia de usuario

Rediseño de la interfaz sin funciones nuevas, a partir de un estudio de la experiencia de los
editores móviles actuales (CapCut, Edits, YouTube Create, VN, InShot, KineMaster, PowerDirector,
Premiere móvil, LumaFusion, iMovie y Google Fotos). La disposición vertical (vista previa, línea de
tiempo y barra inferior contextual) ya es la de la categoría y se conserva; lo que cambia es el
acabado: tipografía, uso del color, movimiento, hápticos, precisión táctil y jerarquía. Diseño y
principios en ADR-0023.

Bloques:

| Bloque | Contenido |
|---|---|
| A | Fundamentos del tema: roles de color, Inter con cifras tabulares, formas, movimiento con muelles, mapa háptico y licencias |
| B | Inicio y Ajustes: modelos, dispositivo y licencias pasan a Ajustes; entrada única por formato; tarjetas de recientes; estado vacío |
| C | Export: formatos rápidos primero, ajustes avanzados plegados, progreso ondulado y estados de fin y fallo |
| D | Cromo del editor: barra superior, controles sobre la vista previa, fila de reproducción como panel de lecturas y divisor arrastrable |
| E | Línea de tiempo: áreas táctiles de 48 dp, mover con pulsación larga, encaje con háptica, lectura del recorte y pistas plegadas |
| F | Barras y paneles: orden fijo, etiqueta de lo seleccionado, grupos de botones y deslizadores con restablecer y pasos finos |
| G | Cierre: sugerencia de primer uso, aviso de cambios, accesibilidad, rendimiento del scrubbing y capturas de referencia |

Decisión del 2026-12-12: no se agregan funciones durante esta fase; las de la Fase 6 propuesta
antes (voz, stickers, filtros de un toque, seguimiento) quedan pendientes.

Los filtros de un toque se retoman después de la Fase 6 (ADR-0025, 2026-12-16).

Estado al 2026-12-12: bloques A (#29), B (#30), C (#31), D (#32), E (#33), F (#34) y G (#35) completos. Fase 6 cerrada; publicada como 0.6.0.
