package ac.mdiq.podcini.activity

import ac.mdiq.podcini.ui.compose.PodciniTheme
import ac.mdiq.podcini.ui.screens.DiagnosticsScreen
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat.enableEdgeToEdge

/** Keeps the existing support shortcut while sharing the same export experience as settings. */
class BugReportActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ac.mdiq.podcini.config.AppConfig.whenInitialized(this) { onInitialized(savedInstanceState) }
    }

    private fun onInitialized(savedInstanceState: Bundle?) {
        enableEdgeToEdge(window)
        setContent { PodciniTheme { DiagnosticsScreen(onBack = { finish() }) } }
    }
}
