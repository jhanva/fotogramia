# Proxies de vista previa por rangos (`engine/playback/proxy`)

Contrato real de `RangeProxyEngine` y limitaciones conocidas, para la integración central posterior.
Este documento describe lo que el código hace hoy; no es un plan.

## Qué es

Para que la vista previa fluya con medios pesados (4K, HEVC, GOP largo), el motor genera archivos
H.264 pequeños (lado corto 480, 720 o 1080) **solo de los tramos del original que el proyecto usa**,
con margen, y devuelve una **copia en memoria** del proyecto cuyos clips de video leen esos archivos.

No cambia el documento ni el export: el export sigue compilando el proyecto original con los medios
originales. La copia devuelta no debe guardarse, exportarse ni usarse para mostrar la línea de tiempo,
las miniaturas o las formas de onda de la UI.

## API pública

```kotlin
class RangeProxyEngine(context: Context, maxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES) {
    suspend fun prepare(project: Project, shortSide: Int, onProgress: (Float) -> Unit): Project
    fun release()
    suspend fun clear(): Long
    suspend fun invalidate(media: MediaRef): Int

    companion object {
        val SUPPORTED_SHORT_SIDES: List<Int>   // 480, 720, 1080
        const val DEFAULT_MAX_CACHE_BYTES: Long // 1 GiB
    }
}
```

### `prepare`

- `shortSide` debe ser 480, 720 o 1080; otro valor lanza `IllegalArgumentException`.
- Devuelve el mismo `project` (misma instancia) si no hay nada que sustituir.
- **No falla por un proxy.** Cualquier medio o rango que no se pueda convertir deja a sus clips leyendo el
  original. Solo la cancelación (`CancellationException`) y el argumento inválido lanzan.
- `onProgress` recibe una fracción de 0 a 1, monótona: `0f` al empezar y `1f` exactamente una vez, al
  terminar. Puede llamarse desde cualquier hilo (el avance de la codificación llega del hilo principal).
  No lanzar desde el callback. El reparto es por duración de rango; lo que ya está en caché cuenta como hecho.
- **Cancelable**: cancelar la corrutina cancela la exportación de Transformer, borra el parcial y suelta las
  retenciones. Lo ya terminado queda en caché y la siguiente llamada lo reutiliza.
- Seguro desde cualquier hilo y con llamadas concurrentes. Las codificaciones de todo el proceso se
  serializan (una a la vez); si dos preparaciones piden el mismo rango, se codifica una vez.
- Los archivos del resultado quedan protegidos de la poda y de `clear()` hasta que **termine otra
  `prepare`** o se llame a `release()`.

### `release`, `clear`, `invalidate`

- `release()`: suelta la protección del último resultado. Llamarlo cuando el reproductor ya no use ese proyecto.
- `clear()`: borra solo archivos propios de la carpeta de caché (`px_*.mp4` y parciales huérfanos `.parcial`),
  nunca recursivo ni fuera de ella. **Conserva** lo que protege la última `prepare` y lo que escribe una
  codificación en curso. Para vaciar todo, llamar antes a `release()`. Devuelve los bytes liberados.
- `invalidate(media)`: borra los proxies de ese medio que no estén en uso (por ejemplo, si el usuario
  reemplaza o relocaliza el archivo). Devuelve cuántos.

## Cómo se transforma el proyecto

Solo se tocan los clips de **pistas de video**, no en reversa, que leen un medio `VIDEO` con URI `content:`
o `file:`. Para cada uno:

1. Se calcula el rango de fuente que usa: `[sourceStartUs, sourceEndUs)`.
2. Cada rango se amplía 1 s por cada lado y se ajusta al cuadro clave anterior (inicio) y siguiente (fin)
   del original; los rangos a 2 s o menos entre sí se funden en un archivo; si lo planificado cubre el 85 %
   o más del medio, se hace un solo proxy del medio entero.
3. Si ya existe en caché un proxy válido que contiene lo que usan los clips (aunque sea de un recorte
   anterior), se reutiliza. Un ajuste leve del recorte dentro del margen no regenera nada.
4. El clip pasa a un `MediaRef` nuevo (`<mediaId>~proxy<inicioUs>`) y su `sourceStartUs` se desplaza por el
   inicio del proxy. **Nada más cambia en el clip**: velocidad, rampa, efectos, volumen, fundidos,
   transformación, transiciones, máscara y ancla son idénticos. Los tiempos de timeline no cambian.
