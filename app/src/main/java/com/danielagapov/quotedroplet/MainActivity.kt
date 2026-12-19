package com.danielagapov.quotedroplet

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.danielagapov.quotedroplet.data.Quote
import com.danielagapov.quotedroplet.notifications.QuoteNotifications
import com.danielagapov.quotedroplet.ui.LocalAppContainer
import com.danielagapov.quotedroplet.ui.QuoteDropletNavHost
import com.danielagapov.quotedroplet.ui.theme.QuoteDropletTheme
import com.google.android.play.core.review.ReviewManagerFactory
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) QuoteNotifications.schedule(this, appContainer.settings)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = appContainer
        handleIntent(intent)

        setContent {
            val palette by container.settings.palette.collectAsStateWithLifecycle()
            LaunchedEffect(palette.isDark) {
                // Status/navigation bar icons have to contrast with the chosen palette
                val style = if (palette.isDark) SystemBarStyle.dark(Color.TRANSPARENT)
                else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            QuoteDropletTheme(palette) {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    QuoteDropletNavHost()
                }
            }
        }

        askForNotificationPermission()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // On launch and whenever the app comes back: a feedback submission may have been resolved
                launch { container.feedbackHistory.refresh(notify = true) }
                container.reviewRequests.collect { askForReview() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.hasExtra(EXTRA_DROPLETS_PAGE) == true) {
            appContainer.openDropletsPageRequests.value = intent.getIntExtra(EXTRA_DROPLETS_PAGE, 0)
            intent.removeExtra(EXTRA_DROPLETS_PAGE)
        }
        if (intent?.getBooleanExtra(EXTRA_OPEN_FEEDBACK, false) == true) {
            appContainer.openFeedbackRequests.value = true
            intent.removeExtra(EXTRA_OPEN_FEEDBACK)
            intent.removeExtra(EXTRA_FEEDBACK_ID)
        }
        val text = intent?.getStringExtra(EXTRA_QUOTE_TEXT)
        if (intent != null && text != null) {
            appContainer.openQuoteRequests.value = Quote(
                id = intent.getIntExtra(EXTRA_QUOTE_ID, 0),
                text = text,
                author = intent.getStringExtra(EXTRA_QUOTE_AUTHOR),
                classification = intent.getStringExtra(EXTRA_QUOTE_CLASSIFICATION),
            )
            listOf(EXTRA_QUOTE_ID, EXTRA_QUOTE_TEXT, EXTRA_QUOTE_AUTHOR, EXTRA_QUOTE_CLASSIFICATION).forEach(intent::removeExtra)
        }
    }

    // The iOS app asks for notification permission on launch too
    private fun askForNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun askForReview() {
        val manager = ReviewManagerFactory.create(this)
        manager.requestReviewFlow().addOnCompleteListener { request ->
            if (request.isSuccessful) manager.launchReviewFlow(this, request.result)
        }
    }

    companion object {
        const val EXTRA_DROPLETS_PAGE = "droplets_page"
        const val EXTRA_OPEN_FEEDBACK = "open_feedback"
        const val EXTRA_FEEDBACK_ID = "feedback_id"
        const val EXTRA_QUOTE_ID = "quote_id"
        const val EXTRA_QUOTE_TEXT = "quote_text"
        const val EXTRA_QUOTE_AUTHOR = "quote_author"
        const val EXTRA_QUOTE_CLASSIFICATION = "quote_classification"
    }
}
