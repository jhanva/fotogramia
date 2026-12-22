# Registro de decisiones de arquitectura

Formato: contexto, decisión y consecuencias. Una decisión se reemplaza con un ADR nuevo que la
sustituya; no se reescribe.

| ADR | Título | Estado |
|---|---|---|
| [0001](0001-modelo-de-proyecto-propio.md) | Modelo de proyecto propio como fuente de verdad | Aceptada |
| [0002](0002-media3-como-motor-base.md) | Media3 Transformer y CompositionPlayer como motor base | Aceptada (PoC 2, 4 y 5 superadas) |
| [0003](0003-comandos-reversibles.md) | Comandos reversibles e historial | Sustituida en parte por 0012 |
| [0004](0004-persistencia.md) | Persistencia en archivos con índice en Room | Aceptada |
| [0005](0005-efectos-glsl-con-manifiesto.md) | Efectos como shaders propios con manifiesto | Aceptada |
| [0006](0006-ui-compose-mvi.md) | UI en Compose con MVI y sistema de diseño propio | Aceptada |
| [0007](0007-niveles-de-api-y-abi.md) | Niveles de API y ABI | Aceptada |
| [0008](0008-sin-red.md) | Sin acceso a red | Aceptada |
| [0009](0009-runtimes-de-ia.md) | Runtimes de IA local | Aceptada, modificada por 0021 |
| [0010](0010-ffmpeg-opcional.md) | FFmpeg solo si una prueba lo justifica | Aceptada, revisable tras la PoC 6 |
| [0011](0011-build-y-dependencias.md) | Build, inyección de dependencias y concurrencia | Aceptada |
| [0012](0012-historial-por-instantaneas.md) | Historial por instantáneas inmutables | Aceptada |
| [0013](0013-composicion-multipista.md) | Composición multipista | Aceptada |
| [0014](0014-transiciones-mascaras-y-claves.md) | Catálogo de transiciones, máscaras y claves de color | Aceptada |
| [0015](0015-velocidad-rampas-congelar-reversa.md) | Velocidad, rampas, congelar y reversa | Aceptada |
| [0016](0016-keyframes-y-editor-de-curvas.md) | Keyframes y editor de curvas | Aceptada |
| [0017](0017-catalogo-de-efectos-lut-y-fusion.md) | Catálogo de efectos, LUT .cube y modos de fusión | Aceptada |
| [0018](0018-mezclador-de-audio.md) | Mezclador de audio | Aceptada |
| [0019](0019-animaciones-de-texto-y-plantillas.md) | Animaciones de texto y plantillas | Aceptada |
| [0020](0020-export-4k-hevc-y-hdr.md) | Export 4K, HEVC y HDR | Aceptada |
| [0021](0021-alcance-de-ia-y-litert-sin-mediapipe.md) | Alcance de la IA local y LiteRT sin MediaPipe Tasks | Aceptada |
| [0022](0022-subtitulos-recorte-reencuadre-y-superresolucion.md) | Subtítulos, recorte de persona, reencuadre y superresolución | Aceptada |
| [0023](0023-rediseno-de-la-experiencia.md) | Rediseño de la experiencia de usuario | Aceptada |
| [0024](0024-separar-audio-y-clips-anclados.md) | Separar el audio de un video y clips anclados | Aceptada |
| [0025](0025-filtros-de-un-toque.md) | Filtros de un toque | Aceptada |
| [0026](0026-curva-de-volumen.md) | Curva de volumen en la línea de tiempo | Aceptada |
| [0027](0027-orden-visual-y-gestion-de-pistas.md) | Orden visual de las capas y gestión manual de pistas | Aceptada |
