package com.example.imageos.presentation.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector

sealed class Screen(val route: String) {
    // Auth Routes (commented out — replaced by Onboarding flow)
    // data object Login : Screen("login")
    // data object Register : Screen("register")

    // Onboarding Route
    data object Onboarding : Screen("onboarding")

    // Tools Tab Stack
    data object ToolsHome : Screen("tools_home")
    data object ImagesToPdf : Screen("images_to_pdf")
    data object PdfToImages : Screen("pdf_to_images")
    data object PdfEditor : Screen("pdf_editor")
    data object IncomingFile : Screen("incoming_file")
    data object CompressPdf : Screen("compress_pdf")
    data object CompressImage : Screen("compress_image")
    data object RemoveBg : Screen("remove_bg")
    data object ExtractAudio : Screen("extract_audio")
    data object Result : Screen("result/{toolName}") {
        fun createRoute(toolName: String) = "result/$toolName"
    }

    // Videos Tab Stack
    data object VideoLibrary : Screen("video_library")
    data object VideoPlayer : Screen("video_player/{videoId}") {
        fun createRoute(videoId: String) = "video_player/$videoId"
    }

    // Files Tab Stack
    data object RecentFiles : Screen("recent_files")

    // Settings Tab Stack
    data object SettingsHome : Screen("settings_home")
    data object AboutPrivacy : Screen("about_privacy")
    data object Premium : Screen("premium")
}

sealed class BottomTab(
    val route: String,
    val title: String,
    val icon: ImageVector,
    val startDestination: String,
) {
    data object Tools : BottomTab(
        route = "tools_tab",
        title = "Tools",
        icon = Icons.Default.Build,
        startDestination = Screen.ToolsHome.route,
    )

    data object Videos : BottomTab(
        route = "videos_tab",
        title = "Videos",
        icon = Icons.Default.PlayArrow,
        startDestination = Screen.VideoLibrary.route,
    )

    data object Files : BottomTab(
        route = "files_tab",
        title = "Files",
        icon = Icons.Default.Folder,
        startDestination = Screen.RecentFiles.route,
    )

    data object Settings : BottomTab(
        route = "settings_tab",
        title = "Settings",
        icon = Icons.Default.Settings,
        startDestination = Screen.SettingsHome.route,
    )
}

val bottomTabs = listOf(
    BottomTab.Tools,
    BottomTab.Videos,
    BottomTab.Files,
    BottomTab.Settings,
)
