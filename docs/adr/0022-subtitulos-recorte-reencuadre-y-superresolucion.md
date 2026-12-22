# ADR-0022: Subtítulos, recorte de persona, reencuadre y superresolución

Estado: Aceptada. Fecha: 2026-12-09. Fase 4, bloques B a F. Desarrolla ADR-0021.

## Contexto

ADR-0021 fijó el alcance de la IA local y los modelos. Faltaba decidir cómo entra cada función
en el documento de proyecto, en la composición de Media3 y en el editor, sin red y con el mismo
resultado en vista previa y export.

## Decisión

### Subtítulos automáticos (bloque B)

- El editor transcribe el clip seleccionado si suena; si no, los clips de la pista principal; si
  no hay, la primera pista de audio. Los clips en reversa no se transcriben.
- El audio del tramo de fuente se decodifica con MediaCodec a PCM mono de 16 kHz y se pasa a
  whisper.cpp con Silero VAD. Se usa whisper small si se importó y, si no, el base empaquetado.
- whisper devuelve tokens con tiempo (`token_timestamps`). Los tokens se juntan en palabras en
  Kotlin (un token que empieza con espacio abre palabra; los bytes UTF-8 se juntan antes de
  decodificar). Con VAD whisper solo traslada al audio original los tiempos de cada segmento, no
  los de los tokens: los de las palabras se reparten en proporción dentro del segmento.
- Los tiempos de fuente pasan a tiempo de proyecto con el mapa de velocidad del clip.
- `SubtitleBuilder` parte las palabras en subtítulos de hasta dos líneas de 32 caracteres; corta
  tras una pausa de 0,8 s, al pasar de 6 s o al terminar una frase. Cada subtítulo dura al menos
  0,7 s sin pisar al siguiente, y dos líneas se equilibran.
- Los subtítulos son clips de texto normales en una pista de texto nueva (`AddSubtitles`), con un
  estilo por defecto en el tercio inferior: se editan, mueven y animan como cualquier texto.
- Exportación a SubRip y WebVTT de la pista del texto seleccionado (o la última de texto), con
  el selector de documentos del sistema.

### Karaoke (bloque C)

- `TextSpec.karaoke` guarda las palabras con su rango de caracteres y su tiempo relativo al clip,
  el color de resalte y el estilo: solo la palabra que suena, o relleno que avanza.
- Una palabra sigue resaltada hasta que empieza la siguiente, para no parpadear en las pausas.
- `TextPainter` vuelve a dibujar el texto en el color de resalte recortado a la zona de las
  palabras activas (`Layout.getSelectionPath`), así coincide letra a letra en vista previa y
  export. Al cambiar el contenido del texto el karaoke se descarta; al dividir o recortar un clip
  sus palabras se corren con el resto de la animación.
- El campo nuevo tiene valor por defecto: no cambia la versión de esquema.

### Estilos de subtítulos y cambio de estilo sin retranscribir

- `SubtitleStyle` reúne el aspecto de unos subtítulos: texto (color, tamaño, contorno, sombra,
  caja), posición vertical, resaltado de la palabra activa (color, caja de color y tamaño de 1 a
  1,5 veces), líneas (1 o 2) y palabras por línea (automático o de 1 a 6). `SubtitleStyles` ofrece
  siete plantillas pensadas para 9:16.
- Todo subtítulo generado guarda el tiempo de cada palabra en `TextSpec.karaoke`; sin karaoke el
  estilo es `KaraokeStyle.NONE` (no resalta, pero conserva las palabras). Así se puede cambiar de
  estilo, agrupar de otra forma o activar el karaoke sin transcribir de nuevo.
- `RestyleSubtitles` cambia solo el aspecto de la pista; `RegroupSubtitles` vuelve a agrupar las
  palabras guardadas y restiliza en un solo paso de deshacer. Ambos rechazan una pista bloqueada
  (ADR-0027) sin cambiar nada y el editor avisa.
