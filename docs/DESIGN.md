# Dirección de diseño

Patrones de interfaz adoptados a partir de referencias de editores móviles revisadas el
2026-12-07 (maquetas de terceros). Las imágenes no se versionan: el repositorio es público y su
licencia es desconocida. Se toman patrones de uso, no marcas, logotipos ni composiciones
concretas. La identidad propia se mantiene: fondo casi negro y acento ámbar (`Tokens.kt`).

## Principios

- Oscuro y sobrio: el contenido del video es el único color fuerte. El acento ámbar marca solo
  lo activo (herramienta elegida, clip seleccionado, botón principal, tiempo actual).
- Una acción principal por pantalla, con botón relleno: "Nuevo proyecto", "Exportar", "Listo".
- Iconos con etiqueta debajo en las barras de herramientas; nunca iconos solos para acciones
  de edición.
- Paneles inferiores para editar: el visor y la timeline siguen visibles mientras se ajusta.
  Cancelar (X) a la izquierda y confirmar a la derecha.

## Pantalla de proyectos

- Arriba, accesos de inicio por formato como tarjetas: 9:16, 16:9, 1:1, 4:5 (y más en "Otros").
  Sustituyen al diálogo con chips como primer paso.
- Lista de recientes con miniatura real (primer cuadro), nombre, resolución, fps, duración y
  menú de tres puntos.
- Botón "Nuevo proyecto" ancho y fijo abajo.

## Editor

- Cabecera: atrás, nombre del proyecto con chips de resolución y fps, deshacer y rehacer,
  botón "Exportar" relleno.
- Visor con controles flotantes discretos (pantalla completa, silencio).
- Fila de transporte: reproducir, tiempo "actual / total" con el actual destacado.
- Timeline:
  - regla con marcas y etiquetas de tiempo;
  - cabezal fijo al centro con una píldora que muestra el tiempo exacto mientras se arrastra;
  - pista principal como tira de miniaturas; el clip seleccionado lleva marco ámbar y asas
    laterales con flechas;
  - marcador de transición entre clips, que abre el panel de transiciones al tocarlo;
  - columna izquierda con el icono de cada tipo de pista (video, texto, audio, efecto);
  - pistas por color de tipo, como píldoras con icono y nombre; el audio con forma de onda;
  - botón "+" al final de la pista principal para añadir medios.
- Barra inferior desplazable y contextual: sin selección muestra herramientas generales
  (añadir, texto, audio, efectos); con un clip seleccionado muestra las del clip (dividir,
  velocidad, volumen, borrar, duplicar).

## Paneles

- Transiciones: pestañas por categoría, cuadrícula de miniaturas animadas con nombre, "Ninguna"
  primero, deslizador de duración con el valor visible, "Aplicar a todos".
- Texto: campo de edición en línea, fila de fuentes con muestra "Aa", tamaños rápidos, selector
  de color, pestañas Estilo, Efectos y Animación.
- Subtítulos: lista por segmentos con palabras como fichas editables, ajustes preestablecidos de
  estilo con muestra, color de la palabra activa y de su fondo.
- Ajustes con valor: etiqueta, valor numérico a la derecha y deslizador ámbar.

## Asignación por fase

| Patrón | Fase |
|---|---|
| Miniaturas reales en proyectos, tarjetas de formato, píldora de tiempo en el cabezal, asas con flechas, botón "+" en la pista | 1 (hecho) |
| Cabecera con chips, fila de transporte, controles flotantes y pantalla completa, columna de pista, barra contextual | 1 (hecho) |
| Panel de transiciones con vista previa animada, duración y "Aplicar a todos" | 1 (hecho) |
| Pistas de texto y audio con forma de onda en la columna de tipos | 2 (hecho) |
| Categorías de transiciones (cuando el catálogo pase de dos tipos) | 2 |
| Panel de texto con estilos (muestra de cada fuente en su chip) | 2 (hecho) |
| Animación de texto | 3 |
| Subtítulos por palabras y estilos de palabra activa | 4 |
