package com.example.imageos.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.imageos.core.share.SharedFileHandoff
// import com.example.imageos.presentation.auth.LoginScreen
import com.example.imageos.presentation.onboarding.OnboardingScreen

@Composable
fun RootNavGraph(
    navController: NavHostController = rememberNavController(),
    initialOnboardingCompleted: Boolean = false,
    onOnboardingCompleted: () -> Unit = {},
    sharedFileHandoff: SharedFileHandoff? = null,
) {
    var hasCompletedOnboarding by remember { mutableStateOf(initialOnboardingCompleted) }
    val pendingShareTrigger = sharedFileHandoff?.pendingNavTrigger?.collectAsState()?.value

    // If another app shares or opens a file while on Onboarding, jump straight into the main stack.
    LaunchedEffect(pendingShareTrigger) {
        if (pendingShareTrigger != null && !hasCompletedOnboarding) {
            hasCompletedOnboarding = true
            onOnboardingCompleted()
            navController.navigate("main_stack") {
                popUpTo(Screen.Onboarding.route) { inclusive = true }
            }
        }
    }

    NavHost(
        navController = navController,
        // Login flow commented out; start with Onboarding on first launch, then go directly to main_stack.
        startDestination = if (hasCompletedOnboarding) "main_stack" else Screen.Onboarding.route,
    ) {
        /*
        // --- Auth Stack (Temporarily disabled / commented out) ---
        composable(Screen.Login.route) {
            LoginScreen(
                onLoginSuccess = {
                    isAuthorized = true
                    navController.navigate("main_stack") {
                        popUpTo(Screen.Login.route) { inclusive = true }
                    }
                },
            )
        }
        */

        // Onboarding Stack
        composable(Screen.Onboarding.route) {
            OnboardingScreen(
                onFinished = {
                    hasCompletedOnboarding = true
                    onOnboardingCompleted()
                    navController.navigate("main_stack") {
                        popUpTo(Screen.Onboarding.route) { inclusive = true }
                    }
                },
            )
        }

        // Main Stack (with Bottom Navigation Bar)
        composable("main_stack") {
            MainScreen(
                onLogout = {
                    // Login flow commented out; replay Onboarding when triggered from Settings.
                    hasCompletedOnboarding = false
                    navController.navigate(Screen.Onboarding.route) {
                        popUpTo("main_stack") { inclusive = true }
                    }
                },
                sharedFileHandoff = sharedFileHandoff,
            )
        }
    }
}
