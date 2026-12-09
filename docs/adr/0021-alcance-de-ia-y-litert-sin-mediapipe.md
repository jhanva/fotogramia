# ADR-0021: Alcance de la IA local y LiteRT sin MediaPipe Tasks

Estado: Aceptada. Fecha: 2026-12-09. Fase 4. Modifica ADR-0009.

## Contexto

La Fase 4 listaba gestor de modelos, transcripción con karaoke, segmentación, detección facial y
reencuadre, silencios, escenas, BPM, cortes por reglas, estabilización y, con benchmark favorable,
superresolución, interpolación e inpainting. Antes de autorizar modelos se decidió qué funciones
hacen falta.

ADR-0009 eligió MediaPipe Tasks y LiteRT para visión. Al revisar las dependencias de
`com.google.mediapipe:tasks-vision:1.3.0` se encontró que `tasks-core` depende de
`com.google.android.datatransport:transport-backend-cct:3.1.0`, cuyo manifiesto declara
`android.permission.INTERNET` y `ACCESS_NETWORK_STATE` para enviar registros de uso. Eso
contradice ADR-0008. Además su biblioteca nativa pesa 16,6 MB por ABI (arm64-v8a).

## Decisión

Alcance de la Fase 4:

- Gestor de modelos con validación por SHA-256 e importación desde archivo.
- Subtítulos automáticos con whisper.cpp, exportables a SRT y VTT, con Silero VAD para no
  transcribir música ni silencios.
- Subtítulos karaoke, palabra por palabra.
- Quitar o cambiar el fondo con segmentación de personas.
- Reencuadre por caras al cambiar de formato.
- Superresolución x4 con Real-ESRGAN, solo si la medición en el S23 Ultra da tiempos aceptables.

Fuera de alcance: quitar silencios, detección de BPM, detección de escenas, cortes por reglas,
estabilización, interpolación e inpainting.

Runtime de visión: LiteRT 1.4.2 (`com.google.ai.edge.litert:litert` y `litert-gpu`, Apache 2.0)
directamente, sin MediaPipe Tasks. Ninguno de los dos tiene dependencias ni declara permisos, y
sus bibliotecas nativas ya vienen alineadas a 16 KB (4,3 y 2,5 MB en arm64-v8a). Se descartó
LiteRT 2.x: desde la 2.1.0, `litert-api` arrastra `com.google.android.play:ai-delivery`, con
licencia propietaria de Play Core, Play Services y un servicio en primer plano.
Los modelos de MediaPipe (`.tflite`) se ejecutan igual; el preprocesado (redimensionar y
normalizar) y el posprocesado (máscara del segmentador, decodificación de anclas y supresión de
no máximos de BlazeFace) son código propio con pruebas JVM.

Voz: whisper.cpp v1.9.6 compilado con el NDK, como fija ADR-0009.

Modelos autorizados y sus hashes: `docs/AI_MODELS.md`.

## Consecuencias

- El manifiesto de release sigue sin `INTERNET`; la prueba de build del manifiesto lo vigila.
- Más código propio para BlazeFace a cambio de unos 11 MB menos y sin telemetría.
- Peso estimado de la app en arm64 con todos los modelos incluidos: unos 80 MB (59,7 MB solo
  whisper base). whisper small (190 MB) solo se importa desde archivo.
- Las funciones descartadas se retiran de la hoja de ruta y de la matriz de funciones; volver a
  incluirlas requiere una decisión nueva.
