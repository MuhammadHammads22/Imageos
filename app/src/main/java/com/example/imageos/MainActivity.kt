package com.example.imageos

import android.animation.ObjectAnimator
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.animation.OvershootInterpolator
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.animation.doOnEnd
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.example.imageos.core.share.SharedFileHandoff
import com.example.imageos.data.preferences.OnboardingPreferences
import com.example.imageos.presentation.navigation.RootNavGraph
import com.example.imageos.ui.theme.ImageOSTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var sharedFileHandoff: SharedFileHandoff

    @Inject
    lateinit var onboardingPreferences: OnboardingPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Smooth branded splash exit animation
        splashScreen.setOnExitAnimationListener { splashScreenView ->
            val iconView = splashScreenView.iconView
            val fadeOut = ObjectAnimator.ofFloat(splashScreenView.view, View.ALPHA, 1f, 0f).apply {
                duration = 320L
            }
            val scaleX = ObjectAnimator.ofFloat(iconView, View.SCALE_X, 1f, 0.85f).apply {
                interpolator = OvershootInterpolator(1.2f)
                duration = 320L
            }
            val scaleY = ObjectAnimator.ofFloat(iconView, View.SCALE_Y, 1f, 0.85f).apply {
                interpolator = OvershootInterpolator(1.2f)
                duration = 320L
            }
            fadeOut.doOnEnd { splashScreenView.remove() }
            fadeOut.start()
            scaleX.start()
            scaleY.start()
        }

        val hasIncomingShare = sharedFileHandoff.isSupportedIncomingIntent(intent)
        if (hasIncomingShare && savedInstanceState == null) {
            handleIncomingIntent(intent)
        }

        val initialOnboardingDone = hasIncomingShare || onboardingPreferences.isOnboardingCompleted()

        setContent {
            ImageOSTheme {
                RootNavGraph(
                    initialOnboardingCompleted = initialOnboardingDone,
                    onOnboardingCompleted = { onboardingPreferences.setOnboardingCompleted(true) },
                    sharedFileHandoff = sharedFileHandoff,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (sharedFileHandoff.isSupportedIncomingIntent(intent)) {
            handleIncomingIntent(intent)
        }
    }

    private fun handleIncomingIntent(intent: Intent) {
        lifecycleScope.launch {
            sharedFileHandoff.ingestIntent(this@MainActivity, intent)
        }
    }
}
