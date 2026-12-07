# Matriz de funciones

Estado de cada requisito de la especificación. Una función está **Hecha** solo si sale en el
export y tiene prueba automatizada. Ningún requisito se elimina: lo no viable se marca así con
su experimento.

Estados: Hecha, Parcial (motor sin UI o UI sin todas las opciones), Pendiente, No viable
(con evidencia).

| Área | Requisito | Estado | Fase | Evidencia o nota |
|---|---|---|---|---|
| Motor | Documento de proyecto versionado con tiempos en µs | Parcial | 0-1 | `engine:model`, pruebas JVM; faltan comandos y persistencia |
| Motor | Mismo modelo para preview y export | Parcial | 0-1 | `CompositionCompiler`; preview pendiente |
| Motor | Undo/redo y recuperación | Pendiente | 1 | |
| Timeline | Timeline táctil propia | Pendiente | 1-2 | |
| Video | Recortar, dividir, unir | Pendiente | 1 | El compilador ya acepta recortes de fuente |
| Video | Velocidad, rampas, congelar, reversa | Pendiente | 3 | El compilador rechaza velocidad distinta de 1 |
| Video | Rotar, voltear, encuadre, escala, posición, opacidad | Pendiente | 2 | |
| Video | PiP, pantalla dividida, modos de fusión | Pendiente | 2 | |
| Video | Aspectos 9:16, 16:9, 1:1, 4:5, 3:4, 21:9 y libres | Parcial | 2 | El lienzo admite cualquier tamaño; falta UI |
| Keyframes | Interpolaciones lineal, hold, Bézier, ease, spring, bounce | Parcial | 0-3 | Probadas en JVM; aplicadas al brillo en export (S23) |
| Efectos | Shaders propios con parámetros animables | Parcial | 0-3 | Brillo animable verificado en export; catálogo pendiente |
| Efectos | LUT .cube | Pendiente | 3 | |
| Transiciones | Fundido con solapamiento real | Hecha (motor) | 0 | `ExportPocTest.crossfadeSaleEnElExport`; falta UI |
| Transiciones | Cortinilla | Hecha (motor) | 0 | `ExportPocTest.cortinillaSaleEnElExport`; falta UI |
| Transiciones | Resto del catálogo | Pendiente | 2 | |
| Texto | Texto, estilos, animaciones | Pendiente | 2-3 | |
| Subtítulos | Whisper local, SRT y VTT | Pendiente | 4 | Requiere autorizar modelo |
| IA | Segmentación, caras, reencuadre, silencios, BPM | Pendiente | 4 | |
| IA | Superresolución, interpolación, inpainting | Pendiente | 4 | Solo con benchmark favorable |
| Máscaras | Geométricas, chroma y luma key | Pendiente | 2 | |
| Audio | Multipista, EQ, compresor, ducking, BPM | Pendiente | 2-3 | |
| Plantillas | Plantillas locales | Pendiente | 3 | |
| Export | H.264 y HEVC por hardware | Parcial | 0-1 | Verificado hasta 4K60 HEVC en S23; falta UI y presets |
| Export | Progreso y cancelación | Parcial | 0-1 | `Media3ExportEngine`; cancelación probada |
| Export | HDR, solo audio, presets sociales, segundo plano | Pendiente | 1-3 | Detección de `FEATURE_HdrEditing` hecha |
| Persistencia | Autoguardado atómico, migraciones, relocalización | Pendiente | 1 | Control de versión de esquema hecho |
| Seguridad | Sin permisos de red | Hecha | 0 | `verify*ManifestPermissions` en cada build |
| Seguridad | Bibliotecas nativas a 16 KB | Parcial | 0-5 | APK verificado; auditoría por biblioteca en Fase 5 |
| Rendimiento | Mediciones en dispositivo | Parcial | 0-5 | `docs/PERFORMANCE.md` |
