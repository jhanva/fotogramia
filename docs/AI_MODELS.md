# Modelos de IA

Registro de cada modelo autorizado para la Fase 4 (ADR-0009 y ADR-0021). La app no tiene permiso
de red (ADR-0008): los modelos van dentro de la app o se importan desde archivo, y se validan por
SHA-256 antes de cargarlos. Ningún modelo se agrega, se quita ni cambia de versión sin
autorización explícita.

Autorizados el 2026-12-09. Tamaño en bytes y SHA-256 medidos sobre el archivo descargado de la
fuente indicada; licencia leída de la ficha del modelo o del repositorio oficial.

## Incluidos en la app

| Uso | Archivo | Bytes | Licencia | SHA-256 |
|---|---|---|---|---|
| Subtítulos y karaoke | `ggml-base-q5_1.bin` (whisper base, multilingüe, cuantizado q5_1) | 59707625 | MIT | `422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898` |
| Detección de voz para los subtítulos | `ggml-silero-v6.2.0.bin` (Silero VAD 6.2.0) | 885098 | MIT | `2aa269b785eeb53a82983a20501ddf7c1d9c48e33ab63a41391ac6c9f7fb6987` |
| Quitar o cambiar fondo | `selfie_segmenter.tflite` (256x256) | 249537 | Apache 2.0 | `191ac9529ae506ee0beefa6b2c945a172dab9d07d1e802a290a4e4038226658b` |
| Quitar o cambiar fondo, video horizontal | `selfie_segmenter_landscape.tflite` (144x256) | 250177 | Apache 2.0 | `490e9ea734313e0de10fa0cd9e3c6133e36ea4db2b7a49bde9ef019f72796b8e` |
| Reencuadre por caras | `blaze_face_full_range.tflite` | 1083786 | Apache 2.0 | `3698b18f063835bc609069ef052228fbe86d9c9a6dc8dcb7c7c2d69aed2b181b` |
| Superresolución x4 | `realesr_general_x4v3.tflite` (Real-ESRGAN general x4v3, FP16) | 3549456 | BSD-3-Clause | `6d597b46d812ada42bdde641ec6e78c0ef0b78ff5a825fcfd74b9a1b3bcbe9a4` |

## Opcional, importado desde archivo

| Uso | Archivo | Bytes | Licencia | SHA-256 |
|---|---|---|---|---|
| Subtítulos de mayor calidad | `ggml-small-q5_1.bin` (whisper small, multilingüe, q5_1) | 190085487 | MIT | `ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb` |

## Fuentes

- whisper: `huggingface.co/ggerganov/whisper.cpp`, revisión
  `5359861c739e955e79d9a303bcbc70fb988958b1`. Pesos de OpenAI Whisper, MIT.
- Silero VAD: `huggingface.co/ggml-org/whisper-vad`, revisión
  `9ffd54a1e1ee413ddf265af9913beaf518d1639b`; proyecto original `github.com/snakers4/silero-vad`,
  MIT.
- MediaPipe: `storage.googleapis.com/mediapipe-models/` (rutas `image_segmenter/selfie_segmenter`,
  `image_segmenter/selfie_segmenter_landscape` y `face_detector/blaze_face_full_range`, versión
  `latest` a la fecha de autorización). Fichas de Google leídas completas: "MediaPipe Selfie
  Segmentation" y "MediaPipe BlazeFace (Full Range)", ambas "Apache License, Version 2.0". Las
  copias de `huggingface.co/litert-community` tienen el mismo SHA-256.
- Real-ESRGAN: `huggingface.co/litert-community/real-esrgan-x4v3-litert`, revisión
  `0a6fc35ba3e34e80b53f43089c1d2b612d33bea9`. Conversión a LiteRT publicada por la organización
  litert-community (no verificada en Hugging Face); pesos originales de
  `github.com/xinntao/Real-ESRGAN`, BSD-3-Clause.

## Uso previsto y límites declarados en las fichas

- selfie_segmenter: segmentación de personas en apps interactivas; puede incluir a varias personas
  de tamaño parecido y perder detalles finos como dedos.
- blaze_face_full_range: caras visibles hasta unos 5 m, giro de hasta 45 grados; la ficha cita el
  auto-zoom y AutoFlip como usos previstos. Vigilancia y reconocimiento de identidad quedan
  explícitamente fuera de alcance; fotogramia solo usa la posición de la cara para encuadrar.
- Real-ESRGAN x4v3: entrada de 128x128 y salida de 512x512 por bloque; las imágenes mayores se
  procesan en mosaico. Se integra solo si la medición en el S23 Ultra da tiempos aceptables.

## Mediciones en el dispositivo

Galaxy S23 Ultra, 2026-12-09, compilación de depuración (whisper en Release):

| Modelo | Uso | Tiempo |
|---|---|---|
| whisper base q5_1 con Silero VAD, 4 hilos | 3,5 s de voz sintética en español | 3,4 s (factor 1,0) |
| selfie_segmenter 256x256, CPU | un cuadro | 75 ms en el hilo de GL; mediana de 44 ms en hilo propio (2026-12-11) |
| selfie_segmenter 256x144, CPU | un cuadro | 42 ms en el hilo de GL; mediana de 25 ms en hilo propio (2026-12-11) |
| Recorte de persona en el export, CPU | por cuadro, lectura y subida incluidas | 40 a 118 ms |
| blaze_face_full_range, CPU | un cuadro | 35 ms |
| Real-ESRGAN x4v3, GPU | una tesela de 128 a 512 | 73 ms |
| Real-ESRGAN x4v3, GPU | imagen de 300x200 a 1200x800 (6 teselas) | 620 ms |

Consecuencias: whisper base transcribe en tiempo real, aproximadamente; el recorte de persona
mantiene 30 cuadros por segundo en la vista previa porque el segmentador va en su hilo y la
máscara se actualiza unas 15 veces por segundo (Fase 5; el delegado de GPU no admite
`Convolution2DTransposeBias`, así que el segmentador sigue en CPU); la superresolución de una imagen de 1280 px
(unas 130 teselas) tarda unos 10 s, aceptable para fotos y no para video (ADR-0022).
