package dev.fotogramia.engine.ai

import android.content.Context
import android.content.res.AssetManager
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

/** Modelos empaquetados como assets bajo `models/`. */
class AssetBundledModels(private val assets: AssetManager) : BundledModels {
    override fun open(file: String): InputStream? = try {
        assets.open("${ModelManifest.ASSET_DIR}/$file", AssetManager.ACCESS_STREAMING)
    } catch (e: FileNotFoundException) {
        null
    }
}

/** Construcción del gestor con los archivos de la app; la caché de verificación depende de la versión. */
object AndroidModelStore {

    /** Manifiesto empaquetado; se lee una vez por proceso. */
    fun manifest(context: Context): ModelManifest = cached ?: synchronized(this) {
        cached ?: context.assets.open(ModelManifest.ASSET_MANIFEST).bufferedReader().use { ModelManifest.parse(it.readText()) }.also { cached = it }
    }

    @Volatile private var cached: ModelManifest? = null

    fun create(context: Context): ModelStore {
        val manifest = manifest(context)
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val versionKey = "${info.longVersionCode}-${info.lastUpdateTime}"
        return ModelStore(manifest, AssetBundledModels(context.assets), File(context.filesDir, "models"), versionKey)
    }

    /**
     * Copia de un modelo empaquetado en el disco, para las bibliotecas que solo aceptan una ruta
     * (el VAD de whisper). Se rehace si falta o si su SHA-256 no coincide.
     */
    fun bundledFile(context: Context, spec: ModelSpec): File {
        require(spec.delivery == ModelDelivery.BUNDLED) { "${spec.id} no está empaquetado" }
        val file = File(context.noBackupFilesDir, "models/${spec.file}")
        if (file.isFile && file.length() == spec.bytes && file.inputStream().use { ModelStore.sha256(it) } == spec.sha256) {
            return file
        }
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".part")
        context.assets.open("${ModelManifest.ASSET_DIR}/${spec.file}").use { input -> temp.outputStream().use { input.copyTo(it) } }
        val actual = temp.inputStream().use { ModelStore.sha256(it) }
        check(actual == spec.sha256) { "${spec.file}: SHA-256 $actual no coincide" }
        check(temp.renameTo(file) || (file.delete() && temp.renameTo(file))) { "No se pudo guardar ${spec.file}" }
        return file
    }
}
