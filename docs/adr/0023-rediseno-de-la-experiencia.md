# ADR-0023: Rediseño de la experiencia de usuario

Estado: Aceptada. Fecha: 2026-12-12. Fase 6.

## Contexto

Tras la Fase 5 la app cubre sus funciones, pero su interfaz se percibe poco moderna: fuente del
sistema sin jerarquía, botones con contorno, paneles hechos de filas de botones de texto, un
export que muestra siete grupos de opciones a la vez, pantallas técnicas (modelos y capacidades)
enlazadas desde el inicio y ningún movimiento ni háptica.

Se estudiaron los editores móviles actuales. Conclusiones que guían el diseño:

- Todos convergen en la misma disposición vertical; la disposición ya no diferencia.
- Las quejas de los usuarios se concentran en muros de pago, marcas de agua y anuncios al
  exportar, en proyectos perdidos y en herramientas que cambian de sitio entre versiones.
- Se elogian las interfaces que muestran controles solo cuando hacen falta, la fluidez de la
  línea de tiempo y la precisión sin toques accidentales.
- Compose Material3 1.5 ofrece estables los componentes expresivos (grupos de botones, botones
  de alternancia, barras flotantes, progreso ondulado) y el esquema de movimiento con muelles.

## Decisión

Principios:

1. El contenido manda: la vista previa y las miniaturas nunca se tiñen; los controles se pliegan
   o flotan cuando no se usan.
2. Una herramienta no cambia de sitio: el orden de las barras queda fijo tras esta fase.
3. La confianza se diseña: sin candados, insignias ni estética de pago; el export lo dice.
4. Precisión sin dedos finos: elementos finos con áreas táctiles de 48 dp, encaje con háptica y
   zoom para la precisión.
5. Expresivo con significado: muelles, cambios de forma y hápticos solo para cambios de estado.

Identidad:

- Inter (SIL OFL 1.1) como fuente de la interfaz, con cifras tabulares en tiempos, duraciones y
  resoluciones. Se incluye la fuente variable y su licencia en los avisos de terceros.
- El ámbar se reserva para el cabezal, la selección, la acción principal de cada pantalla y el
  progreso. Las superficies tienen roles fijos: base, contenedor y elevada.
- Iconos propios (`FotogramiaIcons`) normalizados a un grosor y una cuadrícula de 24 dp.
- Movimiento con `MaterialTheme.motionScheme` expresivo; hápticos centralizados en un mapa único
  con las constantes de acción de Android (encajar, levantar, confirmar, rechazar) y ninguno en
  el desplazamiento continuo.
- Translucidez solo en controles sobre la vista previa, nunca sobre el video.

Orden fijo de las barras (bloque F):

- General: Añadir, Texto, Audio, Dividir, Capa, Lienzo, Mezclador, IA y Sonido. Las cinco
  primeras caben en 360 dp; el resto queda tras un desvanecido lateral.
- Clip: una etiqueta con el tipo seleccionado (Video, Capa, Texto o Audio) que quita la selección,
  luego las herramientas de edición de ese tipo con la más usada primero, y tras un divisor las de
  gestión: Duplicar, Unir y Borrar. En el texto, Editar y Transformar son de edición y Dividir y
  Exportar pasan a gestión.
- Las categorías de un panel son botones conmutables unidos; las opciones, chips. Una acción
  global ("Aplicar a todos") va junto al check.
- Los deslizadores de parámetros arrastran de forma relativa, dan un paso fino con un toque a un
  lado del pulgar, vuelven al neutro con un doble toque o con la acción "Restablecer" de TalkBack
  y vibran al cruzar el neutro.
- Con un panel abierto, la línea de tiempo se reduce a la pista principal y desplaza el resto;
  la vista previa no cede alto.

Cierre (bloque G):

- Una sola pista de primer uso, en el editor, que se retira al primer uso real o con su X; sin
  recorridos guiados ni pantallas de bienvenida.
- "Qué cambió" solo tras una actualización, una vez por versión de la hoja.
- Lo que la interfaz recuerda vive en `UxMemory` (preferencias locales), nunca en el proyecto.

## Consecuencias

- Todas las capturas de referencia de pantallas se regraban en cada bloque que cambie su aspecto;
  las de export de video no cambian.
- La fase no agrega funciones ni dependencias de código; los recursos que se incluyan tienen
  licencia permisiva y su aviso.
- El rendimiento del scrubbing se mide al cerrar; cualquier efecto que lo degrade se retira.
