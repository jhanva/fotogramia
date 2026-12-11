package dev.fotogramia.feature.export

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Mantiene la exportación en primer plano con una notificación de progreso y un botón para
 * cancelar. El trabajo lo hace [ExportController]; el servicio termina cuando la exportación acaba.
 */
@AndroidEntryPoint
class ExportService : Service() {

    @Inject lateinit var controller: ExportController

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            controller.cancel()
            return START_NOT_STICKY
        }
        createChannel()
        // Llamada directa: ServiceCompat (androidx.core 1.19.1) enmascara el tipo con los valores de
        // API 34 y borra mediaProcessing, con lo que Android rechaza el inicio por tipo "none".
        startForeground(PROGRESS_ID, progressNotification("", 0), foregroundType())
        if (!observing) {
            observing = true
            scope.launch { observe() }
        }
        return START_NOT_STICKY
    }

    private suspend fun observe() {
        controller.state.collect { state ->
            when (state) {
                is ExportJobState.Running -> notifyIfAllowed(PROGRESS_ID, progressNotification(state.projectName, state.progress))
                is ExportJobState.Succeeded -> finish(resultNotification(if (state.mimeType == MIME_AUDIO) "Audio exportado" else "Video exportado", state.displayName, viewIntent(state)))
                is ExportJobState.Failed -> finish(resultNotification("La exportación falló", state.message, null))
                is ExportJobState.Cancelled -> finish(null)
                ExportJobState.Idle -> finish(null)
            }
        }
    }

    private fun finish(result: android.app.Notification?) {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        result?.let { notifyIfAllowed(RESULT_ID, it) }
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15 limita el tiempo de mediaProcessing: se cancela de forma ordenada.
        controller.cancel()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun foregroundType(): Int = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Exportación", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progreso y resultado de las exportaciones de video"
            },
        )
    }

    private fun progressNotification(projectName: String, progress: Int): android.app.Notification {
        val cancel = PendingIntent.getService(
            this, 0, Intent(this, ExportService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_export)
            .setContentTitle(if (projectName.isEmpty()) "Exportando video" else "Exportando $projectName")
            .setContentText("$progress %")
            .setProgress(100, progress, progress == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Cancelar", cancel)
            .build()
    }

    private fun resultNotification(title: String, text: String, contentIntent: PendingIntent?): android.app.Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_export)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .apply { contentIntent?.let(::setContentIntent) }
            .build()

    private fun viewIntent(state: ExportJobState.Succeeded): PendingIntent {
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(state.uri, state.mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(this, 1, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun notifyIfAllowed(id: Int, notification: android.app.Notification) {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (granted) NotificationManagerCompat.from(this).notify(id, notification)
    }

    private companion object {
        const val CHANNEL_ID = "export"
        const val PROGRESS_ID = 1
        const val RESULT_ID = 2
        const val ACTION_CANCEL = "dev.fotogramia.export.CANCEL"
    }
}
