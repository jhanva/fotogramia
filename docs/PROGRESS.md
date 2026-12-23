# Progreso

Registro entre sesiones. La entrada más reciente va arriba.

## 2026-12-22 - Cierre de la rama: referencias visuales y verificación completa

Rama `feature/fluidez-publicidad`, preparada para `develop`. S23 Ultra (SM-S918B, Android 17), JDK 17,
wrapper, `-Pkotlin.incremental=false`, solo APK de prueba de las bibliotecas.

- Los fallos de capturas y accesibilidad de la entrada del prerender eran cambios de UI intencionados:
  perfiles publicitarios en export y "Cuadros por segundo" en Lienzo. Referencias regrabadas y revisadas
  a ojo (`export-opciones`, `export-avanzado`, `export-formato`, `export-ocupado`, `editor-panel-lienzo`);
  las otras cuatro de export no cambiaron. `export-ocupado` ahora baja hasta el final para seguir
  mostrando el aviso y el botón desactivado. La prueba de accesibilidad busca el texto vigente de la nota
  de fluidez.
- `.\gradlew.bat build`: correcto (9 min 36 s). Manifiesto release fusionado sin `INTERNET`. Sin
  dependencias nuevas de producción, modelos ni bibliotecas nativas; `LICENSES.md` sin cambios.
- Instrumentadas tras el último cambio: `engine:playback` 27 de 27 (sin las mediciones
  `FluidezPlaybackTest` y `CadenciaVariantesPlaybackTest`), `feature:editor` 24 de 24, `feature:export`
  17 de 17. Se reutiliza la pasada anterior del mismo día para `core:media` 13, `engine:ai` 11,
  `engine:export` 85, `engine:rendering` 9, `engine:speech` 6 y `feature:projects` 11, sin fallos.

Limitaciones: `:app` y `:benchmark` sin instrumentadas para no tocar la app instalada; un solo
dispositivo; las dos mediciones de fluidez no se repitieron tras la corrección del salto con dos carriles;
`CadenceEffect.reset` no tiene prueba JVM propia (lo cubre `saltoHastaPrimerCuadroDosCarriles`).

## 2026-12-22 - Salto hacia atrás con dos carriles sin imagen

- `PreviewLatencyTest.saltoHastaPrimerCuadroDosCarriles` era una regresión de esta rama (`HEAD` la pasa en
  el mismo S23). `CadenceEffect` conserva la rejilla recorrida dentro de la composición y, con dos carriles,
  cada salto la entrega a un reproductor nuevo que no recibe `flush`: tras saltar hacia atrás se descartaban
  todos los cuadros y no llegaba a READY. El motor reinicia la cadencia antes de reutilizar la composición.
- Verificado solo ese método en el S23 (SM-S918B), dos pasadas correctas y sin reintentos del watchdog;
  p50 440 ms y 272 ms (`HEAD`: 270 ms). Pendiente `.\gradlew.bat build` y el resto de pruebas instrumentadas.

## 2026-12-22 - Prerender unido en un archivo continuo para el preview

Rama `feature/fluidez-publicidad`, árbol de trabajo sin commit. El prerender por segmentos se conserva
y la app une además sus segmentos en un MP4 temporal (video copiado sin recodificar, audio exportado
de una vez). Detalle, respaldo, límites y cifras en [PRERENDER.md](PRERENDER.md). Sin bibliotecas
nuevas y sin cambios en el export.

- Defecto hallado y corregido durante la prueba en el S23: el unidor daba por terminado el audio por
  su marca de tiempo negativa (cebado AAC) y el archivo salía sin sonido. Ahora el fin lo marca
  `sampleTrackIndex` y una unión sin muestras de audio falla.
- Frente al segmentado (3 ciclos): pausas interiores de 100 ms o más 3 a 0 por reproducción; la de
  arranque no cambia. Editar el último rótulo cuesta 2,3 s en lugar de 1,7 s.
- `.\gradlew.bat build` con JDK 17: correcto.
- `connectedDebugAndroidTest` en serie en el S23, solo APK de prueba de las bibliotecas (se excluyeron
  `:app` y `:benchmark` para no tocar la app instalada). Pasan `core:media`, `engine:ai`,
  `engine:export`, `engine:rendering`, `engine:speech` y `feature:projects`. Fallos en partes que este
  cambio no toca, sin diagnosticar: `PreviewLatencyTest.saltoHastaPrimerCuadroDosCarriles` (también
  al repetirlo solo), `EditorScreenshotTest.panelLienzo`, cuatro de `ExportScreenshotTest` y
  `ExportAccessibilityTest.perfilesPublicitariosYFrecuenciaPasanLosChequeos`.

## 2026-12-22 - Lector de tiempos del export (cebado AAC) y fluidez con cadencia en el S23

Rama `feature/fluidez-publicidad`, árbol de trabajo sin commit. S23 Ultra (SM-S918B, Android 17), un solo
transporte ADB, solo APK de prueba de los módulos (sin tocar la app, proyectos ni ajustes). JDK 17,
wrapper, `-Pkotlin.incremental=false`, tareas en serie.

- Defecto confirmado (producción, `feature/export`): `ExportTimingReader` cortaba con `if (time < 0) break`.
  El AAC exportado empieza en -36 281 us (`encoder-delay` = 1600 muestras a 44,1 kHz, 175 cuadros), así que
  leía 0 muestras de audio y el export informaba "falta la pista de audio". Reproducido antes de corregir:
  `ExportCadenceSyncTest` 0 de 4 ("Falta la pista de audio en el archivo").
- Corrección: el fin de pista lo marca el cursor (`sampleTrackIndex` y `advance`), no el signo del
  tiempo; la lectura falla con `IOException` si no llegó al final o si el conteo no coincide con
  `frame-count` del formato. El validador usa tiempos efectivos: el audio con tiempo negativo hasta el
  retardo declarado es cebado (inicio efectivo 0); un adelanto mayor, un cebado no declarado o un inicio
  tardío se siguen informando; el final resta el relleno declarado y admite una cola de más de hasta la
  tolerancia más el retardo declarado (el codificador vacía su retardo: en el S23 el audio dura 27,2 ms
  más que el video porque el codificador emite un cuadro de relleno sin declararlo); un audio más corto
  no tiene holgura. Los cuadros de video con tiempo negativo no se presentan y no cuentan.
- Pruebas JVM `:feature:export:testDebugUnitTest`: 90 de 90 (nuevas: `ExportTimingReaderTest` 11, y 9
  casos positivos y negativos en `ExportValidatorTest`). `:feature:export:build` (incluye lint) correcto.
- En el S23: `CadenceStreamEndPlaybackTest` 3 de 3 (la prueba tenía un error de montaje: llamaba
  `runOnMainSync` dentro de `onActivity`; corregido en la prueba, sin tocar producción), `CadenceExportTest`
  5 de 5, `ExportCadenceSyncTest` 5 de 5 (24, 25, 30, 60 fps y la lectura completa de cada pista).
- El preview con la cadencia ya no se congela: `FluidezPlaybackTest` completa las 4 variantes (original y
  proxy, con y sin texto) con 3 ciclos y 2 pasadas medidas cada uno. La tercera pasada (solo S1) se
  registra como NO DISPONIBLE: en Android 17 `--latency` no da señal para la capa BLAST, no se reproduce
  ni se inventa una cifra; la cadencia sale de PixelCopy (S2) y se etiqueta así, con las mismas
  exigencias (contenido visto en los 7 cortes, mínimo de cuadros).
- Resultados con cadencia, promedio de 3 ciclos, pasada en frío / en caliente, fps / peor intervalo /
  pausas de al menos 100 ms (en cortes): original sin texto 28,8 / 372 ms / 8,0 (6,0) y 28,4 / 351 ms / 9,0;
  original con texto 28,8 / 368 ms / 8,7 y 28,3 / 359 ms / 10,7; proxy sin texto 29,1 / 189 ms / 8,0 (6,0) y
  29,0 / 181 ms / 7,3 (5,0); proxy con texto 29,0 / 181 ms / 7,7 y 29,1 / 178 ms / 7,7. Preparación:
  original unos 310 a 360 ms, proxy unos 135 a 160 ms. Arranque (play a primer cambio de contenido, S2): en
  frío 158 a 187 ms en todas las variantes. El preview ya no pasa de unos 29 cuadros por segundo con el
  lienzo a 30 (antes, sin tope, unos 95).
- Conclusión sobre proxies: reduce la preparación (a menos de la mitad) y el peor intervalo (unos 360 a
  185 ms), pero no las pausas de al menos 100 ms en los límites de corte (5 a 6 por pasada con proxy, 6 a 7
  sin él: diferencia de a lo sumo una pausa, dentro de la variación entre ciclos); queda como mejora de arranque y de peor caso, no como solución de las pausas.

