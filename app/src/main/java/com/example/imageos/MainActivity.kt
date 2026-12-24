package com.example.imageos

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.imageos.presentation.navigation.RootNavGraph
import com.example.imageos.ui.theme.ImageOSTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ImageOSTheme {
                // Set initialIsAuthorized = false to test Auth flow, or true to land directly on Bottom Tabs
                RootNavGraph(initialIsAuthorized = false)
            }
        }
    }
}
