# ADR-0012: Historial por instantáneas inmutables

Estado: Aceptada. Fecha: 2026-12-07. Sustituye la parte de "aplicación e inversión" de ADR-0003.

## Contexto

ADR-0003 proponía que cada comando supiera invertirse. Con un documento de proyecto inmutable,
escribir y probar la inversa de cada comando duplica el trabajo y es una fuente de errores
(por ejemplo, el recorte que elimina una transición tendría que restaurarla al deshacer).

## Decisión

Cada edición es un `EditCommand` con nombre y una función pura `apply(project)`. `EditHistory`
guarda la instantánea anterior a cada comando; deshacer y rehacer intercambian instantáneas.
Las instantáneas comparten la estructura no modificada, así que el coste por paso es pequeño.
El historial se limita a 200 pasos. La pista principal es magnética: tras cada comando
`MainTrack.relayout` recalcula posiciones y descarta transiciones que ya no caben.

## Consecuencias

Deshacer es exacto por construcción (se prueba que dividir y unir devuelve el proyecto
original). Ninguna pantalla modifica el documento sin pasar por un comando, como pedía ADR-0003.
