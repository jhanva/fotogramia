# ADR-0011: Build, inyección de dependencias y concurrencia

Estado: Aceptada. Fecha: 2026-12-07.

## Contexto

Se requieren versiones fijadas y centralizadas y un proyecto modular mantenible.

## Decisión

Gradle Kotlin DSL con convention plugins en `build-logic/` y catálogo `gradle/libs.versions.toml`. Hilt para inyección, Coroutines y Flow para asincronía.

## Consecuencias

Ninguna versión se declara fuera del catálogo.
