package com.example.imageos.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.imageos.presentation.auth.LoginScreen

@Composable
fun RootNavGraph(
    navController: NavHostController = rememberNavController(),
    initialIsAuthorized: Boolean = false,
) {
    var isAuthorized by remember { mutableStateOf(initialIsAuthorized) }

    NavHost(
        navController = navController,
        startDestination = if (isAuthorized) "main_stack" else Screen.Login.route,
    ) {
        // Auth Stack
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

        // Main Stack (with Bottom Navigation Bar)
        composable("main_stack") {
            MainScreen(
                onLogout = {
                    isAuthorized = false
                    navController.navigate(Screen.Login.route) {
                        popUpTo("main_stack") { inclusive = true }
                    }
                },
            )
        }
    }
}
