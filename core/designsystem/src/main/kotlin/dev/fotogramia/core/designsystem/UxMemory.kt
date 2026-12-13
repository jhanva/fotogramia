package dev.fotogramia.core.designsystem

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Lo que la interfaz recuerda entre sesiones para no repetirse (Fase 6, bloque G): pistas de
 * primer uso ya vistas y la última versión de "Qué cambió" mostrada. No guarda nada del contenido
 * de los proyectos.
 */
class UxMemory(private val store: Store) {

    /** Almacén mínimo, para poder probar la lógica sin Android. */
    interface Store {
        fun getBoolean(key: String): Boolean
        fun putBoolean(key: String, value: Boolean)
        fun getInt(key: String): Int
        fun putInt(key: String, value: Int)
    }

    fun seen(hint: String): Boolean = store.getBoolean("hint.$hint")

    fun markSeen(hint: String) = store.putBoolean("hint.$hint", true)

    /**
     * Si hay que mostrar "Qué cambió": solo tras una actualización (no en una instalación nueva) y
     * una vez por cada [version] de la hoja.
     */
    fun shouldShowWhatsNew(version: Int, updated: Boolean): Boolean =
        updated && store.getInt(WHATS_NEW_KEY) < version

    fun markWhatsNewSeen(version: Int) = store.putInt(WHATS_NEW_KEY, version)

    companion object {
        private const val WHATS_NEW_KEY = "whatsNew"

        /** Versión actual de la hoja "Qué cambió": el rediseño de la Fase 6. */
        const val WHATS_NEW_VERSION = 1

        /** Pista del editor: tocar un clip para editarlo y mantenerlo pulsado para moverlo. */
        const val HINT_EDITOR_CLIP = "editor.clip"

        fun of(context: Context): UxMemory {
            val prefs = context.getSharedPreferences("ux", Context.MODE_PRIVATE)
            return UxMemory(
                object : Store {
                    override fun getBoolean(key: String) = prefs.getBoolean(key, false)
                    override fun putBoolean(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
                    override fun getInt(key: String) = prefs.getInt(key, 0)
                    override fun putInt(key: String, value: Int) = prefs.edit().putInt(key, value).apply()
                },
            )
        }

        /** Si la app se instaló antes y luego se actualizó (y no es una instalación nueva). */
        fun wasUpdated(context: Context): Boolean = runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.lastUpdateTime > info.firstInstallTime
        }.getOrDefault(false)
    }
}

@Composable
fun rememberUxMemory(): UxMemory {
    val context = LocalContext.current
    return remember(context) { UxMemory.of(context.applicationContext) }
}