5. El `MediaRef` del proxy tiene el tamaño real del archivo, la misma frecuencia de cuadros, `hasAudio` y
   `kind` del original, `durationUs` = duración del proxy (nunca menos que lo que leen los clips),
   `reversedUri` vacío y una huella propia (`proxy:<huella>:<inicio>`).
6. El `MediaRef` original se conserva mientras algún clip lo siga leyendo (reversa, pistas de audio, rangos
   que fallaron); si no, se sustituye por los proxies.

El resultado pasa `ProjectValidator.validate` si el original lo pasaba.

### Qué se comprueba antes de usar un proxy

Cada archivo (recién creado o de caché) se abre con `MediaExtractor` y se descarta (y se borra) si:

- no tiene video, o su tamaño **ya girado** no coincide (±2 px) con el esperado: un video vertical que sale
  acostado, o de otra proporción, no vale;
- el original tenía audio y el proxy no;
- su duración no cubre lo que usan los clips, o excede el rango en más de 250 ms.

Un rango que falla se anota en memoria y no se reintenta en cada edición hasta `clear()` o `invalidate()`.

### Orientación, tiempos y audio

- **Orientación**: el tamaño de salida se calcula del tamaño ya girado del original (rotación del contenedor
  aplicada) y se pasa a `Presentation.createForWidthAndHeight(..., LAYOUT_SCALE_TO_FIT)`. Verificado por la
  comprobación anterior; la prueba instrumentada cubre un original con `setOrientationHint(90)`.
- **Tiempos**: el recorte usa `ClippingConfiguration` de Media3 con inicio en un cuadro clave. El tiempo del
  proxy es el del original menos el inicio del rango. La frecuencia de cuadros no se toca: no se pide ningún cambio de
  cuadros al codificador (no está medido en dispositivo que no descarte ni duplique cuadros).
- **Audio**: el audio del rango viaja en el proxy (Transformer conserva las muestras AAC si puede y si no
  recodifica a AAC). Los clips de pistas de audio que usan un video **siguen leyendo el original**.

## Qué no convierte (usa el original)

- Medios HDR (HLG, PQ) y Dolby Vision: convertirlos cambiaría el aspecto frente al export.
- Medios que ya no son más grandes que el perfil (lado corto menor o igual): no hay nada que reducir. Un
  HEVC de 1080p con perfil 1080 no se convierte.
- Clips en reversa (leen su propio proxy invertido, `reversedUri`) y clips de pistas de audio.
- Imágenes, audios, texto, URIs de otro esquema, medios ilegibles o sin video.
- Rangos sin espacio: la estimación del archivo (tasa de bits por duración, con 30 % de margen) no cabe en
  la caché tras podar lo que no esté en uso, o en el disco con 64 MB de reserva.
- Rangos cuya codificación falló, superó el tiempo máximo (60 s + 6 s por segundo de fuente) o no pasó la
  comprobación.

## Caché

- Carpeta: `context.cacheDir/fotogramia-proxies`. El sistema puede vaciarla; el motor lo tolera (regenera).
  Con `cacheScope` (la app pasa uno por proyecto) cada uno usa su subcarpeta: `clear`, `invalidate` y
  la limpieza de proxies viejos se limitan a ella, y `maxCacheBytes` acota la suma de todas.
- Un archivo por rango: `px_<hash URI>_<hash contenido>_<perfil>_<inicioUs>_<finUs>.mp4`. El nombre es la
  clave; no hay índice que se desincronice. Parciales: `<nombre>.<n>.parcial`, únicos por codificación.
- **Invalidación**: el hash de contenido incluye la huella del medio (`MediaRef.fingerprint`), duración,
  tamaño y, en archivos `file:`, tamaño y fecha de modificación. Si cambian, los proxies viejos del mismo
  origen se borran (cuando dejan de estar en uso). En `content:` no hay marca barata: manda la huella.
- **Acotada**: `maxCacheBytes` (1 GiB por defecto). Antes de codificar se poda lo menos reciente que no
  esté en uso hasta que quepa la estimación; al terminar, otra poda. El límite es **blando**: lo que lee el
  reproductor no se borra, así que el tamaño puede pasarlo. Debe caber al menos dos generaciones (la que se
  reproduce y la siguiente); con una caché demasiado justa, los rangos nuevos usan el original.