Limitaciones: un solo dispositivo y Android, sin gama media; la cadencia del preview viene de PixelCopy a
unos 115 Hz de muestreo (resolución de unos 9 a 11 ms) y no de SurfaceFlinger; en la pasada en caliente la
etiqueta `arranque[S1=...]` muestra la primera lectura de PixelCopy y no un arranque real; el efecto del
observador no se pudo medir; el audio exportado termina 27 ms después del video y eso se admite solo por el
retardo declarado del codificador; sin `connectedDebugAndroidTest` de los demás módulos.

## 2026-12-22 - Medición de fluidez (fases 2 y 3) en el S23: el preview se congela con la cadencia

Versión medida: `0.8.1` (código 9), rama `feature/fluidez-publicidad` sobre `36dc010`, árbol de trabajo con
los cambios de cadencia sin commit (`CadenceEffect` en `CompositionCompiler`, `TextLayerOverlay` con
repintado parcial, `TextRepaintPlanner`). Dispositivo: S23 Ultra (SM-S918B, Android 17), un solo
transporte ADB, solo APK de prueba de `engine:playback` y `engine:rendering`; no se abrió ni se tocó la
app ni sus proyectos. Gradle con JDK 17 y `-Pkotlin.incremental=false`.

- Rendering, correcto: `TextLayerOverlayParityTest` 9 de 9 (paridad píxel a píxel con la referencia,
  alfa sin premultiplicar, cuadro sin cambios devuelve el mismo bitmap, región mínima, reconfiguración).
  Costes en serie (ref contra opt, 8 escenarios): subidas a GPU 131 a 3, 103 a 70, 99 a 67, 99 a 93,
  81 a 8, 84 a 63, 139 a 70, 69 a 2; tiempo del escenario del titulo fijo 927 a 12 ms y el de capas
  solapadas 2119 a 1055 ms.
- Playback, bloqueado: `FluidezPlaybackTest` (hevc 4K60, 7 cortes, 2,5x, lienzo 1080p30, 1 ciclo)
  no termina en ninguna de las cuatro variantes (original y proxy, con y sin texto): el motor informa
  `play=true, listo=true` pero la posición queda fija en 4335 ms, el límite entre el corte 2 y el 3,
  hasta agotar el tiempo. Aislamiento: HEAD `36dc010` (sin cadencia) completa; una copia del árbol
  actual con solo `CadenceEffect` desactivado en `compositionEffects` completa. El defecto está en
  `CadenceEffect`/`CadenceShaderProgram` en la ruta del preview en tiempo real. Sin corregir (fuera de
  alcance de la medición); sin cifras de fps con cadencia.
- Correcciones de las pruebas nuevas: la sonda S1 tomaba el nombre de capa equivocado en Android 17
  (`RequestedLayerState{nombre#id parentId=...}`); ahora lo extrae bien. Con la capa correcta,
  `dumpsys SurfaceFlinger --latency` devuelve solo el periodo de refresco para el SurfaceView BLAST:
  S1 no existe en este Android y las cifras salen de PixelCopy (S2). La tercera pasada (solo S1) no
  puede medir y falla su verificación por diseño; no se rebajó. La prueba registra ahora la traza de
  posición del motor cuando una reproducción no termina y la respuesta cruda de `--latency`.
- Referencia sin cadencia (copia del árbol con `CadenceEffect` desactivado, 1 ciclo, S2, en frío):
  original sin texto prepara 472 ms, intervalo máximo 309 ms, 4 pausas de al menos 100 ms; original con
  texto 319 ms, 314 ms, 7; proxy sin texto 127 ms, 149 ms, 7; proxy con texto 126 ms, 147 ms, 8. El
  preview sin tope presenta a unos 95 cuadros por segundo con el lienzo a 30, que es lo que la
  cadencia debía corregir.
- Decisión sobre proxies: no concluyente, no adoptar todavía. El proxy baja la preparación (unos 470
  a 125 ms) y el peor intervalo (unos 310 a 150 ms), pero no reduce las pausas de al menos 100 ms en
  los límites de corte, y todo se midió sin cadencia y con un ciclo. Repetir con la cadencia corregida
  y al menos tres ciclos antes de decidir.

Limitaciones: un ciclo por variante, un solo dispositivo y Android, sin medición en gama media; sin
`connectedDebugAndroidTest` de los demás módulos en esta pasada.

## 2026-12-21 - Integración de indicador, fin de reproducción, pistas y karaoke

Integración en el checkout de los cuatro bloques que estaban sin integrar (sin commit ni push):

- A, indicador tras borrar: `deleteSelected` deja el cabezal en la unión (`EditorViewModelDeleteTest`).
- B, fin y reinicio: la reproducción se detiene en la duración del proyecto (`PlaybackBounds`) y deja
  el cabezal en el último cuadro; Play desde ahí empieza de cero.
- C, pistas (ADR-0027): orden visual de capas, crear, renombrar, bloquear, subir, bajar y eliminar
  pistas vacías; esquema 5 (`Track.name`, `Track.manual`).
- D, karaoke y estilos de subtítulos (ADR-0022): `SubtitleStyle`, siete plantillas verticales,
  restilizar y reagrupar sin retranscribir, caja y tamaño de la palabra activa.

Fallos de integración encontrados y corregidos:

- Reinicio al final forzado: el motor salta al último cuadro (`duración - cuadro`) en milisegundos
  enteros y el reproductor publica `ms * 1000`; con microsegundos sueltos esa posición quedaba por
  debajo del umbral de `isAtEnd` y Play reanudaba en el último cuadro en vez de empezar de cero.
  Ahora `lastFrameUs` es de milisegundos enteros y el motor marca `parkedAtEnd` (se limpia en
  cualquier salto o recarga) para no depender de la precisión de la posición publicada. Regresión
  en JVM (`PlaybackBoundsTest`, barrido de duraciones y cuadros) y en el S23
  (`PlaybackEndTest`: duración no entera en ms, salto al final y dos carriles).
- Pistas mixtas: `RestyleSubtitles` y `RegroupSubtitles` trataban toda la pista como subtítulos y
  pisaban los títulos del usuario (aspecto y posición) o podían solaparlos al reagrupar. Ahora solo se
  reagrupan los clips transcritos, por tramos contiguos (`SubtitleBuilder.regrouped`), sin pasar del
  inicio del clip siguiente; los títulos conservan contenido, aspecto y tiempo; un texto editado a mano
  con el aspecto de los subtítulos sigue el estilo nuevo en su sitio. `SubtitleTracks.find` reconoce
  una pista con algún clip transcrito (antes exigía todos).
- Bloqueo de pista: restilizar y reagrupar rechazan una pista bloqueada sin cambiar nada y el editor
  avisa "La pista está bloqueada" (`AiCommandsTest`, `EditorViewModelSubtitlesTest`).
- Esquema 4 a 5: prueba con un documento v4 escrito a mano sin `name` ni `manual`
  (`ProjectTest`); `ProjectSanity` rechaza nombres de pista de más de 256 caracteres.
- `PlaybackEndTest` tenía el identificador de pista `audio` igual al del medio (`DuplicateId`): dos
  pruebas no podían cargar el proyecto. Renombrada la pista.
- Referencias de capturas del editor (`feature/editor/src/androidTest/assets/golden`): once
  regrabadas y revisadas a ojo porque la línea de tiempo cambió a propósito (textos arriba, video,
  audio abajo; regla fija) y `editor-pistas-ampliado` regrabada con ellas.

Prueba nueva: `LayerOrderExportTest` (`engine:export`), orden de capas en el archivo exportado: la
superposición de arriba en la línea de tiempo se ve encima y subirla con `MoveTrack` cambia el color
exportado, el texto va sobre todo el video aunque su pista esté antes en el documento, los textos se
superponen en el orden visual, y crear pistas vacías, bloquear y renombrar no cambian el export.

Verificación (JDK 17, wrapper del repo): `gradlew build` correcto. `connectedDebugAndroidTest` en el
S23 Ultra (SM-S918B, Android 17, ADB inalámbrico): `core:media` 9, `engine:playback` 18,
`engine:export` 75 (incluye 4 de `LayerOrderExportTest`), `engine:ai` 11, `engine:speech` 6,
`feature:editor` 19, `feature:export` 11 y `feature:projects` 11, todas correctas tras las
correcciones. Sin resultados en esta ejecución: `core:designsystem`, `core:testing`,
`engine:timeline`, `engine:rendering` y `app` (sin pruebas instrumentadas o sin fuentes). La primera
pasada con módulos en paralelo sobre un solo dispositivo falló por instalaciones simultáneas; se
repitió en serie.

Limitaciones:

