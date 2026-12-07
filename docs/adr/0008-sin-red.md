# ADR-0008: Sin acceso a red

Estado: Aceptada. Fecha: 2026-12-07.

## Contexto

El producto es 100 % offline y nada debe salir del dispositivo.

## Decisión

El manifiesto de release no declara `android.permission.INTERNET`; una prueba de build verifica el manifiesto fusionado. Los modelos se incluyen en la app o se importan desde archivo y se validan por SHA-256.

## Consecuencias

Una dependencia que declare INTERNET debe excluir el permiso con `tools:node="remove"` y justificarse.
