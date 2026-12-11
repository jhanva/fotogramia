package dev.fotogramia.app

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.core.media.WaveformCache
import dev.fotogramia.feature.editor.EditorRoute
import dev.fotogramia.feature.editor.EditorViewModel
import dev.fotogramia.feature.export.ExportRoute
import dev.fotogramia.feature.export.ExportViewModel
import dev.fotogramia.feature.projects.ProjectsRoute

private object Routes {
    const val PROJECTS = "projects"
    const val EDITOR = "editor/{${EditorViewModel.ARG_PROJECT_ID}}"
    const val EXPORT = "export/{${ExportViewModel.ARG_PROJECT_ID}}"
    const val DEVICE = "device"
    const val MODELS = "models"
    const val LICENSES = "licenses"

    fun editor(id: String) = "editor/$id"
    fun export(id: String) = "export/$id"
}

@Composable
fun FotogramiaNavHost(thumbnails: ThumbnailCache, waveforms: WaveformCache) {
    val navController = rememberNavController()
    NavHost(navController, startDestination = Routes.PROJECTS) {
        composable(Routes.PROJECTS) {
            ProjectsRoute(
                thumbnails = thumbnails,
                onOpenProject = { navController.navigate(Routes.editor(it)) },
                onOpenDiagnostics = { navController.navigate(Routes.DEVICE) },
                onOpenModels = { navController.navigate(Routes.MODELS) },
            )
        }
        composable(Routes.EDITOR, arguments = listOf(navArgument(EditorViewModel.ARG_PROJECT_ID) { type = NavType.StringType })) {
            EditorRoute(
                thumbnails = thumbnails,
                waveforms = waveforms,
                onBack = { navController.popBackStack() },
                onExport = { navController.navigate(Routes.export(it)) },
            )
        }
        composable(Routes.EXPORT, arguments = listOf(navArgument(ExportViewModel.ARG_PROJECT_ID) { type = NavType.StringType })) {
            ExportRoute(onBack = { navController.popBackStack() })
        }
        composable(Routes.DEVICE) { CapabilitiesScreen(onOpenLicenses = { navController.navigate(Routes.LICENSES) }) }
        composable(Routes.LICENSES) { LicensesScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.MODELS) { ModelsRoute(onBack = { navController.popBackStack() }) }
    }
}
