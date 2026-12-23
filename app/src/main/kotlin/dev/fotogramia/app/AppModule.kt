package dev.fotogramia.app

import android.content.Context
import androidx.annotation.OptIn
import androidx.lifecycle.SavedStateHandle
import androidx.media3.common.util.UnstableApi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ViewModelComponent
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.scopes.ViewModelScoped
import dagger.hilt.components.SingletonComponent
import dev.fotogramia.core.common.AppDispatchers
import dev.fotogramia.core.common.IdGenerator
import dev.fotogramia.core.common.UuidIdGenerator
import dev.fotogramia.core.media.ContentMediaAccess
import dev.fotogramia.core.media.ContentMediaProbe
import dev.fotogramia.core.media.MediaAccess
import dev.fotogramia.core.media.MediaDerivatives
import dev.fotogramia.core.media.MediaIntelligence
import dev.fotogramia.core.media.MediaProbe
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.core.media.WaveformCache
import dev.fotogramia.core.storage.ProjectStore
import dev.fotogramia.core.storage.TemplateStore
import dev.fotogramia.engine.ai.AndroidModelStore
import dev.fotogramia.engine.ai.ModelStore
import dev.fotogramia.engine.export.ExportEngine
import dev.fotogramia.engine.export.Media3ExportEngine
import dev.fotogramia.engine.playback.CompositionPreviewEngine
import dev.fotogramia.engine.playback.PreviewEngine
import dev.fotogramia.app.preview.PreviewPerformanceHub
import dev.fotogramia.feature.editor.EditorViewModel
import dev.fotogramia.feature.editor.PreviewPerformance
import dev.fotogramia.feature.export.DeviceExportCapabilities
import dev.fotogramia.feature.export.ExportCapabilities
import java.io.File
import javax.inject.Singleton

/** Grafo de dependencias de la app (ADR-0011). Las implementaciones concretas solo se eligen aquí. */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides @Singleton
    fun projectStore(@ApplicationContext context: Context): ProjectStore = ProjectStore(File(context.filesDir, "projects"))

    @Provides @Singleton
    fun templateStore(@ApplicationContext context: Context): TemplateStore = TemplateStore(File(context.filesDir, "templates"))

    @Provides @Singleton
    fun dispatchers(): AppDispatchers = AppDispatchers()

    @Provides @Singleton
    fun ids(): IdGenerator = UuidIdGenerator

    @Provides @Singleton
    fun mediaProbe(@ApplicationContext context: Context): MediaProbe = ContentMediaProbe(context)

    @Provides @Singleton
    fun mediaAccess(@ApplicationContext context: Context): MediaAccess = ContentMediaAccess(context)

    @Provides @Singleton
    fun thumbnails(@ApplicationContext context: Context): ThumbnailCache = ThumbnailCache(context)

    @Provides @Singleton
    fun derivatives(@ApplicationContext context: Context): MediaDerivatives = DeviceMediaDerivatives(context)

    @Provides @Singleton
    fun waveforms(@ApplicationContext context: Context): WaveformCache = WaveformCache(context)

    @OptIn(UnstableApi::class)
    @Provides @Singleton
    fun exportEngine(@ApplicationContext context: Context): ExportEngine = Media3ExportEngine(context)

    @Provides @Singleton
    fun modelStore(@ApplicationContext context: Context): ModelStore = AndroidModelStore.create(context)

    @Provides @Singleton
    fun intelligence(@ApplicationContext context: Context, models: ModelStore): MediaIntelligence = DeviceMediaIntelligence(context, models)

    @Provides @Singleton
    fun exportCapabilities(@ApplicationContext context: Context): ExportCapabilities = DeviceExportCapabilities(context)

    /** El mismo objeto atiende al editor (como `PreviewPerformance`) y a la fábrica de sesiones del reproductor. */
    @Provides
    fun previewPerformance(hub: PreviewPerformanceHub): PreviewPerformance = hub
}

/**
 * Un reproductor por editor abierto; el ViewModel lo libera en onCleared. El reproductor de Media3 va
 * envuelto en una sesión de vista previa (proxies y prerender, ver `PreviewPerformanceHub`) que tiene su
 * mismo ciclo de vida: al liberar el motor se libera todo lo derivado.
 */
@Module
@InstallIn(ViewModelComponent::class)
object EditorModule {

    @Provides @ViewModelScoped
    fun previewEngine(
        @ApplicationContext context: Context,
        savedStateHandle: SavedStateHandle,
        hub: PreviewPerformanceHub,
    ): PreviewEngine {
        val player = CompositionPreviewEngine(context)
        val projectId = savedStateHandle.get<String>(EditorViewModel.ARG_PROJECT_ID) ?: return player
        return hub.open(projectId, player)
    }
}
