package com.example.imageos.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.example.imageos.presentation.files.RecentFilesScreen
import com.example.imageos.presentation.incoming.IncomingFileScreen
import com.example.imageos.presentation.settings.AboutPrivacyScreen
import com.example.imageos.presentation.settings.PremiumScreen
import com.example.imageos.presentation.settings.SettingsHomeScreen
import com.example.imageos.presentation.tools.CompressPdfScreen
import com.example.imageos.presentation.tools.RemoveBgScreen
import com.example.imageos.presentation.tools.ResultScreen
import com.example.imageos.presentation.tools.ToolsHomeScreen
import com.example.imageos.presentation.tools.compress_image.CompressImageScreen
import com.example.imageos.presentation.tools.extract_audio.ExtractAudioScreen
import com.example.imageos.presentation.tools.images_to_pdf.ImagesToPdfScreen
import com.example.imageos.presentation.tools.pdf_editor.PdfEditorScreen
import com.example.imageos.presentation.tools.pdf_to_images.PdfToImagesScreen
import com.example.imageos.presentation.videos.VideoLibraryScreen
import com.example.imageos.presentation.videos.VideoPlayerScreen

@Composable
fun MainNavGraph(
    navController: NavHostController,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    NavHost(
        navController = navController,
        startDestination = BottomTab.Tools.route,
        modifier = modifier,
    ) {
        // --- 1. Tools Tab Stack ---
        composable(BottomTab.Tools.route) {
            ToolsHomeScreen(
                onNavigateToTool = { route ->
                    navController.navigate(route)
                },
            )
        }
        composable(Screen.ImagesToPdf.route) {
            ImagesToPdfScreen(
                onNavigateBack = { navController.popBackStack() },
            )
        }
        composable(Screen.PdfToImages.route) {
            PdfToImagesScreen(
                onNavigateBack = { navController.popBackStack() },
            )
        }
        composable(Screen.PdfEditor.route) {
            PdfEditorScreen(
                onNavigateBack = { navController.popBackStack() },
            )
        }
        composable(Screen.IncomingFile.route) {
            IncomingFileScreen(
                onNavigateBack = { navController.popBackStack() },
                onOpenCompressImage = { navController.navigate(Screen.CompressImage.route) },
                onOpenImagesToPdf = { navController.navigate(Screen.ImagesToPdf.route) },
                onOpenPdfToImages = { navController.navigate(Screen.PdfToImages.route) },
                onOpenPdfEditor = { navController.navigate(Screen.PdfEditor.route) },
                onOpenExtractAudio = { navController.navigate(Screen.ExtractAudio.route) },
            )
        }
        composable(Screen.CompressPdf.route) {
            CompressPdfScreen(
                onNavigateBack = { navController.popBackStack() },
                onProcess = { tool ->
                    navController.navigate(Screen.Result.createRoute(tool))
                },
            )
        }
        composable(Screen.CompressImage.route) {
            CompressImageScreen(
                onNavigateBack = { navController.popBackStack() },
                onNavigateToResult = { tool ->
                    navController.navigate(Screen.Result.createRoute(tool))
                },
            )
        }
        composable(Screen.RemoveBg.route) {
            RemoveBgScreen(
                onNavigateBack = { navController.popBackStack() },
                onProcess = { tool ->
                    navController.navigate(Screen.Result.createRoute(tool))
                },
            )
        }
        composable(Screen.ExtractAudio.route) {
            ExtractAudioScreen(
                onNavigateBack = { navController.popBackStack() },
            )
        }
        composable(
            route = Screen.Result.route,
            arguments = listOf(navArgument("toolName") { type = NavType.StringType }),
        ) { backStackEntry ->
            val toolName = backStackEntry.arguments?.getString("toolName") ?: "Tool"
            ResultScreen(
                toolName = toolName,
                onNavigateBack = { navController.popBackStack() },
            )
        }

        // --- 2. Videos Tab Stack ---
        composable(BottomTab.Videos.route) {
            VideoLibraryScreen(
                onPlayVideo = { videoId ->
                    navController.navigate(Screen.VideoPlayer.createRoute(videoId))
                },
            )
        }
        composable(
            route = Screen.VideoPlayer.route,
            arguments = listOf(navArgument("videoId") { type = NavType.StringType }),
        ) { backStackEntry ->
            val videoId = backStackEntry.arguments?.getString("videoId") ?: ""
            VideoPlayerScreen(
                videoId = videoId,
                onNavigateBack = { navController.popBackStack() },
            )
        }

        // --- 3. Files Tab Stack ---
        composable(BottomTab.Files.route) {
            RecentFilesScreen()
        }

        // --- 4. Settings Tab Stack ---
        composable(BottomTab.Settings.route) {
            SettingsHomeScreen(
                onNavigateToAboutPrivacy = {
                    navController.navigate(Screen.AboutPrivacy.route)
                },
                onNavigateToPremium = {
                    navController.navigate(Screen.Premium.route)
                },
                onLogout = onLogout,
            )
        }
        composable(Screen.AboutPrivacy.route) {
            AboutPrivacyScreen(
                onNavigateBack = { navController.popBackStack() },
            )
        }
        composable(Screen.Premium.route) {
            PremiumScreen(
                onNavigateBack = { navController.popBackStack() },
            )
        }
    }
}
