# ADR-0018: Mezclador de audio

Estado: Aceptada. Fecha: 2026-12-08. Bloque D de la Fase 3.

## Contexto

Hasta la Fase 2 cada clip tenía volumen constante y fundidos (`GainEnvelope` sobre
`GainProcessor`). La Fase 3 pide un mezclador con ecualizador, compresor, limitador y atenuación
automática (ducking), y el volumen animable con keyframes (ADR-0016).

Media3 1.11.1 aplica procesadores de audio en dos sitios: en cada `EditedMediaItem` y sobre la
mezcla de todas las secuencias (`Composition.Builder.setEffects`). Comprobado con `javap`:
`CompositionPlayerInternal` pasa los procesadores de la composición a
`PlaybackAudioGraphWrapper.setAudioProcessors`, así que funcionan en la vista previa y en el
export. No hay procesadores por secuencia (`EditedMediaItemSequence.Builder` no tiene efectos),
ni una entrada lateral (sidechain) de una secuencia a otra.

## Decisión

- Modelo (`AudioMix.kt`):
  - `Track.mixer: TrackMixer`: ganancia en dB (-60 a +12), balance (-1 a 1), ecualizador de tres
    bandas (estante de graves a 120 Hz, campana de 200 Hz a 5 kHz con Q 1 y estante de agudos a
    8 kHz, ±12 dB), compresor opcional (umbral, relación, ataque, liberación, compensación) y
    atenuación opcional.
  - `Project.master: MasterBus`: ganancia y limitador con techo (por defecto activo a -1 dBFS).
  - `Clip.volume` pasa de número a `AnimatedValue`, con keyframes en tiempo relativo del clip
    como el resto de la animación. Esquema 3; la migración desde el 2 envuelve el número en
    `{"constant": v}`.
- La cadena de una pista se aplica a cada clip de la pista con `StripProcessor`, en este orden:
  ganancia del clip (volumen animado, fundidos y fundidos de transición), ecualizador, compresor,
  fader por la atenuación y balance. Sustituye al `GainProcessor` de la Fase 2. Una fuente mono
  sale siempre en estéreo.
- El maestro es un `MasterProcessor` en los efectos de la composición: ganancia y limitador de
  picos enlazado entre canales, sin anticipación.
- Margen de mezcla de 12 dB: cada clip sale de su cadena 12 dB más bajo y el maestro los devuelve
  antes del limitador. El mezclador de Media3 (`DefaultAudioMixer` dentro de `AudioGraph`) suma
  en el formato de la primera entrada, PCM de 16 bits al decodificar, y recorta la suma antes de
  los procesadores de la composición: medido en el S23, dos tonos de 0,8 en fase salían recortados
  en 1 y luego bajados al techo. `AudioGraphInput` además adapta cada entrada a los canales de la
  primera, por eso la salida estéreo fija.
- La atenuación se decide por la presencia de clips audibles en la pista que la dispara, no por
  su nivel: `DuckingEnvelope` une los tramos y baja la ganancia en dB con una rampa de ataque que
  termina al empezar el tramo y una de liberación que empieza al terminar. Es determinista y se
  calcula sin analizar el audio.
- El DSP (`MixerDsp.kt`) es Kotlin puro sobre float y se prueba en la JVM; los procesadores
  aceptan PCM de 16 bits o float y devuelven la misma codificación. Biquads del "Audio EQ
  Cookbook" de Robert Bristow-Johnson (fórmulas públicas, implementación propia).
- Panel Mezclador en el editor (sin clip seleccionado): un canal por pista con sonido y el
  maestro. El volumen del clip tiene barra de keyframes en el panel Volumen.

## Consecuencias

- El estado del compresor se reinicia en cada clip y en cada búsqueda: en un corte entre clips
  de la misma pista el detector arranca de cero. Con los tiempos de ataque habituales no se oye.
- Hasta cuatro pistas a escala completa suman sin recortar. El margen cuesta 12 dB de resolución
  en la mezcla de 16 bits: quedan unos 84 dB de rango útil.
- El limitador sin anticipación no añade latencia (no desplaza el audio respecto del video), a
  costa de algo de distorsión en transitorios que superan mucho el techo.
- La atenuación por presencia baja la música durante todo el clip de voz, aunque haya silencios
  dentro. Una versión por nivel necesitaría analizar el audio de la voz antes de compilar.
- No hay medidores de nivel en tiempo real.
