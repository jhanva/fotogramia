# Pruebas

Todas las pruebas usan datos sintéticos generados en el propio teléfono. Nunca se versionan
fotos, videos ni audios de personas reales.

## Tipos

| Tipo | Dónde | Cómo se ejecuta |
|---|---|---|
| Unitarias (JVM) | `src/test` de cada módulo | `.\gradlew.bat test testDebugUnitTest` |
| Instrumentadas de motor | `engine/*/src/androidTest` | `.\gradlew.bat :engine:export:connectedDebugAndroidTest` |
| UI y accesibilidad | `feature/*/src/androidTest/*AccessibilityTest` | `.\gradlew.bat :feature:editor:connectedDebugAndroidTest` |
| Regresión visual | `*ScreenshotTest` y `ExportGoldenTest` | igual que las anteriores |
| Rendimiento | `:benchmark` | ver [PERFORMANCE.md](PERFORMANCE.md) |

Las pruebas conectadas de `:benchmark` instalan la app real; `gradle.properties` evita que
Gradle la desinstale al terminar, lo que borraría los proyectos del teléfono.

## Regresión visual

Las pruebas `*ScreenshotTest` (proyectos, editor y export) capturan cada pantalla y sus estados
principales; `ExportGoldenTest` exporta un proyecto de muestra (imágenes, viñeta, cortinilla y
texto) y toma cinco cuadros. Cada imagen se compara con su referencia en
`src/androidTest/assets/golden/` del módulo mediante `Golden` (`core/testing`):

- Pantallas: falla si más del 0,1 % de los píxeles difiere en más de 16 en algún canal.
- Export: falla si más del 1 % difiere en más de 24, porque el códec varía algunos valores.
- La barra de estado, la de navegación y franjas de 8 dp a los lados se pintan de negro antes de
  comparar y de grabar: muestran hora, notificaciones y el asa del panel lateral del sistema.
- Las pantallas usan `FotogramiaRoot`, la misma raíz que la actividad.

Las referencias se tomaron en el S23 Ultra (1080×2316, fuente y densidad del sistema por
defecto). En otro teléfono no son comparables.

### Volver a grabar las referencias

Solo tras un cambio visual intencionado, revisando después cada imagen nueva:

```powershell
.\gradlew.bat :feature:editor:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.goldenRecord=true"
```

Las imágenes quedan en `files/golden/` del APK de prueba (`dev.fotogramia.<módulo>.test`) y se
copian al repositorio con `run-as`, por ejemplo:

```powershell
adb exec-out run-as dev.fotogramia.feature.editor.test cat files/golden/editor-clip.png > feature\editor\src\androidTest\assets\golden\editor-clip.png
```

Cuando una comparación falla, en esa misma carpeta quedan la imagen obtenida y
`<nombre>-diff.png`, con los píxeles distintos en rojo.