- Pistas mixtas: una pista de texto puede mezclar subtítulos transcritos con títulos del usuario o
  con subtítulos editados a mano (que pierden el tiempo de sus palabras, `SetText`). Solo los
  subtítulos transcritos se vuelven a agrupar (`SubtitleBuilder.regrouped`), por tramos de clips
  transcritos contiguos: el clip que no lo es corta el tramo y ningún subtítulo nuevo pasa del
  inicio del clip siguiente, así que nunca pisa un título. Los títulos conservan contenido,
  aspecto, posición y tiempo. Un texto editado a mano que conserva el aspecto de los subtítulos
  sigue el estilo nuevo en su sitio; uno con aspecto propio se considera título y no se toca.
  `SubtitleTracks.find` trata como pista de subtítulos la que tenga algún clip transcrito.
- `TextPainter` dibuja la caja de la palabra activa antes que el texto y, con tamaño mayor, la
  vuelve a dibujar crecida desde su centro sin dejar debajo la palabra normal. La vista previa
  animada del panel de IA usa `TextPainter` sobre un bitmap, igual que el export.
- `SubtitleBuilder` garantiza inicios estrictamente crecientes aunque dos palabras compartan
  instante, y una frase termina también con comillas o paréntesis de cierre.

### Recorte de persona (bloque D)

- `Clip.person` (`PersonMatte`): quitar el fondo (transparente: deja ver las pistas de abajo o el
  fondo del lienzo) o desenfocarlo, con borde ajustable. Así "cambiar el fondo" es poner otro
  clip, imagen o color debajo, sin un modo propio.
- `PersonMatteEffect` es un efecto GL en coordenadas del medio, tras máscara y clave. En cada
  cuadro reduce el medio al tamaño del segmentador (256x256, o 256x144 si el medio es
  horizontal), lo lee con `glReadPixels`, ejecuta LiteRT en CPU con XNNPACK y sube la máscara
  como textura. El delegado de GPU necesitaría su propio contexto dentro del hilo de GL de Media3.
- La máscara se suaviza en el tiempo (peso 0,6 al cuadro nuevo) y se reinicia tras un salto.
- El desenfoque es un disco de 24 muestras en tres anillos, mezclado fuera de la persona.

### Reencuadre por caras (bloque E)

- "Vertical 9:16 siguiendo caras" cambia el lienzo a 9:16 con el lado corto actual y calcula para
  cada clip de la pista principal una escala que cubre el lienzo y un desplazamiento horizontal
  animado. Es un solo paso de deshacer (`Reframe`).
- BlazeFace de rango completo se ejecuta sobre cuadros cada 0,2 s (MediaMetadataRetriever,
  cuadro exacto, reducido a 320 px), con la imagen ajustada sin deformar a 192x192. La
  decodificación replica el gráfico de MediaPipe: 2304 anclas de paso 4, sigmoide, umbral 0,6 y
  supresión de solapes 0,3. Se sigue la cara más grande.
- El recorrido se rellena donde no hay cara, pasa por una zona muerta del 4 % y un suavizado
  exponencial hacia delante y hacia atrás, y se simplifica con Douglas-Peucker a pocos keyframes
  lineales. El desplazamiento nunca deja ver bordes y respeta recorte y volteo.

### Superresolución (bloque F)

- Real-ESRGAN x4v3 amplía imágenes de hasta 1280 px de lado mayor por teselas de 128 con 8 px de
  solape, y limita el resultado a 4096 px. El PNG queda en el proyecto y sustituye al medio del
  clip (`ReplaceImage`); el original se quita del proyecto si ningún otro clip lo usa.
- En video no se integra: un cuadro de 1080p son 135 teselas, y ni con GPU el procesado cuadro a
  cuadro de un clip entra en tiempos de edición. Se mide en el S23 y se registra en
  `docs/AI_MODELS.md`.

### Entrega

- Las tareas largas (transcribir, buscar caras, ampliar) muestran progreso y se pueden cancelar.
- Los modelos van sin comprimir en todo APK que los incluya, también en los de prueba de los
  módulos que dependen de `engine:ai`.

## Consecuencias

- Todas las funciones corren sin red y dejan resultados editables en el documento.
- El recorte de persona añade una lectura de GPU a CPU y una inferencia por cuadro: su coste
  en vista previa y export se mide en el S23.
- La precisión de las palabras con VAD es aproximada dentro de cada segmento.
