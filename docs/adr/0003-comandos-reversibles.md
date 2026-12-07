# ADR-0003: Comandos reversibles e historial

Estado: Sustituida en parte por ADR-0012 (historial por instantáneas). Fecha: 2026-12-07.

## Contexto

Se requieren undo/redo, historial restaurable y recuperación tras cierres.

## Decisión

Cada edición es un comando con aplicación e inversión sobre estado inmutable. El historial y un diario de comandos se persisten para recuperación.

## Consecuencias

Ninguna pantalla modifica el documento sin pasar por un comando.
