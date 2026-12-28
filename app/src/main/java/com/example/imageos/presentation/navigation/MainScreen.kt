package com.example.imageos.presentation.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.imageos.core.share.SharedFileHandoff

@Composable
fun MainScreen(
    onLogout: () -> Unit,
    sharedFileHandoff: SharedFileHandoff? = null,
    navController: NavHostController = rememberNavController(),
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val pendingShareTrigger = sharedFileHandoff?.pendingNavTrigger?.collectAsState()?.value

    LaunchedEffect(pendingShareTrigger) {
        if (pendingShareTrigger != null) {
            navController.navigate(Screen.IncomingFile.route) {
                launchSingleTop = true
            }
            sharedFileHandoff.markNavTriggerConsumed(pendingShareTrigger)
        }
    }

    // Hide bottom bar on full-focus screens
    val shouldShowBottomBar = currentRoute != Screen.VideoPlayer.route &&
        currentRoute != Screen.IncomingFile.route

    Scaffold(
        bottomBar = {
            if (shouldShowBottomBar) {
                NavigationBar {
                    bottomTabs.forEach { tab ->
                        val isSelected = currentRoute == tab.route

                        NavigationBarItem(
                            selected = isSelected,
                            onClick = {
                                if (currentRoute != tab.route) {
                                    navController.navigate(tab.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.title,
                                )
                            },
                            label = { Text(tab.title) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        MainNavGraph(
            navController = navController,
            onLogout = onLogout,
            modifier = Modifier.padding(innerPadding),
        )
    }
}
