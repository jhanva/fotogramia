package dev.fotogramia.app

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.core.media.WaveformCache
import dev.fotogramia.feature.editor.EditorRoute
import dev.fotogramia.feature.editor.EditorViewModel
import dev.fotogramia.feature.editor.PreviewPerformance
import dev.fotogramia.feature.export.ExportRoute
import dev.fotogramia.feature.export.ExportViewModel
import dev.fotogramia.feature.projects.ProjectsRoute

private object Routes {
    const val PROJECTS = "projects"
    const val EDITOR = "editor/{${EditorViewModel.ARG_PROJECT_ID}}"
    const val EXPORT = "export/{${ExportViewModel.ARG_PROJECT_ID}}"
    const val SETTINGS = "settings"
    const val DEVICE = "device"
    const val MODELS = "models"
    const val LICENSES = "licenses"

    fun editor(id: String) = "editor/$id"
    fun export(id: String) = "export/$id"
}

@Composable
fun FotogramiaNavHost(thumbnails: ThumbnailCache, waveforms: WaveformCache, previewPerformance: PreviewPerformance) {
    val navController = rememberNavController()
    // Entrar a una pantalla la desliza desde la derecha con un muelle; volver la saca hacia la
    // derecha. El atrás predictivo usa estas mismas transiciones.
    val motion = MaterialTheme.motionScheme
    val slide = motion.defaultSpatialSpec<IntOffset>()
    val fade = motion.defaultEffectsSpec<Float>()
    NavHost(
        navController,
        startDestination = Routes.PROJECTS,
        enterTransition = { slideInHorizontally(slide) { it / 4 } + fadeIn(fade) },
        exitTransition = { slideOutHorizontally(slide) { -it / 8 } + fadeOut(fade) },
        popEnterTransition = { slideInHorizontally(slide) { -it / 8 } + fadeIn(fade) },
        popExitTransition = { slideOutHorizontally(slide) { it / 4 } + fadeOut(fade) },
    ) {
        composable(Routes.PROJECTS) {
            ProjectsRoute(
                thumbnails = thumbnails,
                onOpenProject = { navController.navigate(Routes.editor(it)) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.EDITOR, arguments = listOf(navArgument(EditorViewModel.ARG_PROJECT_ID) { type = NavType.StringType })) {
            EditorRoute(
                thumbnails = thumbnails,
                waveforms = waveforms,
                previewPerformance = previewPerformance,
                onBack = { navController.popBackStack() },
                onExport = { navController.navigate(Routes.export(it)) },
            )
        }
        composable(Routes.EXPORT, arguments = listOf(navArgument(ExportViewModel.ARG_PROJECT_ID) { type = NavType.StringType })) {
            ExportRoute(onBack = { navController.popBackStack() })
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onOpenModels = { navController.navigate(Routes.MODELS) },
                onOpenDevice = { navController.navigate(Routes.DEVICE) },
                onOpenLicenses = { navController.navigate(Routes.LICENSES) },
            )
        }
        composable(Routes.DEVICE) { CapabilitiesScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.LICENSES) { LicensesScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.MODELS) { ModelsRoute(onBack = { navController.popBackStack() }) }
    }
}
