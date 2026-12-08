# ADR-0016: Keyframes y editor de curvas

Estado: Aceptada. Fecha: 2026-12-08. Bloque B de la Fase 3.

## Contexto

`AnimatedValue` y sus interpolaciones (lineal, mantener, Bézier, resorte y rebote) existen desde
la Fase 0, y los efectos de transformación y opacidad ya evalúan la curva en cada cuadro. Pero la
UI solo editaba constantes, y los comandos de edición copiaban la transformación sin tener en
cuenta que los keyframes están en tiempo relativo del clip: dividir, recortar el inicio o cambiar
la velocidad movía la animación respecto del contenido.

Además, con el fondo negro por defecto el compilador no añadía el relleno de fondo. El
codificador descarta el alfa sin mezclarlo, así que un clip de la pista principal con opacidad
parcial salía con su color entero: la opacidad animada no se veía.

## Decisión

- Propiedades animables en este bloque: las cinco de la transformación (posición X e Y,
  escala, rotación y opacidad), en clips de video, imagen y texto. El volumen y los parámetros
  de máscara, clave y efectos se animan en los bloques C y D, con la misma base.
- Edición en el cabezal: el botón de keyframe pone o quita un keyframe en las cinco propiedades
  a la vez, con el valor que ya tienen. Si una propiedad está animada, cambiar su valor
  (deslizador o gestos en el visor) crea o actualiza el keyframe del cabezal; si no, cambia la
  constante. Dos keyframes a menos de medio cuadro (16 666 µs) son el mismo. Un keyframe nuevo
  hereda la curva del tramo que parte. Quitar el último deja el valor constante.
- Curvas: cada keyframe guarda la curva del tramo hasta el siguiente. El editor ofrece Lineal,
  Entrada, Salida, Suave, Mantener, Resorte, Rebote y una Bézier propia con dos tiradores (x en
  [0, 1]; y puede pasarse para rebasar el valor y volver).
- Los keyframes siguen al contenido:
  - dividir: la segunda parte recibe la animación corrida la duración de la primera, y los
    keyframes fuera de cada parte se conservan porque siguen dando forma a la curva visible;
  - unir: se exige que la segunda parte sea la primera corrida, como tras dividir;
  - recortar el inicio de la reproducción corre la animación lo que cambia la duración;
  - cambiar la velocidad multiplica los tiempos por la razón de duraciones;
  - congelar pone en el clip de imagen la transformación del instante congelado, sin animación;
  - la reversa no invierte la animación: está en tiempo de clip, no de fuente.
- El fondo sólido se rellena siempre, también el negro por defecto, en vista previa y export.

## Consecuencias

- Sin cambio de esquema: los keyframes ya se serializaban. Un keyframe puede tener tiempo
  negativo o mayor que la duración tras dividir o recortar; la timeline solo dibuja los que caen
  dentro del clip.
- El relleno de fondo cuesta una pasada de GPU más por cuadro con fondo negro.
- `KeyframeCommandsTest` (JVM) y `KeyframeExportTest` (S23) comprueban la edición y que el
  archivo sigue al modelo con curva de entrada, velocidad 2x, división y reversa.