- Los huérfanos `.parcial` de un cierre brusco se barren la primera vez que se usa el motor.

## Integración prevista (central)

1. Crear un `RangeProxyEngine` por proceso/editor. Llamar `prepare(proyecto, lado, progreso)` en una
   corrutina fuera del hilo principal tras abrir el proyecto y tras cambios de recorte, **con debounce**;
   cancelar la anterior antes de lanzar otra.
2. Pasar el proyecto devuelto a `PreviewEngine.setProject`. Mientras `prepare` no termina, el preview usa
   el original (no hay espera obligatoria).
3. **Mantener el proyecto original como fuente de verdad** para edición, línea de tiempo, miniaturas,
   formas de onda, guardado y export. El resultado de `prepare` solo alimenta al preview.
4. Elegir el lado con el visor real (por ejemplo, el menor perfil que cubra el alto del visor en píxeles).
5. Al salir del editor: `release()` y, si se quiere liberar espacio, `clear()`.
6. `PreviewKey.of` compara proyectos de forma estructural: el id del proxy es determinista
   (`<mediaId>~proxy<inicioUs>`) y la URI es estable, así un `prepare` repetido con el mismo recorte da un
   proyecto igual (los tests lo comprueban con `isEqualTo`) y no debería recargar el reproductor. Cambiar
   el proyecto original por el devuelto sí es un cambio de clave la primera vez: se recompila una vez.

## Limitaciones y riesgos conocidos

- **Pendiente de medición en dispositivo**: no se midió nada en teléfono. No se declara mejora de fluidez;
  la medición es la del banco de fluidez centralizado. Las pruebas instrumentadas de
  `RangeProxyEngineInstrumentedTest` están escritas pero no se han ejecutado.
- Efectos y detecciones que dependen de la resolución de entrada (desenfoque en píxeles, recorte de
  persona con IA, `FaceReframe`) trabajan sobre el proxy: el desenfoque se escala con el tamaño del medio
  y se ve igual; los modelos de IA ven menos píxeles, por lo que la vista previa puede diferir levemente del
  export. Es una diferencia de calidad de la vista previa, no del resultado exportado.
- Un proxy es H.264 a la tasa de bits del perfil (0,10 bits por píxel y cuadro, entre 1,5 y 16 Mbit/s):
  se ve algo peor que el original. Es vista previa.
- La primera preparación de un medio pesado tarda (codificación en tiempo casi real o menor, según el
  teléfono). Hasta que termina el preview usa el original.
- Las codificaciones se serializan por proceso: dos medios largos se preparan uno detrás de otro.
- Los clips en reversa no se benefician: leen su proxy invertido, que ya es un proxy del medio completo.
- Una pista de audio que referencia un video sigue leyendo el original; en un original con GOP largo,
  decodificar solo su audio es barato, pero no está medido.
- El orden de las muestras de audio y video de medios con listas de edición o desfases entre pistas se
  conserva por Transformer; la comprobación de duración tolera 250 ms, no valida sincronía fina.
- No se aborda el medio con variaciones de frecuencia extremas ni los videos en cámara lenta con metadatos
  propietarios (SEF): no se detectan y se tratan como videos normales.

## Dependencias y permisos

Ninguna nueva. Usa `engine:timeline` (Media3 Transformer y Effect), `kotlinx-coroutines-android` y las
APIs de plataforma `MediaExtractor` y `android.util.Log`. Sin permisos ni red.

## Pruebas

- JVM (`engine/playback/src/test/.../proxy`): geometría, planificación, caché (poda, retención, `clear`
  seguro, invalidación), reescritura del proyecto y el motor completo con un lector y un codificador
  simulados (reutilización, tolerancia de recorte, orientación, audio, HDR, fallos, cancelación,
  progreso, concurrencia, límites de caché).
- Instrumentadas (`engine/playback/src/androidTest/.../proxy`): codificación real de una fuente
  sintética de 1080p con bandas de color y audio; comprueba tamaño, tiempo (color por banda tras el
  desplazamiento), audio, orientación con `setOrientationHint(90)`, caché, cancelación y `clear`.
