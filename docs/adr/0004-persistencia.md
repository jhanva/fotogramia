# ADR-0004: Persistencia en archivos con índice en Room

Estado: Aceptada. Fecha: 2026-12-07.

## Contexto

Un fallo al guardar no puede corromper el proyecto y los proyectos se deben poder exportar e importar.

## Decisión

Cada proyecto es una carpeta en el almacenamiento interno de la app con `project.json` escrito de forma atómica (archivo temporal, sincronización a disco y renombrado). Room indexa proyectos, miniaturas y caché de medios. DataStore guarda preferencias. Los medios se referencian por URI con permiso persistente y huella para relocalizarlos.

## Consecuencias

Room es reconstruible desde los archivos; la fuente de verdad son los `project.json`.

## Estado (Fase 1)

Room todavía no se usa. La lista de proyectos se obtiene recorriendo las carpetas y leyendo cada
`project.json`, lo que basta para decenas de proyectos. Se incorporará cuando haga falta indexar
miniaturas y la caché de medios, o cuando la lista deje de ser instantánea. El historial de
deshacer vive en memoria y no se guarda entre sesiones.
