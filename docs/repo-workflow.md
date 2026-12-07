# Flujo del repositorio

Adaptado del flujo de los demás repositorios del autor para una aplicación Android.

## Gitflow

`main` contiene lo publicado y `develop` lo integrado pendiente de publicar. Todo cambio nace
desde la rama permanente actualizada y entra por pull request.

| Origen | Destino | Integración | Borrar origen |
|---|---|---|---|
| `feature/`, `fix/`, `poc/`, `agent/` | `develop` | squash | sí |
| `hotfix/` | `main` | squash | no |
| `main` tras hotfix | `develop` | merge commit | no aplica |
| `develop` | `main` | merge commit | nunca |

Antes de ramificar: `git fetch --prune`, `git checkout develop` y `git pull --ff-only`. Una
rama desechable solo se elimina cuando su contenido está en `develop`.

Las ramas `poc/` contienen pruebas de concepto de la Fase 0. Su resultado se documenta en
`docs/RESEARCH.md` aunque el código no se integre.

## Commits y pull requests

Los commits usan Conventional Commits en español:

```text
<tipo>(<alcance>): <descripción imperativa>
```

Tipos: `feat`, `fix`, `refactor`, `perf`, `test`, `docs`, `build`, `ci`, `chore` y `revert`.
La primera línea usa minúsculas, no termina en punto y no supera 72 caracteres. No se agregan
trailers ni atribuciones de asistentes.

Alcances habituales: `app`, `core`, `model`, `timeline`, `playback`, `rendering`, `audio`,
`export`, `inference`, `native`, `editor`, `ui`, `build`, `docs`, `repo`.

Commits pequeños: un commit por bloque que compila y pasa pruebas.

Un pull request explica qué cambia, por qué, archivos afectados, pruebas ejecutadas (con el
dispositivo o emulador usado) y dependencias, modelos o permisos tocados. Antes de integrarlo:

1. la rama no tiene conflictos con el destino
2. `.\gradlew.bat build` pasa
3. si toca `engine/`, rendering o export, las pruebas instrumentadas pasan y los cuadros
   exportados se validan automáticamente
4. si agrega o actualiza una dependencia, modelo o `.so`, `docs/LICENSES.md` está al día y la
   alineación de 16 KB está verificada
5. el manifiesto fusionado de release no contiene `android.permission.INTERNET`
6. no incluye `local.properties`, keystores, cachés, temporales, medios de prueba no libres,
   modelos descargados ni credenciales
7. la documentación, `docs/FEATURE_MATRIX.md` y `docs/PROGRESS.md` reflejan el cambio
8. usa el modo de integración de la tabla anterior

## Versiones

- La versión de la app sigue SemVer. `versionName` y `versionCode` viven en un único lugar:
  `gradle/libs.versions.toml` (o el convention plugin que lo lea).
- Se incrementa en la rama que integra `develop` en `main` (o en el `hotfix/`), nunca en ramas
  de feature.
- Cada integración en `main` se etiqueta como `vX.Y.Z` y se anota en `CHANGELOG.md`.
- Cambiar un modelo de IA o una biblioteca nativa se anota en el PR y en el changelog.

## Archivos y salidas

- texto UTF-8 sin BOM
- LF por defecto y en `.sh` y `gradlew`; CRLF en `.ps1`, `.bat` y `.cmd`
- temporales fuera del repositorio
- no versionar `build/`, `.gradle/`, `.idea/` (salvo estilos de código compartidos),
  `local.properties`, `*.keystore`, `*.jks`, `.claude/settings.local.json`, modelos
  descargados, secretos ni entornos
- un único archivo vigente por asunto; no usar sufijos `copia`, `nuevo`, `final`, `v2`
