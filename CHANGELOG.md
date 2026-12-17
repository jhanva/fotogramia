# Cambios

## 0.8.1 - 2026-12-16

Rendimiento integral (#47), sin cambios de funciones ni de formato. Verificado en un Galaxy S23
Ultra con pruebas instrumentadas de `core:media`, `engine:ai` y `engine:playback`; `gradlew build`
correcto.

- Segmentación de personas: la entrada y la máscara se convierten en bloque; resultado idéntico.
- Miniaturas: las peticiones simultáneas del mismo cuadro comparten una decodificación y las
  imágenes se guardan a la altura pedida, con menos memoria.
- Vista previa: un proyecto sin cambios visibles o audibles (renombrar, bloquear una pista,
  importar un medio sin usarlo, comandos sin efecto) ya no recompila ni recarga el reproductor.
- Los proyectos de la 0.8.0 se abren igual.

## 0.8.0 - 2026-12-16

Filtros de un toque (#42), curva de volumen en la línea de tiempo (#43) y limpieza de código muerto
(#44). Verificado en un Galaxy S23 Ultra con medios sintéticos: export 69 de 69 (el filtro y la
curva de volumen medidos en el archivo exportado), editor 19 de 19 y pantalla de export 11 de 11;
`gradlew build` correcto.

- Filtros de un toque: pestaña Filtros en el panel Efectos con diez filtros (Natural, Vivo, Cálido,
  Frío, Atardecer, Vintage, Desvaído, Película, Noir y Plata) y miniaturas del clip con cada uno.
  Intensidad de 0 a 100 % animable con keyframes, mantener pulsado para ver el original, Aplicar a
  todos, Ajustar (convierte el filtro en efectos sueltos) y Quitar.
- Curva de volumen: el botón Curva de los clips con sonido amplía el clip en la línea de tiempo y
  muestra la línea de volumen en dB. Un toque añade un punto, arrastrarlo cambia volumen y tiempo,
  dos toques lo quitan y las asas de las esquinas cambian los fundidos.
- Limpieza de código muerto sin cambios de comportamiento.
- El formato de los proyectos no cambia: los de la 0.7.0 se abren igual.

## 0.7.0 - 2026-12-14

Separar el audio de un video (#38). Verificado en un Galaxy S23 Ultra con medios sintéticos:
export 63 de 63 (el sonido separado medido en el archivo exportado) y editor 18 de 18 sin píxeles
distintos; `gradlew build` correcto.

- Separar audio: el video queda mudo y su sonido pasa a una pista de audio en el mismo instante,
  con su velocidad, reversa, volumen y fundidos. Video y audio se editan, mueven y borran por
  separado.
- El audio separado queda anclado a su video: lo sigue al borrar, insertar, reordenar o recortar
  clips de la pista principal. Si se mueve a mano conserva el desfase, que se ve en la línea de
  tiempo, y Resincronizar lo quita.
- Quitar audio: silencia un clip de video con un toque; otro toque devuelve el sonido.
- El botón Audio también acepta videos y agrega solo su sonido.
- Los proyectos pasan al formato 4. Los anteriores se abren sin cambios, pero las versiones
  anteriores de la app no abren los proyectos guardados con esta.

## 0.6.0 - 2026-12-13

Fase 6: experiencia de usuario, sin funciones nuevas. Verificado en un Galaxy S23 Ultra con medios
sintéticos bloque por bloque: pruebas de editor, inicio y export (capturas, accesibilidad y
deslizadores) sin fallos ni píxeles distintos, `gradlew build` correcto y arrastre de la línea de
tiempo sin pérdida de rendimiento frente a la 0.5.0.

- Fuente Inter 4.1 (SIL OFL 1.1) en toda la interfaz, con cifras tabulares para que los tiempos no
  se muevan al reproducir; escala tipográfica completa y esquinas más redondeadas.
- Movimiento con muelles: los paneles y barras del editor suben al abrirse y las pantallas se
  deslizan al navegar.
- Vibraciones con significado: al aplicar un panel o una transición, al pasar un deslizador por su
  valor neutro y al terminar o fallar una exportación.
- Inicio más limpio: un toque en un formato crea el proyecto, los recientes se ven en tarjetas con
  portada y fecha relativa, y el estado vacío explica cómo empezar.
- Nueva pantalla de Ajustes con Modelos de IA, Capacidades del dispositivo (con un resumen de lo que
  exporta el teléfono), Licencias y versión.
- Export más claro: formatos rápidos en tarjetas, el resultado en una línea, los ajustes técnicos
  plegados, progreso ondulado y, si algo falla, una explicación y un reintento con ajustes
  compatibles.
- Editor con cromo más limpio: lectura del formato junto a Exportar, fila de reproducción con el
  tiempo grande y deshacer y rehacer agrupados, y un divisor para ampliar la línea de tiempo cuando
  hay muchas pistas.
- Línea de tiempo más precisa: asas más fáciles de tocar, encaje magnético con vibración, duración
  visible al recortar, clips que se levantan al moverlos y marcas por cuadro con zoom profundo.
- Barras con orden fijo y la etiqueta del clip seleccionado; categorías de los paneles como botones
  unidos; deslizadores con arrastre relativo, pasos finos y doble toque para restablecer; los paneles
  ya no achican la vista previa.
- Una pista breve la primera vez que se abre el editor y una hoja "Qué cambió" tras actualizar.

## 0.5.0 - 2026-12-11

Fase 5: producción. Verificado en un Galaxy S23 Ultra con medios sintéticos: suite instrumentada
completa sin fallos (115 pruebas en 8 módulos), regresión visual sin píxeles distintos y
`gradlew build` correcto.

- Pantalla Licencias de terceros (desde Capacidades del dispositivo) con los avisos y textos de licencia de los componentes incluidos.
- Firma de publicación configurable por variables de entorno; AAB de publicación.
- Paleta completa en el tema: diálogos, menús y chips elegidos ya no usan los grises violáceos de Material, sino los de la app y un ámbar oscuro.
- Accesibilidad: áreas táctiles de 48 dp en chips y pestañas del editor, formatos de proyecto nuevo que pasan de línea y contraste AA verificado.
- Vista previa fluida (30 cuadros/s) con recorte de persona; perfil de referencia para un arranque más rápido.
- Icono de la app con el logo: icono adaptable vectorial y versión monocroma para iconos temáticos.
- Proyectos dañados visibles en la lista para eliminarlos; importación y LUT resistentes a archivos malformados; aviso de medios faltantes al exportar.
- Exportar solo el audio (M4A), formatos rápidos de export para publicar y lienzo de tamaño libre.
- Dependencia nueva en la app: `androidx.profileinstaller` 1.4.1 (Apache 2.0); solo para pruebas,
  benchmark 1.5.0, uiautomator 2.4.1 y las pruebas de UI de Compose. Sin cambios de modelos de IA
  ni de bibliotecas nativas.
- Limitaciones: firma con la clave de depuración hasta que exista la de subida; 16 KB comprobado
  en los binarios, no en un dispositivo con páginas de 16 KB.

## 0.4.0 - 2026-12-09

Fase 4: IA local, sin conexión y sin permiso de red. Verificado en un Galaxy S23 Ultra con medios
sintéticos: suite instrumentada completa sin fallos.

- El código pasa a distribuirse bajo la licencia Apache 2.0 (`LICENSE` y `NOTICE`).
- Fase 4, IA local sin conexión (ADR-0021 y ADR-0022):
  - Pantalla de modelos con versión, tamaño, licencia y verificación SHA-256; whisper small se
    importa desde un archivo.
  - Subtítulos automáticos con whisper.cpp y Silero VAD, en una pista de texto editable, y
    exportación a SRT y VTT.
  - Subtítulos karaoke que resaltan cada palabra, o el texto ya dicho, en vista previa y export.
  - Quitar o desenfocar el fondo detrás de una persona, cuadro a cuadro.
  - Reencuadre vertical 9:16 que sigue la cara con un movimiento suavizado.
  - Mejora de resolución x4 de imágenes pequeñas con Real-ESRGAN.
- Dependencias nuevas: whisper.cpp v1.9.6 (MIT) y LiteRT 1.4.2 con `litert-gpu` (Apache 2.0).
  Modelos incluidos: whisper base q5_1, Silero VAD 6.2.0, selfie_segmenter cuadrado y
  horizontal, blaze_face_full_range y Real-ESRGAN x4v3 (`docs/AI_MODELS.md`).
- Limitaciones: el recorte de persona va a 10 a 25 cuadros por segundo en la vista previa; la
  superresolución solo se aplica a imágenes.

## 0.3.0 - 2026-12-08

Primera versión publicada en `main`. Reúne las fases 0 a 3: el motor y las pruebas de concepto,
el editor mínimo, la composición multipista y la animación y el acabado. Todo funciona sin
conexión y sin permiso de red. Verificado en un Galaxy S23 Ultra con medios sintéticos: 59
pruebas instrumentadas que exportan video y comprueban sus cuadros y su audio.

### Fase 0: motor base

- Modelo de proyecto propio, comandos reversibles y compilador a una `Composition` de Media3
  (ADR-0001 a ADR-0003).
- Pruebas de concepto en el dispositivo: transición con solapamiento real, keyframes en un efecto
  propio, export 4K60 HEVC por hardware y detección de códecs.

### Fase 1: editor mínimo

- Proyectos con guardado atómico y respaldo, importación con el selector de fotos, timeline de
  una pista con recortar, dividir, unir, borrar y duplicar, deshacer y rehacer.
- Export 1080p a la galería con progreso, cancelación, servicio en primer plano, control de
  espacio y compartir.

### Fase 2: multipista y composición

- Capas de video e imagen, texto con estilos y pistas de audio; transformaciones, pantalla
  dividida, seis formatos de lienzo y fondos de color, degradado o desenfocado.
- Catálogo de 21 transiciones, máscaras geométricas y claves de croma y luma.

### Fase 3: animación y acabado

- Velocidad constante y con rampas, congelar cuadro y reversa (ADR-0015).
- Keyframes con editor de curvas para la transformación, los efectos y el volumen (ADR-0016).
- Catálogo de 16 efectos con manifiestos, LUT .cube y modos de fusión en imágenes (ADR-0017).
- Mezclador por pista con ecualizador, compresor, balance y atenuación automática, y maestro con
  limitador (ADR-0018).
- Animaciones de texto de entrada, salida y bucle, plantillas de estilo y plantillas de proyecto
  sin medios (ADR-0019).
- Export de 720p a 4K según el codificador, calidad Normal o Alta, y HDR conservado en HEVC de
  10 bits o convertido a SDR (ADR-0020).

### Limitaciones conocidas

- Los modos de fusión solo se aplican a imágenes; en capas de video Media3 1.11.1 no lo permite.
- Conservar HDR solo sirve para montajes de un carril de videos HDR sin texto, capas,
  transiciones ni efectos de color.
- Los parámetros de máscara y clave no se animan; no hay medidores de nivel ni detección de BPM.
- Con la reproducción en pausa, al abrir o cerrar un panel el visor puede mostrar un cuadro con
  el tamaño anterior hasta mover el cabezal.

Modelos y bibliotecas nativas: ninguno.
