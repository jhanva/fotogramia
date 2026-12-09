import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/**
 * Descarga los modelos `bundled` del manifiesto (docs/AI_MODELS.md), verifica tamaño y SHA-256 y
 * los deja como assets generados. Los archivos se guardan en una caché fuera del repositorio, en
 * el directorio de Gradle del usuario, para no descargarlos en cada build. Un hash distinto
 * detiene el build: nunca se empaqueta un modelo que no sea el autorizado.
 */
abstract class FetchModelsTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val root = JsonSlurper().parse(manifest.get().asFile) as Map<*, *>
        val models = (root["models"] as List<*>).map { it as Map<*, *> }
        val out = File(outputDir.get().asFile, "models").apply { deleteRecursively(); mkdirs() }
        for (model in models) {
            if (model["delivery"] != "bundled") continue
            val file = model["file"] as String
            val sha = model["sha256"] as String
            val bytes = (model["bytes"] as Number).toLong()
            val cached = File(cacheDir.get().asFile, "$sha/$file")
            if (!cached.isFile || cached.length() != bytes || sha256(cached) != sha) {
                download(model["url"] as String, cached)
                if (cached.length() != bytes) {
                    throw GradleException("$file: ${cached.length()} bytes, se esperaban $bytes")
                }
                val actual = sha256(cached)
                if (actual != sha) {
                    cached.delete()
                    throw GradleException("$file: SHA-256 $actual no coincide con el autorizado $sha")
                }
            }
            cached.copyTo(File(out, file), overwrite = true)
        }
    }

    private fun download(url: String, target: File) {
        logger.lifecycle("Descargando ${target.name}")
        target.parentFile.mkdirs()
        val temp = File(target.parentFile, target.name + ".part")
        var location = url
        repeat(MAX_REDIRECTS) {
            val connection = URI(location).toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 30_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("User-Agent", "fotogramia-build")
            when (val code = connection.responseCode) {
                in 300..399 -> {
                    location = URI(location).resolve(connection.getHeaderField("Location")).toString()
                    connection.disconnect()
                }
                200 -> {
                    connection.inputStream.use { input -> temp.outputStream().use { input.copyTo(it) } }
                    connection.disconnect()
                    if (!temp.renameTo(target)) {
                        temp.copyTo(target, overwrite = true)
                        temp.delete()
                    }
                    return
                }
                else -> throw GradleException("${target.name}: HTTP $code al descargar $url")
            }
        }
        throw GradleException("${target.name}: demasiadas redirecciones desde $url")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val MAX_REDIRECTS = 5
    }
}
