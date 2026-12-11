# Publicación

Cómo se generan y comprueban el APK y el AAB de publicación (Fase 5, bloque F).

## Firma

La versión de publicación se firma con la clave de subida si existen estas variables de entorno;
si no, con la clave de depuración, como hasta ahora:

| Variable | Contenido |
|---|---|
| `FOTOGRAMIA_KEYSTORE` | Ruta absoluta del keystore |
| `FOTOGRAMIA_KEYSTORE_PASSWORD` | Contraseña del keystore |
| `FOTOGRAMIA_KEY_ALIAS` | Alias de la clave |
| `FOTOGRAMIA_KEY_PASSWORD` | Contraseña de la clave |

El keystore y las contraseñas nunca se guardan en el repositorio, en `gradle.properties` ni en
`local.properties`. Decisión del 2026-12-11: la clave de subida queda para después; hoy se firma
con la de depuración. Ambos caminos se comprobaron con un keystore desechable: con las variables,
`apksigner` y `jarsigner` muestran su certificado; sin ellas, el de depuración.

## Generar

```powershell
.\gradlew.bat :app:bundleRelease :app:assembleRelease
```

- AAB: `app/build/outputs/bundle/release/app-release.aab` (84 MB el 2026-12-11).
- APK: `app/build/outputs/apk/release/app-release.apk` (90 MB), con el perfil de referencia.
- Ambas tareas dependen de la comprobación de permisos del manifiesto: fallan si aparece
  `INTERNET` o un permiso de red.

## Comprobar antes de publicar

1. Firma: `apksigner verify --print-certs` sobre el APK y `jarsigner -verify -certs` sobre el AAB.
2. Alineación de 16 KB (ver tabla en [LICENSES.md](LICENSES.md)):
   - `zipalign -c -P 16 -v 4 app-release.apk` debe terminar en "Verification successful".
   - `llvm-readelf -lW` (NDK) sobre cada `lib/*/*.so`: todos los segmentos LOAD con
     alineación `0x4000`.
3. Licencias: si cambió alguna dependencia, repetir la auditoría de [LICENSES.md](LICENSES.md) y
   actualizar `app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt` (lo comprueba
   `ThirdPartyNoticesTest`).
4. Pruebas: `.\gradlew.bat build` y las conectadas de [TESTING.md](TESTING.md) en el S23 Ultra.
5. Versión: `app-versionCode` y `app-versionName` en `gradle/libs.versions.toml`; el flujo de ramas
   y etiquetas está en [repo-workflow.md](repo-workflow.md).

## Límites conocidos

- Solo se verifica en el S23 Ultra, que usa páginas de 4 KB: la alineación de 16 KB está
  comprobada en los binarios, no ejecutando en un dispositivo con páginas de 16 KB.
- La app no sale a ninguna tienda todavía; el AAB queda listo para cuando exista la clave.
