# Matriz de funciones

Estado de cada requisito de la especificación. Una función está **Hecha** solo si sale en el
export y tiene prueba automatizada. Ningún requisito se elimina: lo no viable se marca así con
su experimento.

Estados: Hecha, Parcial (motor sin UI o UI sin todas las opciones), Pendiente, No viable
(con evidencia), Descartada (fuera de alcance por decisión registrada en un ADR).

| Área | Requisito | Estado | Fase | Evidencia o nota |
|---|---|---|---|---|
| Motor | Documento de proyecto versionado con tiempos en µs | Hecha | 0-1 | `engine:model`, comandos de edición y guardado atómico con pruebas JVM |
| Motor | Mismo modelo para preview y export | Hecha | 0-1 | `CompositionCompiler` en ambos; `PreviewCoherenceTest` en S23 |
| Motor | Undo/redo y recuperación | Parcial | 1 | Historial por instantáneas en memoria (ADR-0012); respaldo del guardado |
| Timeline | Timeline táctil propia | Parcial | 1-2 | Pista principal y pistas libres de capas, texto y audio con miniaturas y forma de onda; recorte, mover en el tiempo y entre pistas, ocultar y silenciar; 200 clips medidos (PoC 9) |
| Video | Recortar, dividir, unir | Hecha | 1 | Comandos con pruebas JVM; UI en el editor |
| Video | Velocidad, rampas, congelar, reversa | Hecha | 3 | `SpeedExportTest` (2x, 0,5x con audio, rampa contra el modelo, reversa con proxy y audio invertido) y `SpeedCommandsTest`; panel Velocidad con curva editable y presets, botones Congelar y Reversa (ADR-0015) |
| Video | Rotar, voltear, encuadre, escala, posición, opacidad | Hecha | 2 | `LayerExportTest` (superposición, opacidad, recorte y volteo); panel Transformar y gestos en el visor |
| Video | PiP, pantalla dividida | Hecha | 2 | `LayerExportTest.superposicionReducidaDejaVerLaPrincipal`; pantalla dividida desde Transformar |
| Video | Modos de fusión | Parcial | 3 | Ocho modos además de Normal en imágenes de una pista de capas, dibujadas encima de todas las capas de video (`EffectCatalogExportTest`, ADR-0017); en video no es viable con Media3 1.11.1: el programa del compositor es interno y Transformer no admite otro grafo de video |
| Video | Aspectos 9:16, 16:9, 1:1, 4:5, 3:4, 21:9 y libres | Hecha | 2-5 | Los seis formatos y un tamaño libre de 240 a 4096 px en el panel Lienzo, con fondo de color, degradado o desenfoque (`LayerExportTest`, `CanvasLimitsTest`) |
| Keyframes | Interpolaciones lineal, hold, Bézier, ease, spring, bounce | Hecha | 0-3 | Keyframes de posición, escala, rotación y opacidad con editor de curvas y Bézier propia (ADR-0016); `KeyframeExportTest` (curva, velocidad, división y reversa) y `KeyframeCommandsTest`; parámetros de efectos animables desde el bloque C y volumen del clip desde el bloque D (`MixerExportTest.volumenConKeyframesSigueLaCurva`) |
| Efectos | Shaders propios con parámetros animables | Hecha | 0-3 | Catálogo de 16 efectos de color y estilo con manifiestos y shaders en assets, parámetros con keyframes (ADR-0017); `EffectCatalogExportTest` compara cada efecto con su fórmula y `EffectCatalogTest` |
| Efectos | Filtros de un toque | Hecha | Tras 6 | Diez recetas en cuatro grupos sobre efectos del catálogo, un filtro por clip con intensidad animable, Aplicar a todos, Ajustar y comparar con el original (ADR-0025); miniaturas con `EffectStillRenderer`. `FilterCatalogTest` en JVM, `EffectCatalogExportTest.filtroIgualaASuCadena` (el filtro exportado iguala a su cadena y a su fórmula) y `EffectStillRendererTest` |
| Efectos | LUT .cube | Hecha | 3 | Lector propio de tablas 3D de 2 a 65 puntos, atlas 2D con interpolación trilineal e intensidad animable; `lutCubeSigueLaTabla` con una tabla de gamma de 9 puntos |
| Transiciones | Fundido con solapamiento real | Hecha | 0-1 | `ExportPocTest.crossfadeSaleEnElExport`; botón en el editor |
| Transiciones | Catálogo de 21 tipos en cuatro categorías | Hecha | 2 | `TransitionCatalogExportTest` compara cada tipo con `TransitionMath`; `ExportPocTest.cortinillaSaleEnElExport`; panel con pestañas y vistas previas animadas (ADR-0014) |
| Texto | Texto, estilos, animaciones | Hecha | 2-3 | Texto con fuente, negrita, cursiva, tamaño, alineación, color, contorno, caja y sombra (`LayerExportTest.textoApareceSoloEnSuIntervalo`, `TextFontTest`); nueve animaciones de entrada y salida, tres bucles y seis plantillas de estilo (ADR-0019); `TextAnimationExportTest` mide fundido, deslizamiento, barrido y máquina de escribir en el export y `TextMotionTest` en JVM |
| Subtítulos | Whisper local, SRT y VTT | Hecha | 4 | whisper base q5_1 (o small importado) con Silero VAD; palabras con tiempo, subtítulos de dos líneas en una pista de texto y exportación SubRip y WebVTT (ADR-0022); karaoke por palabra o relleno (`AiExportTest.karaokeResaltaLaPalabraQueSuena`, `WhisperModelTest`, `SubtitlesTest`) |
| IA | Segmentación, caras y reencuadre | Hecha | 4 | Quitar o desenfocar el fondo cuadro a cuadro con selfie_segmenter en LiteRT (`AiExportTest`); reencuadre vertical 9:16 que sigue la cara con BlazeFace y keyframes suavizados (`FaceReframeTest`, `VisionMathTest`); ADR-0022 |
| IA | Silencios y BPM | Descartada | 4 | ADR-0021 |
| IA | Superresolución | Parcial | 4 | Real-ESRGAN x4v3 por teselas en imágenes de hasta 1280 px (`VisionWrappersTest`); en video no se integra por tiempo de proceso (ADR-0022) |
| IA | Interpolación e inpainting | Descartada | 4 | ADR-0021 |
| Máscaras | Geométricas, chroma y luma key | Hecha | 2 | `MatteExportTest` (elipse, rectángulo invertido con lineal, croma, luma); paneles Máscara y Croma; falta cuentagotas y edición con gestos |
| Audio | Multipista con volumen y fundidos | Hecha | 2-3 | `LayerExportTest.pistaDeAudioConVolumenYFundido` (nivel medido en el export); panel Audio del clip con volumen animable |
| Audio | Curva de volumen en la línea de tiempo | Hecha | Tras 6 | ADR-0026: modo Curva con la banda del clip ampliada, puntos que se añaden, arrastran y quitan con el dedo, escala en dB con pegado a 0 dB y asas de fundido; mismo modelo que el panel Volumen. `VolumeCurveTest`, `EditorScreenshotTest.panelCurva` y `MixerExportTest.curvaDeVolumenConFundidos` (nivel medido en el export) |
| Audio | Separar el audio de un video, quitarlo o usar solo el sonido | Hecha | Tras 6 | ADR-0024: "Separar audio" deja el video mudo y crea un clip de audio anclado que sigue a su video en la pista principal; "Quitar audio" y Audio con videos; `AnchorsTest`, `EditorViewModelTest` y `DetachAudioExportTest` (sincronía y nivel medidos en el export) |
| Audio | EQ, compresor, ducking, BPM | Hecha | 3 | Mezclador por pista con ganancia, balance, EQ de tres bandas, compresor y atenuación automática, y maestro con limitador (ADR-0018); `MixerExportTest` mide cada uno en el export y `MixerDspTest` y `AudioMixTest` en JVM; la detección de BPM se descarta (ADR-0021) |
| Plantillas | Plantillas locales | Hecha | 3 | Guardar el proyecto como plantilla (lienzo, fondo, mezcla y textos, sin medios) y crear proyectos desde ella en la pantalla de proyectos (ADR-0019); `TemplateStoreTest`, `ProjectsViewModelTest` y `EditorViewModelTest` |
| Export | H.264 y HEVC por hardware | Hecha | 0-3 | Resoluciones de 720p a 4K según el codificador, calidad Normal o Alta con tasa de bits explícita (ADR-0020); `ExportResolutionTest` exporta 4K HEVC y 720p H.264 y comprueba la composición, `ExportFormatTest` y `ExportPlanningTest` en JVM |
| Export | Progreso y cancelación | Hecha | 0-1 | `ExportPocTest` y flujo en la app con servicio en primer plano |
| Export | HDR, solo audio, presets sociales, segundo plano | Hecha | 1-5 | Segundo plano (servicio `mediaProcessing`); HDR: conservar en HEVC de 10 bits o convertir a SDR, con `HdrPolicy` para los montajes compatibles (`HdrExportTest` con un clip HLG sintético, `HdrPolicyTest`); solo audio en M4A a Música/fotogramia (`AudioOnlyExportTest`) y seis formatos rápidos para publicar que avisan si el lienzo no encaja (`ExportPlanningTest`) |
| Persistencia | Autoguardado atómico, migraciones, relocalización | Hecha | 1-2 | Autoguardado atómico, relocalización y migración del esquema 1 al 2 con pruebas JVM |
| Seguridad | Sin permisos de red | Hecha | 0 | `verify*ManifestPermissions` en cada build |
| Seguridad | Bibliotecas nativas a 16 KB | Hecha | 0-5 | Las ocho bibliotecas del APK de publicación con zip y segmentos LOAD alineados a 16 KB (docs/RELEASE.md); no ejecutado en un dispositivo de páginas de 16 KB |
| Seguridad | Entradas dañadas o manipuladas | Hecha | 5 | Proyectos con límites, id de su carpeta y lista de dañados (`ProjectStoreTest`, `RobustnessTest`); medios vacíos, basura, truncados, enormes u otros orígenes (`MalformedMediaTest`); LUT con dominio vacío o no finitas; export avisa de medios faltantes |
| Rendimiento | Mediciones en dispositivo | Hecha | 0-5 | `docs/PERFORMANCE.md`: Macrobenchmark de arranque con trazas de Perfetto, perfil de referencia en el release, vista previa del recorte de persona a 30 cuadros/s, fotos de 200 MP; falta un dispositivo de gama media (decisión: solo S23) |
| Accesibilidad | Lector de pantalla, áreas táctiles, contraste y letra grande | Hecha | 5 | Chequeos automáticos de accesibilidad (ATF) en proyectos, editor con sus paneles y export (`*AccessibilityTest`); contraste WCAG AA de los colores de texto (`ContrastTest`); letra al doble en proyectos y export; sin elementos tocables sin etiqueta en la app real |
| Regresión visual | Pantallas y export comparados con referencias | Hecha | 5 | 20 capturas de proyectos, editor (con paneles) y export, y 5 cuadros de un export de muestra, comparados en el S23 (`*ScreenshotTest`, `ExportGoldenTest`; ver docs/TESTING.md) |
| Distribución | AAB y firma de publicación | Hecha | 5 | `bundleRelease` y `assembleRelease`; firma por variables de entorno con respaldo de depuración, ambos caminos comprobados (docs/RELEASE.md); sin clave de subida por decisión del 2026-12-11 |
| Distribución | Licencias de terceros | Hecha | 5 | Auditoría de las 149 dependencias y de modelos; avisos MIT, BSD-3 y Apache dentro de la app (Licencias de terceros) y `ThirdPartyNoticesTest` |
