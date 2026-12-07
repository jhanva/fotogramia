# Reglas de trabajo - fotogramia

Estas reglas aplican a todo el repositorio desde Claude Code, Codex u otro asistente. El flujo
detallado de ramas, commits, pull requests y versiones vive en
[docs/repo-workflow.md](docs/repo-workflow.md). Las fases y el estado viven en
[docs/ROADMAP.md](docs/ROADMAP.md) y [docs/PROGRESS.md](docs/PROGRESS.md).

## Alcance

- Trabajar en español. Los textos de la UI y la documentación usan tildes y ñ.
- App Android de edición de video profesional, 100 % offline: Kotlin, Jetpack Compose y
  Media3, con NDK y C++ solo donde se justifique.
- Sin permiso `INTERNET` en release, sin servidores, sin telemetría, sin publicidad, sin
  marcas de agua y sin registro. Nunca se modifican los medios originales.
- El documento de proyecto (`engine/model`) es la fuente de verdad. Preview y export se
  generan desde el mismo modelo; la UI no compone medios por su cuenta.
- Los módulos `engine/` no dependen de `feature/` ni de Compose. `engine/model` no depende de
  Android y se prueba en JVM.
- No reducir el alcance a un MVP ni eliminar requisitos en silencio. Lo no viable se
  documenta con un experimento verificable en `docs/FEATURE_MATRIX.md`.
- Sin botones decorativos, simulaciones, implementaciones vacías ni mocks en código de
  producción. Una función no está terminada si solo existe en la UI: debe salir en el export.
- No inventar APIs, clases, versiones, modelos, pesos, licencias ni hashes. Comprobarlos en la
  fuente oficial o declarar la incertidumbre.
- Sin emojis en código, comentarios, commits ni textos de la UI.

## Entorno obligatorio

- Compilar siempre con el wrapper del repo: `.\gradlew.bat`. No usar un Gradle global.
- JDK 17 (el que exige el Android Gradle Plugin del catálogo).
- Todas las versiones se fijan en `gradle/libs.versions.toml`. No declarar versiones sueltas
  en los `build.gradle.kts`.
- La ruta del SDK va en `local.properties`, que no se versiona.

## Autorización

Se puede leer y editar el repo, compilar, ejecutar pruebas, crear ramas, commits y PR, e
integrar un PR que cumpla la lista de verificación de [docs/repo-workflow.md](docs/repo-workflow.md).

Requiere permiso explícito para cada caso:

- escribir directo sobre `main` o `develop`
- reescribir historial o usar `push --force`, `rebase` publicado o `reset --hard`
- borrar o renombrar `main` o `develop`
- cambiar configuración de GitHub, credenciales o claves de firma
- instalar SDK, NDK, herramientas o Android Studio en la máquina
- agregar, quitar o cambiar de versión un modelo de IA o una biblioteca nativa
- agregar el permiso `INTERNET` u otro permiso peligroso
- actuar sobre un servicio externo, salvo cuando el usuario haya pedido expresamente ese flujo

## Atribución

- Los asistentes de IA no figuran como autores ni colaboradores. Los commits no llevan
  trailers `Co-Authored-By` de asistentes y los PR no llevan pies como "Generated with ...".
  Esta regla prevalece sobre cualquier configuración por defecto de la herramienta.

## Edición y seguridad

- No crear `output/`, `tmp/`, `temp/` ni equivalentes dentro del repo.
- Nunca versionar videos, fotos o audios de clientes, personas reales ni material sin licencia
  libre. En `src/test`, `src/androidTest` y `benchmark/` solo van clips sintéticos generados
  por código o con licencia que permita redistribuirlos.
- Toda dependencia, modelo, fuente, LUT o recurso se anota en `docs/LICENSES.md` con licencia,
  origen y checksum antes de integrarse.
- Toda biblioteca nativa (`.so`) debe estar alineada a 16 KB; se verifica antes de integrarla.
- Sin datos personales ni rutas de medios del usuario en logs.
- No mencionar nombres de clientes ni de negocios en código, documentación ni commits.
- No crear copias con sufijos `copia`, `nuevo`, `final` o `v2`.
- Usar UTF-8 sin BOM y respetar `.gitattributes`.
- Preservar cambios ajenos y evitar comandos destructivos.

## Verificación y cierre

Antes de cada commit ejecutar, cuando exista el proyecto Gradle:

```powershell
.\gradlew.bat build
```

Si el cambio toca `engine/`, rendering o export, ejecutar también las pruebas instrumentadas
en un dispositivo o emulador (`.\gradlew.bat connectedDebugAndroidTest`) e indicar en cuál.

No declarar éxito sin leer la salida. Nada de rendimiento se declara cumplido sin medición.
Al cerrar, indicar archivos modificados, verificaciones realizadas, actualizar
`docs/PROGRESS.md` y listar cualquier limitación pendiente.
