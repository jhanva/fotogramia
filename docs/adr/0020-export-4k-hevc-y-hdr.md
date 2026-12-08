# ADR-0020: Export 4K, HEVC y HDR

Estado: Aceptada. Fecha: 2026-12-08. Bloque F de la Fase 3.

## Contexto

Hasta ahora el export salía siempre al tamaño del lienzo (1080p en los formatos predefinidos),
con la tasa de bits que eligiera el codificador y sin decidir qué hacer con los videos HDR: Media3
usa por defecto `HDR_MODE_KEEP_HDR`. La Fase 3 pide export 4K, HEVC y HDR según las capacidades
del dispositivo.

## Decisión

- `ExportSettings` gana el lado corto de salida (720, 1080, 1440 o 2160, además del lienzo si es
  un formato propio), la calidad (Normal o Alta) y `keepHdr`.
- Resolución: el export compila el proyecto con el lienzo al tamaño de salida. Todo el modelo es
  relativo al lienzo (posiciones, tamaño del texto, desenfoque, máscaras), así que el texto y los
  efectos se dibujan a la resolución final en lugar de escalarse al terminar.
- Tasa de bits: 0,1 bits por píxel y cuadro en Normal y 0,2 en Alta para H.264, y el 60 % para
  HEVC, pedida con `DefaultEncoderFactory` y `VideoEncoderSettings` con alternativa activada. La
  estimación de espacio usa esa tasa con un 25 % de margen.
- Capacidades: solo se ofrecen las resoluciones que algún codificador del códec admite con
  `MediaCodecInfo.VideoCapabilities.areSizeAndRateSupported` a la frecuencia del lienzo, en
  cualquier orientación.
- HDR: los medios HDR se detectan al abrir el export leyendo `KEY_COLOR_TRANSFER` (HLG o PQ) con
  `MediaExtractor`, sin cambiar el esquema. Sin marcar "Conservar HDR" se usa
  `HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL`; marcado, `HDR_MODE_KEEP_HDR` con HEVC y un
  codificador con `FEATURE_HdrEditing` (en el S23, `c2.qti.hevc.encoder.hdr`).
- `HdrPolicy` decide si un proyecto puede conservar HDR. Medido en el S23 con un clip HLG
  sintético de 10 bits:
  - varias secuencias de video (capas, transiciones, fondo desenfocado): Media3 rellena los huecos
    con cuadros SDR y en modo HDR lanza una excepción en otro hilo que cierra el proceso;
  - texto e imágenes SDR: el export falla;
  - efectos de color, LUT, claves y fondos de color: funcionan, pero se definen sobre valores SDR
    y darían otro resultado que la vista previa, así que también se excluyen;
  - cortes, recortes, transformaciones, opacidad, velocidad y máscaras geométricas: se conservan.
  La pantalla de export explica el motivo y el motor vuelve a comprobarlo antes de empezar, para
  que un caso no compatible nunca llegue a Media3.

## Consecuencias

- 4K solo aparece donde el codificador lo admite; en el S23, H.264 y HEVC por hardware hasta
  4K60.
- Los videos HDR se convierten a SDR por defecto, de forma explícita, en lugar de depender del
  comportamiento por defecto de Media3 con cada codificador.
- Conservar HDR es para montajes sencillos de videos HDR: en cuanto hay texto, capas o
  transiciones, el export sale en SDR.
- La vista previa sigue el comportamiento por defecto de Media3 con medios HDR.
- La frecuencia de salida es siempre la del lienzo.