- No hay medición de rendimiento nueva ni se probó en gama media.
- La prueba `playAlFinalReiniciaDesdeCeroConDosCarriles` depende de que el reproductor nuevo del modo
  de dos carriles llegue a reproducir; pasó en el S23, sin repetirse en otros dispositivos.
- Un texto editado a mano con un aspecto distinto al de los subtítulos se considera título: no sigue
  los cambios de estilo de subtítulos, solo los de su propio panel.
- Los archivos guardados con el esquema 5 no se abren en versiones anteriores.

## 2026-12-16 - Versión 0.8.1

- Versión 0.8.1 (código 9) con el rendimiento integral (#47): CHANGELOG y estado del README.
- Publicación en el repositorio (etiqueta `v0.8.1`) y APK de release instalado sobre la app del
  S23 con `adb install -r` y el mismo certificado; sin desinstalar ni borrar datos. No se generó
  AAB ni se firmó para una tienda. La clave de subida sigue pendiente.
- Verificación: `gradlew build` y `assembleRelease` correctos; manifiesto de release sin
  `INTERNET`.

## 2026-12-16 - Rendimiento integral

- Pruebas de medición nuevas, solo registran (etiqueta `PERF`) y usan medios sintéticos en los
  paquetes de prueba de cada módulo: `PreviewLatencyTest` (salto y edición hasta el primer cuadro
  correcto con uno y dos carriles, detectado con PixelCopy; memoria PSS, Java, nativa y gráficos;
  proyecto idéntico sin recarga) y `ThumbnailPerfTest` (miniaturas de video en frío y en caché,
  imagen de 4000x3000 con ocho peticiones simultáneas y bytes por miniatura).
- Segmentación: `PersonSegmenter` convierte la entrada en bloque con una tabla de 256 niveles en
  lugar de leer y escribir valor a valor en búferes directos; `PersonMatteEffect` escribe la
  máscara en bloque. Resultado idéntico (prueba JVM `SegmenterInputTest`). Sin cambios de modelo,
  hilos ni acelerador.
- Miniaturas: las peticiones simultáneas del mismo cuadro comparten una decodificación
  (`SingleFlight`: registro de claves en una sección sincronizada corta que no suspende; la clave
  se retira antes de notificar el fallo o la cancelación, se revalida la caché al tomar la
  propiedad y, si se cancela quien decodifica, otra petición toma el relevo; prueba JVM
  `SingleFlightTest` con cancelación, fallo y reintento concurrentes) y las
  imágenes se guardan a la altura pedida (antes hasta el doble por `inSampleSize`, cuatro veces los
  bytes), escaladas con filtrado junto con la rotación EXIF.
- Vista previa: publicar de nuevo un proyecto idéntico (comando sin efecto, soltar la comparación
  sin filtro) ya no recompila ni recarga el reproductor. Segunda ronda: la comparación usa
  `PreviewKey` (`engine/timeline`), la parte del documento que lee el compilador; renombrar,
  bloquear una pista o importar un medio sin usarlo tampoco recargan (prueba JVM
  `PreviewKeyTest`: lo que se ve o se oye sí cambia la clave; prueba instrumentada
  `bloquearYRenombrarNoRecarga`, que además comprueba que el visor sigue en el cuadro correcto).
- Segunda ronda, descartado: la caché de maquetación de texto de 64 entradas en la línea de tiempo
  no mostró mejora medible en el arrastre y se retiró. Experimentos medidos y descartados (detalle en
  `docs/PERFORMANCE.md`): reutilizar el reproductor con dos carriles (el visor no redibuja tras salto
  ni edición en Media3 1.11.1, sigue PoC 1), modo de arrastre en saltos de un carril y búfer inicial
  de 100 ms (ambos dentro del ruido). Nueva medición `PreviewLatencyTest.saltoArrastreUnCarril`.
- Medición antes y después en el S23 Ultra (tabla en `docs/PERFORMANCE.md`): segmentación
  256x256 de 105-121 ms a 17 ms de mediana; ocho miniaturas simultáneas de 634-1164 ms y ocho
  decodificaciones a 302-305 ms y una, con 108 KB en lugar de 182 KB; salto, edición, video en
  frío, arrastre y memoria sin diferencia fuera del ruido (la caché de texto no muestra mejora
  medible); proyecto idéntico sin recarga (0,1 ms).
- `PreviewLatencyTest.mismoProyectoNoRecarga` espera a que el reproductor esté listo antes de
  comprobar que no se recarga: el cuadro rojo puede verse antes de STATE_READY y la prueba fallaba
  de forma intermitente.
- Verificación: `gradlew build` correcto (incluye `SingleFlightTest` y `SegmenterInputTest`) y
  `connectedDebugAndroidTest` en el S23 Ultra (Android 17) de `core:media` (9), `engine:playback`
  (8), `engine:ai` (11) y `feature:editor` (19), todas correctas; `engine:rendering` no tiene
  pruebas instrumentadas (`PersonMatteEffect` lo recorre `PersonPreviewFpsTest` de
  `engine:playback`). Solo se instalaron paquetes de prueba de módulos; la app no se tocó.
- Limitaciones: mediciones en debug, un solo dispositivo de gama alta en uso, ADB inalámbrico y
  estado térmico 2; sin medición en gama media, energía ni release.
- Segunda ronda, verificación: `gradlew build` correcto (incluye `PreviewKeyTest`) y en el S23 Ultra
  (Android 17, ADB inalámbrico, estado térmico 0) `:engine:playback:connectedDebugAndroidTest`
  (10 pruebas: latencia 7, coherencia con el export 2, recorte de persona 1) y `ScrubbingFrameTest`
  de `feature:editor`, todas correctas. `bloquearYRenombrarNoRecarga`: 0,1 ms sin recarga y con el
  cuadro correcto. Solo se instalaron paquetes de prueba de módulos.
- Verificación previa al PR: `gradlew build` correcto con JDK 17; `SingleFlightTest` (5),
  `SegmenterInputTest` (1) y `PreviewKeyTest` (2) reejecutadas; en el S23 Ultra (Android 17, ADB
  inalámbrico, estado térmico 0), cada módulo por separado: `core:media` (9), `engine:ai` (11) y
  `engine:playback` (10), todas correctas (`engine:timeline` y `engine:rendering` no tienen
  pruebas instrumentadas). Manifiesto fusionado de release y APK sin `INTERNET`; el APK de
  release local y la app instalada tienen el mismo certificado. La app instalada no se tocó.

## 2026-12-16 - Versión 0.8.0

- Versión 0.8.0 (código 8) con los filtros de un toque (#42), la curva de volumen (#43) y la
  limpieza de código muerto (#44): CHANGELOG y estado del README.
- Publicación solo en el repositorio (etiqueta `v0.8.0`); no se generó AAB ni se firmó para una
  tienda. La clave de subida sigue pendiente.
- Verificación: la de #42, #43 y #44 en el S23 (export 69 de 69, editor 19 de 19, pantalla de
  export 11 de 11) y `gradlew build`.

## 2026-12-16 - Limpieza de código muerto tras los filtros y la curva

- Revisión con un conteo de referencias en todo el repo, Lint (sin recursos sin usar) y las
  advertencias del compilador tras una recompilación completa.
- Borrado lo que nada usaba: icono `FotogramiaIcons.Add` y `ExportJobState.Succeeded.encoderName`
  (se llenaba en cada export y ninguna pantalla lo leía; se conserva
  `ExportOutcome.videoEncoderName`, que registran las pruebas de rendimiento).
- Borrado lo que solo usaban las pruebas: `FilterCatalog.allowedEffects`; `FilterCatalogTest`
  comprueba lo mismo con `FilterCatalog.neutral`.
- Quitada la llamada vacía a `super.onCleared()` en `EditorViewModel` (Lint), la rama `Unit` sin
  efecto del modo Curva en `Timeline.kt` y el `runCatching` descartado al cerrar
  `EffectStillRenderer` (advertencias del compilador).
- Se conservan a propósito: `ModelManifest.url` (origen de cada modelo), `ModelIds.ALL`,
  `MatteMath.keyAlpha` y `spillAmount`, y `Biquad.magnitudeDb`. Quedan advertencias de APIs
  obsoletas de Hilt y Compose y de `runCatching` en pruebas, que no son código muerto.
- Verificación: `gradlew build` correcto; en el S23, export 69 de 69, editor 19 de 19 y pantalla
  de export 11 de 11 (dos pruebas fallaron una vez porque la actividad de prueba se destruyó; al
  repetir pasaron).

## 2026-12-16 - Curva de volumen

- Botón Curva en los clips con sonido (ADR-0026): abre el panel Curva de volumen y la línea de
  tiempo dibuja sobre el clip una banda ampliada con su onda, la línea de volumen en dB (de -40 a
  +6 dB, guía en 0 dB), los puntos y las asas de fundido. Lo demás se atenúa.
- Gestos: toque en la línea añade un punto sin cambiar el sonido, arrastrar mueve volumen y tiempo
  sin pasar a los vecinos (se pega a 0 dB y al cabezal con vibración), doble toque lo quita y las
  asas cambian los fundidos. Cada arrastre es un paso de deshacer. Fuera de la banda solo se
  desplaza el tiempo o se hace zoom; el clip no se mueve ni se recorta.
- Sin cambios de modelo: los puntos son los keyframes de `Clip.volume` y se guardan con
  `SetClipAudio`. La lógica está en `VolumeCurve` (sin Compose). El panel trae la barra de
  keyframes del cabezal, la lectura en dB y porcentaje, y Restablecer.
- La banda usa el alto visible de la zona de la línea de tiempo y esta se desplaza arriba al
  entrar, para que la regla y el cabezal sigan a la vista con el panel abierto.
- Pruebas: `VolumeCurveTest` (8) en JVM; `MixerExportTest.curvaDeVolumenConFundidos` (bajada a
  -12 dB y fundidos medidos en el export) y `EditorScreenshotTest.panelCurva`; nueva referencia
  `editor-clip.png` por el botón Curva.
- Verificación: `gradlew build` correcto; en el S23, editor 19 de 19 y `MixerExportTest` 7 de 7.

## 2026-12-16 - Filtros de un toque

- Pestaña Filtros en el panel Efectos (ADR-0025): diez recetas (Natural, Vivo, Cálido, Frío,
  Atardecer, Vintage, Desvaído, Película, Noir y Plata) hechas con efectos del catálogo, sin LUT de
  terceros. Un filtro por clip, primero en la lista, con intensidad de 0 a 100 % animable.
- El filtro se guarda como `EffectInstance("filter")` con el id de la receta; `Clip.renderEffects`
  lo expande y el compilador solo ve efectos del catálogo. Validador, `ProjectSanity` (el recurso
  del filtro no es una URI) y el comando `ApplyFilterToAll` (un solo paso de deshacer).
- Miniaturas con `EffectStillRenderer` (`engine:rendering`): contexto EGL propio con los mismos
  shaders y uniforms que el export (`CatalogEffect.setUniforms`).
- Acciones: Mantener para ver el original (solo la vista previa), Aplicar a todos, Ajustar (pasa a
  efectos sueltos) y Quitar filtro.
- Pruebas: `FilterCatalogTest` (8) en JVM; `EffectCatalogExportTest.filtroIgualaASuCadena` y
  `EffectStillRendererTest` (4: copia, cadena, orientación y receta desde otro hilo) en dispositivo.
  Nueva referencia `editor-panel-efectos.png`: el panel abre en la pestaña Filtros.
- Verificación: `gradlew build` correcto. En el S23 por depuración inalámbrica: export 68 de 68,
  editor 18 de 18, playback 3, voz 6, IA 11, medios 7, export (pantalla) 11 y proyectos 11, sin
  fallos. No se corrieron las pruebas de `:app`: la app de depuración del teléfono está firmada con
  la clave anterior y reinstalarla borraría sus proyectos.
- Entorno: el SDK de Android se reinstaló (cmdline-tools 24.0, plataforma 37.1, build-tools 37.0.0,
  NDK 30.0.16248370 y CMake 4.1.2) tras borrarse con Android Studio; la clave de depuración es nueva.

## 2026-12-14 - Limpieza de código muerto

- Revisión de declaraciones sin uso con un conteo de referencias en todo el repo (sin detekt ni
  ktlint en el proyecto), Lint (sin recursos sin usar) y advertencias del compilador.
- Borrado lo que nada usaba: icono `Eye`, `LiteRtModel.inputCount`, `TrackMixer.isNeutral`,
  `SpeedMap.isConstant` y `EqualizerDsp.isBypassed`, y en cascada `Equalizer.isFlat`.
- Borrado lo que solo usaban las pruebas: el comando `SetLayerDuration` (ninguna pantalla lo usaba),
  `GainEnvelope.isUnity` (y en cascada `AnimatedValue.isOne`), `SpeedMap.clipDurationOf`,
  `DeviceCodecs.canDecode` y los alias `CompositionCompiler.EFFECT_BRIGHTNESS` y `PARAM_AMOUNT`
  (`ExportPocTest` usa `EffectCatalog`). Se quitaron sus aserciones en las pruebas.
- Se conservan a propósito, aunque solo los usan las pruebas: `MatteMath.keyAlpha` y `spillAmount`
  (referencia del shader), `Biquad.magnitudeDb` y `ModelIds.ALL`.
- Quitada una condición siempre verdadera en `Timeline.kt` (advertencia del compilador).
- Verificación: `gradlew build` correcto; en el S23, export 63 de 63 y editor 18 de 18.

## 2026-12-14 - Versión 0.7.0

- Versión 0.7.0 (código 7) con la separación de audio (#38): CHANGELOG y estado del README.
- Publicación solo en el repositorio (etiqueta `v0.7.0`); no se generó AAB ni se firmó para una
  tienda. La clave de subida sigue pendiente.
- Verificación: la del PR #38 en el S23 (export 63 de 63, editor 18 de 18) y `gradlew build`.

## 2026-12-14 - Separar el audio de un video

- "Separar audio" en los clips de video con sonido: el video queda mudo y su sonido pasa a un clip
  de audio en el mismo instante, con el mismo tramo, velocidad, reversa, volumen y fundidos. Los dos
  se editan, mueven y borran por separado (ADR-0024).
- El audio separado queda anclado a su video (`Clip.anchor`, esquema 4): lo acompaña cuando la
  pista principal se reacomoda (borrar, insertar, reordenar, recortar, transiciones). Si choca con
  otro clip pasa a otra pista de audio; moverlo a mano guarda el desfase y "Resincronizar" lo quita.
  La línea de tiempo marca el ancla con dos eslabones y el desfase.
- "Quitar audio" silencia el clip con un toque ("Sin audio" lo devuelve) y el botón Audio acepta
  videos para usar solo su sonido. Las herramientas nuevas van al final del grupo de edición.
- Pruebas: `AnchorsTest` (14) y `LayerCommandsTest` (20) en JVM, `EditorViewModelTest` (16) y
  `gradlew build` correcto.
- En el S23 por depuración inalámbrica: export 63 de 63, con `DetachAudioExportTest` 3 de 3 (el
  sonido separado suena una vez y en su sitio, también tras borrar el clip anterior; borrado, el
  video queda mudo); editor 18 de 18, capturas sin diferencias.
- Sin automatizar: la marca del ancla en la línea de tiempo no tiene captura de referencia.

## 2026-12-13 - Versión 0.6.0

- Cierra la Fase 6: versión 0.6.0 (código 6), CHANGELOG, estado del README y del ROADMAP.
- Publicación solo en el repositorio (etiqueta `v0.6.0`); no se generó AAB ni se firmó para una
  tienda. La clave de subida sigue pendiente.
- Verificación: la de cada bloque de la Fase 6 en el S23 y `gradlew build`. La suite instrumentada
  completa no se repitió en esta publicación: el teléfono no estaba conectado.

## 2026-12-12 - Fase 6, bloque G: cierre

- Pista de primer uso en el editor ("Toca un clip para editarlo. Mantenlo pulsado para moverlo."):
  sobre la barra cuando hay clips y nada elegido; desaparece para siempre al elegir un clip o al
  cerrarla.
- Hoja "Qué cambió" en Inicio, una vez y solo tras actualizar la app (en una instalación nueva no
  aparece), con cinco novedades del rediseño.
- `UxMemory` (`core/designsystem`): guarda en `SharedPreferences` qué pistas se vieron y la última
  versión de "Qué cambió". No guarda nada de los proyectos. Lógica probada en JVM (`UxMemoryTest`).
- Accesibilidad: chequeos ATF nuevos para la pista y la hoja; capturas `editor-pista-inicial` e
  `inicio-que-cambio`.
- Medición del arrastre de la línea de tiempo (`ScrubbingFrameTest`): eventos táctiles reales sobre
  una actividad normal, `FrameMetrics` por cuadro, comparada con el código previo a la Fase 6
  (`eee5357`): p50 de unos 14,5 ms en ambos y entre 10 y 16 % de cuadros sobre 16,7 ms, sin
  diferencia fuera del ruido. Es una build debug: sirve para comparar, no como cifra absoluta.
- Pruebas en el S23: editor 18 de 18 y proyectos 11 de 11, capturas sin diferencias.
- Sin automatizar: Ajustes no tiene chequeos ATF; la app no tiene pruebas instrumentadas y
  agregarlas reinstalaría la app del teléfono. Accessibility Scanner no se instaló.

Siguiente paso: fin de la Fase 6. Pendiente por decisión del usuario: la clave de subida.

## 2026-12-12 - Fase 6, bloque F: barras y paneles

- Barra general en orden fijo por frecuencia (Añadir, Texto, Audio, Dividir, Capa primero) con
  desvanecido en el borde derecho mientras queda contenido.
- Barra del clip: etiqueta del tipo seleccionado con X en lugar del chevrón, herramientas de
  edición con la más usada primero y un divisor antes de las de gestión. El orden queda en
  ADR-0023.
- Categorías de Efectos, Mezclador y Velocidad como `ToggleButton` unidos (Material3 1.5, API
  estable), distintos de los chips de opciones.
- `ValueSlider` con el contrato de `SliderContract`: arrastre relativo, paso fino al tocar a un lado
  del pulgar, doble toque y acción de TalkBack para restablecer, lectura ámbar al arrastrar. La
  duración de la transición usa el mismo componente.
- "Aplicar a todos" de Transición pasa a la cabecera junto al check.
- Con un panel abierto la línea de tiempo se reduce a la pista principal y se desplaza hasta el
  carril del clip elegido; con el Mezclador la vista previa pasa de unos 180 a unos 360 px en el S23.
- Pruebas: `SliderContractTest`, caso nuevo en `EditorLayoutTest` y `ValueSliderTest` instrumentada
  (toque, doble toque, arrastre y TalkBack); capturas del editor regrabadas y comparadas.
- Corrección de registro: en los bloques D y E se contaron mal las pruebas del editor en el S23.
  Fueron 10 y 11, no 20 y 22: se sumó el total del archivo a las suites.
- Pendiente conocido: un doble toque deja dos pasos de deshacer (el paso fino y el restablecer).

Siguiente paso: bloque G (cierre).

## 2026-12-12 - Fase 6, bloque E: línea de tiempo

- Asas de recorte con área táctil de 48 dp (24 dp hacia fuera y hasta 24 dp hacia dentro, sin pasar
  de un tercio del clip); se siguen viendo finas.
- Encaje magnético (`TimelineSnap`): al recortar o mover un clip libre, el borde se pega al cabezal,
  al inicio o al borde de otro clip si queda a menos de 10 dp, solo con puntos visibles, y emite un
  háptico de encaje.
- Lectura flotante en la regla durante el recorte con la duración del clip, sobre el borde que se
  arrastra.
- Pulsación larga para mover: háptico de "levantar", y el clip se ve un 3 % más grande y con sombra
  en vez de atenuarse.
- Regla con una marca por cuadro cuando el zoom las separa al menos 6 dp.
- Cabeceras de pista con el color de su tipo y botones de 40 dp con área táctil de 48 dp.
- Pruebas: `TimelineSnapTest`; captura nueva `editor-recorte` (recorte a medio arrastre) y capturas
  del editor regrabadas y comparadas en el S23.
- No incluido: plegar pistas sin selección (lo cubre el divisor del bloque D) y la franja de aviso
  sobre el clip con medio faltante (el clip ya se tiñe y dice "Falta el medio").

Siguiente paso: bloque F (barras y paneles).

## 2026-12-12 - Fase 6, bloque D: cromo del editor

- Barra superior: nombre con elipsis, una sola lectura del lienzo ("1080p30", con descripción
  completa para lectores de pantalla) y "Exportar" compacto, único elemento ámbar relleno.
- Botones del visor (silencio, pantalla completa) translúcidos con borde fino y área táctil de 48 dp.
- Fila de reproducción como panel de lecturas: tiempo actual grande y total tenue a la izquierda,
  reproducir centrado con forma que cambia al reproducir, deshacer y rehacer agrupados.
- Divisor arrastrable entre vista previa y línea de tiempo (`EditorLayout`, `TimelineSize`): en
  compacto se ven la pista principal y dos carriles y el resto se desplaza; ampliado muestra todos
  sin bajar la vista previa del 40 %. Encaja al soltar, un toque alterna y solo aparece si hay más
  de dos pistas libres. La línea de tiempo deja los arrastres verticales al contenedor.
- Pruebas: `EditorLayoutTest`; capturas del editor regrabadas y nuevas `editor-pistas-compacto` y
  `editor-pistas-ampliado`, comparadas en el S23.
- No incluido: renombrar el proyecto desde la barra (sería una función nueva).

Siguiente paso: bloque E (línea de tiempo).

## 2026-12-12 - Fase 6, bloque C: Export

- Formatos rápidos como tarjetas con su proporción dibujada; "Video / Solo audio" en un selector
  segmentado; el resultado en una línea (`ExportPlanning.settingsLine`).
- Resolución, códec, calidad y HDR plegados en "Ajustes avanzados", con selectores segmentados y
  un interruptor para HDR. Frase bajo el botón: sin marca de agua, todo en el teléfono.
- Progreso con `LinearWavyProgressIndicator` y porcentaje grande en cifras tabulares.
- Fin y fallo con icono, título y acciones. El fallo explica qué hacer (`failureHint`) y ofrece
  "Reintentar con 1080p y H.264" cuando se exportaba con algo más exigente
  (`ExportPlanning.safeFallback`, `ExportViewModel.retryCompatible`).
- `AspectOutline` pasa al sistema de diseño, compartido por inicio y export.
- Pruebas: `ExportFallbackTest`; capturas de export regrabadas (nueva `export-avanzado`) y
  comparadas en el S23 junto con las de accesibilidad.

Siguiente paso: bloque D (cromo del editor).

## 2026-12-12 - Fase 6, bloque B: Inicio y Ajustes

- Inicio sin enlaces técnicos: la barra superior solo tiene Ajustes; un toque en un formato (9:16,
  16:9, 1:1, 4:5) crea el proyecto y "Más formatos" abre el diálogo completo.
- Recientes en cuadrícula de dos columnas con portada, duración, resolución, clips y fecha relativa
  (`RelativeDate`); con letra grande pasa a una columna. Estado vacío ilustrado con los formatos.
- Ajustes (`SettingsScreen`) agrupa Modelos de IA, Capacidades del dispositivo, Licencias y versión.
  Capacidades abre con un resumen legible (`CapabilitySummary`) sobre la tabla de códecs.
- Barra superior común (`ScreenTopBar`) en Ajustes, Modelos, Capacidades y Licencias.
- Pruebas: `RelativeDateTest`, `ShortResolutionTest`, `CapabilitySummaryTest`; accesibilidad y
  capturas de proyectos regrabadas y comparadas en el S23.

Siguiente paso: bloque C (Export).

## 2026-12-12 - Fase 6, bloque A: fundamentos del tema

- Inter 4.1 variable (OFL 1.1, archivo y SHA-256 en `docs/LICENSES.md`) con escala tipográfica
  completa y cifras tabulares, también en los textos dibujados de la timeline.
- Formas de 4 a 28 dp, esquema de movimiento expresivo de Material 3, roles de color documentados.
- Mapa háptico único (`HapticEvent`, `FotogramiaHaptics`) con límite a los encajes seguidos; se usa
  en el botón Listo de los paneles, la transición, el neutro de los deslizadores y el fin del export.
- Transiciones animadas entre pantallas y al cambiar de barra o panel en el editor.
- Avisos de terceros con la licencia de Inter; `ThirdPartyNoticesTest`, `HapticsTest` y
  `SliderNeutralTest`. Capturas de referencia de pantallas regrabadas en el S23.

Siguiente paso: bloque B (Inicio y Ajustes).

## 2026-12-12 - Plan de la Fase 6: experiencia de usuario

- Estudio de la experiencia de los editores móviles actuales y propuesta de rediseño sin
  funciones nuevas: siete bloques en `docs/ROADMAP.md`, principios e identidad en ADR-0023.

Siguiente paso: bloque A (fundamentos del tema).

## 2026-12-11 - Cierre de la Fase 5 y versión 0.5.0

- Fase 5 completa (bloques A a F), integrada en `develop` con #19, #20 y #22 a #25. Versión
  0.5.0 (código 5) con las notas en [CHANGELOG.md](../CHANGELOG.md).
- Suite instrumentada completa en el S23: 115 pruebas, sin fallos.

Siguiente paso: clave de subida cuando se decida publicar en una tienda.

## 2026-12-11 - Fase 5, bloque F: distribución

- Firma de publicación por variables de entorno (`FOTOGRAMIA_KEYSTORE` y otras tres), con la
  clave de depuración como respaldo; ambos caminos comprobados con un keystore desechable que se
  borró después. AAB de 84 MB y APK de 90 MB; la comprobación de permisos también corre al
  generar el AAB.
- 16 KB: zip y segmentos LOAD de las ocho bibliotecas nativas alineados a 16 KB.
- Licencias: 149 dependencias auditadas desde sus POM (148 Apache 2.0, checker-qual MIT); los
  avisos que exigen MIT y BSD-3 no estaban dentro de la app. Ahora van en
  `THIRD_PARTY_NOTICES.txt` y en la pantalla Licencias de terceros, probada en el S23.
- Documentación: docs/RELEASE.md, LICENSES.md, README y matriz.

La Fase 5 queda completa. Pendiente por decisión: clave de subida.

## 2026-12-11 - Fase 5, bloque E: regresión visual

- `Golden` (core/testing) compara capturas con referencias en `assets/golden/`, enmascarando
  barras del sistema y bordes; graba con `goldenRecord=true` (docs/TESTING.md).
- 20 capturas de pantallas (proyectos, editor con paneles, export en cada estado) y 5 cuadros de
  un export de muestra. Al repetir las comparaciones en el S23, ningún píxel cambió.
- Defectos encontrados y corregidos:
  - el tema dejaba sin fijar roles de Material 3: diálogos, menús y chips elegidos salían con los
    grises violáceos del tema base. Se fijaron todos con tokens propios (`AccentContainer`,
    `SurfaceHigh`), y el rojo de error cumple AA también sobre diálogos;
  - las pruebas de UI no tenían la `Surface` de la actividad y el texto sin color salía negro.
    `FotogramiaRoot` es ahora la raíz común de la app y de las pruebas.

Siguiente paso: bloque F (distribución).

## 2026-12-11 - Fase 5, bloque D: accesibilidad

- Pruebas de UI con los chequeos automáticos de accesibilidad (Accessibility Test Framework) en
  la lista de proyectos, el editor (sin selección, con un clip y con cada panel) y el export, más
  letra al doble en proyectos y export. Encontraron y se corrigieron:
  - el diálogo de proyecto nuevo aplastaba el chip 21:9 a 16 dp (ahora los formatos pasan de línea);
  - los chips de los paneles del editor y las pestañas de transiciones tenían áreas táctiles de
    38 a 44 dp (ahora 48 dp, el dibujo no cambia).
- Contraste WCAG AA (4,5:1) de todos los colores de texto sobre los fondos (`ContrastTest`).
- En la app real (S23), ningún elemento tocable queda sin etiqueta para el lector de pantalla.
  No se activó TalkBack: cambia ajustes del teléfono y requiere permiso.
- Incidente: las ejecuciones de `:benchmark` del bloque C desinstalaron la app al terminar y se
  borró el proyecto que había en el teléfono (los medios originales siguen en la galería). Se
  corrigió con `leaveApksInstalledAfterRun` y se comprobó que los proyectos sobreviven.

Siguiente paso: bloque E (regresión visual).

## 2026-12-11 - Fase 5, bloque C: rendimiento

- Recorte de persona: el segmentador corre en su propio hilo. Al exportar cada cuadro espera su
  máscara; en la vista previa el hilo de GL dibuja con la última máscara terminada y solo se
  segmenta un cuadro nuevo cuando acabó el anterior (tras un salto sí espera). En el S23, video
  vertical 1080x1920: de 18 a 23 cuadros/s a 30, con 15 máscaras/s.
- GPU para el segmentador descartada: el delegado de LiteRT 1.4.2 no admite
  `Convolution2DTransposeBias`. Cambiar de versión de LiteRT requiere permiso.
- Fotos de 200 MP: se exportan en 1,2 s sin problemas de memoria (`HugeImageExportTest`).
- Módulo `:benchmark` con Macrobenchmark 1.5.0: arranque en frío sin compilar y con perfil, y
  generador del perfil de referencia (arranque y lista de proyectos). Perfil incluido en el
  release mediante `profileinstaller` 1.4.1. Arranque: mediana de 264 ms a 247 ms.

Siguiente paso: bloque D (accesibilidad).

## 2026-12-11 - Fase 5, bloque B: robustez y seguridad

- Documentos de proyecto: máximo 16 MB, valores razonables (`ProjectSanity`: lienzo, cuadros por
  segundo, duraciones, cantidades y URI solo `content` o `file`) y el id de su carpeta, para que
  un documento copiado no se guarde encima de otro. Si no se leen ni el documento ni el respaldo,
  el proyecto aparece como dañado en la lista y solo se puede eliminar.
- Importar medios: toda excepción del sistema se convierte en un mensaje; se rechazan otros
  orígenes, imágenes de más de 210 MP, medios de más de 24 h y archivos truncados (el índice
  anuncia muestras que no se pueden leer).
- LUT `.cube`: dominio vacío, números no finitos y tablas con demasiadas entradas.
- Export: avisa de los medios faltantes antes de llamar a Media3.
- Verificado en el S23 Ultra: `MalformedMediaTest` y `MediaProbeTest` sin fallos; un proyecto
  dañado a propósito se mostró y se eliminó desde la lista (antes cerraba la app).

Pendiente para el bloque C: medir fotos de 200 MP en vista previa y export; Media3 no limita
el tamaño al decodificar imágenes.

## 2026-12-11 - Fase 5, bloque A: funciones pendientes

- Bloques de la Fase 5 en el ROADMAP. Decisiones: compatibilidad solo en el S23 Ultra; la firma
  con clave de subida queda para después.
- Export de solo audio: la mezcla del proyecto con su bus maestro en AAC dentro de un M4A, en
  `Music/fotogramia` (`CompositionCompiler.compileAudio`, `AudioOnlyExportTest`).
- Seis formatos rápidos de export (vertical para redes, horizontal 1080p, 4:5, cuadrado, archivo
  4K y ligero para enviar) que eligen códec, resolución y calidad según lo que codifica el
  dispositivo y avisan si el lienzo no tiene su proporción.
- Lienzo de tamaño libre en el panel Lienzo: lados pares de 240 a 4096 px.

Verificado en el S23 Ultra: `AudioOnlyExportTest` y `MixerExportTest` sin fallos; tamaño libre
1001x1500 aplicado como 1000x1500 desde el panel Lienzo. Pendiente: la pantalla de export no
se vio en el dispositivo (necesita medios; se cubre en el bloque E).

Siguiente paso: bloque B (robustez y seguridad).

## 2026-12-09 - Cierre de la Fase 4 y versión 0.4.0

- Fase 4 completa (bloques A a F), integrada en `develop` con #16. Versión 0.4.0 (código 4) con
  las notas en [CHANGELOG.md](../CHANGELOG.md).

Siguiente paso: Fase 5 (producción).

## 2026-12-09 - Fase 4 completa: bloques A a F

Hecho y verificado en el S23 Ultra (suite instrumentada completa sin fallos):
- Bloque A: gestor de modelos con verificación SHA-256 por versión de la app, descarga en la
  compilación con caché, whisper.cpp v1.9.6 por JNI (sin OpenMP, arm64 base) y LiteRT 1.4.2 con
  GPU. Pantalla Modelos con importación de whisper small.
- Bloque B: subtítulos automáticos con whisper y Silero VAD, palabras con tiempo, pista de texto
  nueva y exportación SubRip y WebVTT (ADR-0022).
- Bloque C: karaoke por palabra o relleno (`AiExportTest.karaokeResaltaLaPalabraQueSuena`).
- Bloque D: quitar o desenfocar el fondo detrás de la persona cuadro a cuadro (`AiExportTest`).
- Bloque E: reencuadre vertical 9:16 que sigue la cara con BlazeFace; la decodificación detecta
  una cara dibujada en su sitio (`VisionWrappersTest`).
- Bloque F: superresolución x4 de imágenes de hasta 1280 px; en video no se integra.
- APK release: 89,8 MB con arm64 y x86_64 (unos 80 MB solo arm64), sin permiso de red, bibliotecas
  y modelos alineados a 16 KB. Mediciones en `docs/AI_MODELS.md`.
- Corregido en la revisión: la pantalla Modelos se cerraba al intentar verificar whisper small
  como si estuviera empaquetado.

Limitaciones: el recorte de persona va a 10 a 25 cuadros por segundo en la vista previa; los
flujos del editor (subtítulos, reencuadre, mejorar) se probaron por partes y no de punta a punta
en la UI, porque requieren medios de la galería.

Siguiente paso: cierre de la Fase 4 y versión 0.4.0, o Fase 5.

## 2026-12-09 - Fase 4: alcance y modelos autorizados

- Alcance decidido (ADR-0021): subtítulos automáticos y karaoke, quitar o cambiar el fondo,
  reencuadre por caras y superresolución x4 con medición favorable. Se descartan silencios, BPM,
  escenas, cortes por reglas, estabilización, interpolación e inpainting.
- Modelos autorizados con tamaño, fuente y SHA-256 en `docs/AI_MODELS.md`: whisper base q5_1,
  Silero VAD 6.2.0, selfie_segmenter cuadrado y horizontal, blaze_face_full_range y Real-ESRGAN
  x4v3; whisper small q5_1 opcional desde archivo. Bibliotecas nativas: whisper.cpp v1.9.6 y
  LiteRT (luego fijado en 1.4.2, ver la entrada del bloque A).
- MediaPipe Tasks queda fuera: `tasks-core` 1.3.0 arrastra `transport-backend-cct`, que declara
  `INTERNET`. La visión usa LiteRT directamente.
- Peso estimado de la app en arm64 con los modelos incluidos: unos 80 MB.

Siguiente paso: bloque A de la Fase 4 (gestor de modelos y runtimes).

## 2026-12-09 - Licencia

- El repositorio adopta la licencia Apache 2.0, la misma de Media3, Compose y Kotlin, con
  `LICENSE` (texto oficial) y `NOTICE`. Queda resuelto el pendiente del cierre de la Fase 3.

Siguiente paso: Fase 4 (IA local), que requiere autorizar cada modelo.

## 2026-12-08 - Cierre de la Fase 3 y versión 0.3.0

- Fase 3 completa (bloques A a F). Primera versión publicada en `main`: 0.3.0, con las notas en
  [CHANGELOG.md](../CHANGELOG.md).
- Revisión de conjunto en el S23 Ultra: suite instrumentada completa, `gradlew build` y
  manifiesto de release sin permiso de red.
- Pendiente antes de distribuir la app: elegir la licencia del repositorio.

Siguiente paso: Fase 4 (IA local), que requiere autorizar cada modelo.

## 2026-12-08 - Fase 3, bloque F: export 4K, HEVC y HDR

Hecho y verificado en el S23 Ultra:
- Pantalla de export con resolución (720p, 1080p, 1440p y 4K, solo las que admite el
  codificador), códec, calidad Normal o Alta con tasa de bits explícita y, si el proyecto tiene
  videos HDR, "Conservar HDR" (ADR-0020).
- El export compila el proyecto con el lienzo al tamaño de salida: texto, desenfoque y máscaras
  se dibujan a la resolución final.
- HDR: sin marcar se convierte a SDR de forma explícita; marcado sale en HEVC de 10 bits con
  `c2.qti.hevc.encoder.hdr` (comprobado en el teléfono: un export 4K de un clip HLG sintético
  sale con BT.2020 y transferencia HLG). `HdrPolicy` explica por qué un montaje no puede
  conservar HDR y el motor lo comprueba antes de empezar.
- `ExportResolutionTest` (4K HEVC y 720p H.264 con capa, fondo y texto en su sitio) y
  `HdrExportTest` (5 pruebas con un clip HLG de 10 bits generado en el dispositivo). En JVM,
  `ExportFormatTest`, `HdrPolicyTest` y `ExportPlanningTest`. Suite instrumentada completa:
  59 pruebas.

Hallazgos:
- Con varias secuencias, Media3 rellena los huecos con cuadros SDR que en modo HDR lanzan una
  excepción en otro hilo y cierran el proceso; el texto y las imágenes SDR hacen fallar el
  export HDR. De ahí las reglas de `HdrPolicy`.

Limitaciones conocidas: conservar HDR solo sirve para montajes de un carril de videos HDR sin
texto, capas, transiciones ni efectos de color; la vista previa sigue el comportamiento por
defecto de Media3 con medios HDR; la frecuencia de salida es la del lienzo; faltan export solo
audio y presets para redes.

Siguiente paso: cierre de la Fase 3 (versión y revisión de conjunto) antes de la Fase 4.

## 2026-12-08 - Fase 3, bloque E: animaciones de texto y plantillas

Hecho y verificado en el S23 Ultra:
- Animaciones de texto (ADR-0019): nueve de entrada y salida (fundido, subir, caer, deslizar,
  zoom, rebote, máquina de escribir, palabra a palabra y barrido) con duración de 0,1 a 5 s, y
  tres bucles (latido, flotar y parpadeo). Se componen sobre los keyframes de la transformación;
  dividir un texto deja la entrada en la primera parte y la salida en la segunda.
- Seis plantillas de estilo en el panel Texto (título, subtítulo, rótulo inferior, cita, neón y
  palabra a palabra): cambian estilo, animaciones y posición y conservan el texto.
- Plantillas de proyecto: "Guardar como plantilla" en el panel Lienzo guarda lienzo, fondo,
  mezcla y textos sin medios (comprobado en el archivo guardado en el teléfono); la pantalla de
  proyectos tiene una sección Plantillas para crear un proyecto desde una y borrarla.
- `TextAnimationExportTest` (4 pruebas) mide en el export el fundido, el deslizamiento, el
  barrido y que la máquina de escribir deja cada letra en su sitio. `TextMotionTest` (9),
  `TemplateStoreTest` (2) y pruebas nuevas de los ViewModel en JVM. Suite instrumentada
  completa: 52 pruebas.

Corregido durante el bloque:
- El texto semitransparente salía oscurecido: el shader de superposiciones de Media3 mezcla con
  alfa sin premultiplicar y el bitmap de Android está premultiplicado, así que la opacidad se
  aplicaba dos veces. `TextLayerOverlay` entrega ahora el cuadro sin premultiplicar. Afectaba
  también a la opacidad, los bordes suavizados y la sombra del texto desde la Fase 2.
- La máquina de escribir con texto centrado recentraba lo ya escrito: ahora se dibuja el texto
  entero recortado hasta lo revelado.
- Un proyecto con textos y sin video (recién creado desde una plantilla) mostraba un error de
  vista previa: el reproductor lo trata como vacío, igual que el editor.

Limitaciones conocidas: las plantillas de estilo integradas no se editan ni se amplían; palabra
a palabra cuenta palabras separadas por espacios; la conversión a alfa sin premultiplicar copia
el cuadro en cada cuadro con texto activo; un proyecto creado desde una plantilla no muestra sus
textos en la timeline hasta añadir un video, y la lista de proyectos le da la duración de los
textos; el aviso de "Plantilla guardada" aparece sobre el panel Lienzo.

Siguiente paso: bloque F de la Fase 3 (export 4K, HEVC y HDR).

## 2026-12-08 - Fase 3, bloque D: mezclador de audio

Hecho y verificado en el S23 Ultra:
- Mezclador por pista (ADR-0018): ganancia en dB, balance, ecualizador de tres bandas con
  valores predefinidos, compresor (Voz, Suave, Fuerte o a medida) y atenuación automática
  mientras suena otra pista, con cantidad, ataque y liberación.
- Bus maestro con ganancia y limitador sin anticipación, activo por defecto a -1 dBFS.
- Volumen del clip animable con keyframes en el panel Volumen; dividir, unir, recortar,
  velocidad y congelar conservan la curva. Esquema 3 con migración desde el 2 (comprobada al
  abrir en el teléfono un proyecto guardado con el esquema anterior).
- Panel Mezclador en la barra general: un canal por pista con sonido y el maestro.
- `MixerExportTest` (6 pruebas) mide en el export la ganancia y la atenuación con su rampa, el
  ecualizador, el compresor, el balance de un mono, el limitador y el volumen con keyframes.
  `MixerDspTest` (7) y `AudioMixTest` (6) en JVM. Suite instrumentada completa: 48 pruebas.

Corregido durante el bloque:
- El mezclador de Media3 recorta la suma en 16 bits antes del maestro: cada clip sale con 12 dB
  de margen que el maestro devuelve antes del limitador. La cadena saca siempre estéreo para que
  una primera entrada mono no reduzca a mono las demás.

Limitaciones conocidas: la atenuación se decide por la presencia de clips de la pista que la
dispara, no por su nivel, y la forma de onda de la timeline no la muestra; el estado del
compresor se reinicia en cada clip; no hay medidores de nivel ni detección de BPM; el panel
Mezclador es alto y reduce el visor; sigue el cuadro con tamaño anterior del visor en pausa al
abrir o cerrar paneles.

Siguiente paso: bloque E de la Fase 3 (animaciones de texto y plantillas).

## 2026-12-08 - Fase 3, bloque C: catálogo de efectos, LUT .cube y modos de fusión

Hecho y verificado en el S23 Ultra:
- Catálogo de 16 efectos con manifiestos en `engine:model` y un shader por efecto en los assets
  de `engine:rendering` (ADR-0017). Color: brillo, contraste, saturación, exposición,
  temperatura, tinte, blanco y negro, sepia e invertir. Estilo: viñeta, pixelado, grano,
  aberración cromática, nitidez, posterizar y desenfoque. Los parámetros en píxeles escalan con
  la resolución.
- Parámetros con keyframes en el cabezal, como Transformar. Dividir, recortar, cambiar la
  velocidad y congelar conservan la animación con el mismo código que Transformar
  (`EffectCatalogTest` cubre dividir y unir).
- LUT `.cube`: se importa con el selector de documentos, se copia al proyecto y se valida con un
  lector propio (tablas 3D de 2 a 65 puntos); intensidad animable.
- Modos de fusión en imágenes de una pista de capas: Multiplicar, Trama, Superponer, Luz suave,
  Oscurecer, Aclarar, Sumar y Diferencia. La imagen fusionada se dibuja encima de todas las capas
  de video y no admite efectos, máscara ni clave.
- Panel Efectos con pestañas Color, Estilo, LUT y Fusión, lista ordenada de efectos aplicados y
  editor de parámetros.
- `EffectCatalogExportTest` (5 pruebas) exporta cada efecto y lo compara con su fórmula en
  Kotlin; `EffectCatalogTest` (7 pruebas JVM). Suite instrumentada completa: 42 pruebas.

Corregido durante el bloque:
- El grano con `mediump` y un hash con `sin()` daba ruido casi constante en la GPU del S23 y
  desplazaba la media 63 niveles. Ahora usa `highp` y un hash aritmético.

Limitaciones conocidas: los modos de fusión no se aplican a capas de video (Media3 1.11.1 no
permite cambiar el programa del compositor, ver RESEARCH); con la reproducción en pausa, al abrir
o cerrar un panel el visor puede mostrar el último cuadro con el tamaño anterior hasta que se
reproduce o se mueve el cabezal.

Siguiente paso: bloque D de la Fase 3 (mezclador de audio).

## 2026-12-08 - Fase 3, bloque B: keyframes con editor de curvas

Hecho y verificado en el S23 Ultra:
- Keyframes de posición, escala, rotación y opacidad en clips de video, imagen y texto
  (ADR-0016). En el panel Transformar: anterior, poner o quitar y siguiente; los deslizadores y
  los gestos del visor editan el keyframe del cabezal cuando la propiedad está animada.
- Curva por tramo: Lineal, Entrada, Salida, Suave, Mantener, Resorte, Rebote y una Bézier propia
  con dos tiradores que admite pasarse del valor.
- Rombos de los keyframes sobre el clip seleccionado en la timeline.
- Dividir, unir, recortar el inicio, cambiar la velocidad y congelar conservan la animación
  respecto del contenido (`KeyframeCommandsTest`, 9 pruebas).
- `KeyframeExportTest` (4 pruebas) comprueba el brillo de cada cuadro contra el modelo, con curva
  de entrada, velocidad 2x, división y reversa.

Corregido durante el bloque:
- Con el fondo negro por defecto no se añadía el relleno de fondo y el codificador descartaba el
  alfa: la opacidad parcial de la pista principal no se veía. Ahora el fondo sólido se rellena
  siempre.

Limitaciones conocidas: tocar un rombo de la timeline no salta a él (se usan los botones de
anterior y siguiente); el volumen y los parámetros de máscara, clave y efectos aún no se animan.

Siguiente paso: bloque C de la Fase 3 (catálogo de efectos con manifiestos, LUT .cube y modos de
fusión).

## 2026-12-08 - Fase 3, bloque A: velocidad, rampas, congelar y reversa

Hecho y verificado en el S23 Ultra:
- Velocidad constante de 0,1x a 10x y curvas de velocidad (`SpeedRamp`) con cinco presets
  (Montaje, Héroe, Bala, Acelerar, Frenar) y opción de mantener el tono. `SpeedMap` traduce
  tiempos en escalones de un cuadro; dividir, recortar y unir conservan la curva (ADR-0015).
- El compilador pasa la velocidad a Media3 con un `SpeedProvider` escalonado, igual en el visor
  y en el export (`SpeedExportTest`).
- Congelar: extrae el cuadro del cabezal a `frames/` y pone un clip de imagen de 3 s entre las
  dos partes del clip.
- Reversa: se prepara un proxy invertido en `proxies/` (recodificado todo intra, remux en orden
  inverso y audio invertido) con progreso en el visor; deshacer quita la reversa.
- Panel Velocidad con deslizador logarítmico, editor de curva táctil y etiqueta de velocidad en
  el clip. El visor se recupera solo una vez si el reproductor falla.

Limitaciones conocidas: el proxy invertido recodifica el video completo aunque se use un
tramo; la miniatura del clip invertido no siempre muestra su primer cuadro. Se observó una vez
`Source not found` en `DefaultAudioMixer` tras llegar al final y desplazar; no se reprodujo.

Siguiente paso: bloque B de la Fase 3 (keyframes en la UI con editor de curvas).

## 2026-12-08 - Fase 2, bloque B: transiciones, máscaras y claves

Hecho y verificado en el S23 Ultra:
- Catálogo de 21 transiciones en cuatro categorías (básicas, cortinillas, movimiento, efectos)
  con un shader por tipo y referencia en Kotlin (`TransitionMath`). `TransitionCatalogExportTest`
  exporta los 21 tipos y compara los cuadros con la referencia.
- Carriles rediseñados: cuerpo de cada clip arriba y colas abajo, y solo el entrante decide qué
  se ve (ADR-0014). Nueva regla: las transiciones de entrada y salida de un clip no pueden sumar
  más que su duración.
- Máscaras geométricas (rectángulo, elipse, lineal, con giro, suavizado e inversión) y claves de
  croma y luma por clip, aplicadas antes del ajuste al lienzo (`MatteExportTest`).
- Panel de transiciones con pestañas por categoría y miniaturas animadas calculadas con la
  referencia; paneles Máscara y Croma en la barra del clip. Revisados en el teléfono con el
  proyecto sintético, incluida la reproducción de una transición en el visor.

Corregido durante la revisión:
- El compositor de Media3 desfasa unos dos cuadros las entradas secundarias; el diseño con
  regiones disjuntas en ambos carriles dejaba franjas vacías y se sustituyó.
- "Acercar" en progreso 0 mostraba el píxel central; con escala nula ya no cubre nada.
- Los zooms pasan a la categoría Efectos para equilibrar las pestañas.

Limitaciones conocidas: faltan el cuentagotas para la clave y la edición de la máscara con
gestos; los parámetros de máscara y clave no se animan hasta la Fase 3.

Siguiente paso: cerrar la Fase 2 y preparar la Fase 3 (velocidad, keyframes en la UI, efectos,
modos de fusión).

## 2026-12-07 - Fase 2, bloque A: multipista, capas, texto y audio

Hecho y verificado en el S23 Ultra:
- Modelo en esquema 2 con migración desde el 1: pistas de video, audio y texto; la primera de
  video es la principal (magnética, única con transiciones) y las demás son libres. Comandos
  nuevos con pruebas JVM (`LayerCommandsTest`). Decisiones en ADR-0013.
- Compositor de Media3 con varias secuencias: superposición e imagen en imagen, pantalla
  dividida, transformaciones (posición, escala, rotación, opacidad, recorte, volteo), formatos
  9:16, 16:9, 1:1, 4:5, 3:4 y 21:9 con fondo de color, degradado o desenfoque.
- Texto dibujado en el export y en la vista previa con fuentes del sistema: fuente, negrita,
  cursiva, tamaño, alineación, color, contorno, caja y sombra.
- Audio multipista con volumen hasta 200 % y fundidos de entrada y salida.
- Timeline con pistas libres, miniaturas, forma de onda escalada por el volumen y rampas de
  fundido; recortar, mover en el tiempo y entre pistas; ocultar o silenciar cada pista.
- Paneles Transformar (con gestos de arrastre, pellizco y giro en el visor), Texto, Audio del
  clip y Lienzo. Revisados en el teléfono con un proyecto sintético.
- Pruebas instrumentadas: `LayerExportTest` (8), `TextFontTest` (4), `ExportPocTest` y las de
  reproducción.

Corregido durante la revisión:
- `CompositionPlayer` exige `EditedMediaItem.setDurationUs` con varias secuencias; sin ello el
  proyecto no abría.
- El fundido de audio llegaba tarde por contar desde el inicio de la fuente y no del clip.
- Con varias secuencias el visor no se redibujaba tras editar: se recrea el reproductor, como
  en los saltos (PoC 1).
- En el S23 las familias genéricas (`Typeface.SERIF`, `MONOSPACE`) y `create(SANS_SERIF, BOLD)`
  devuelven la fuente del sistema sin cambios. Las fuentes serif, mono y estrecha se cargan
  desde `/system/fonts` y la sans se pide por nombre (`SystemTypefaces`).

Limitaciones conocidas: los modos de fusión pasan a la Fase 3; falta tamaño de lienzo libre en
la UI; la velocidad distinta de 1 sigue sin soportarse en el compilador.

Siguiente paso: Fase 2, bloque B (máscaras geométricas, chroma key, resto del catálogo de
transiciones y sus categorías).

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
