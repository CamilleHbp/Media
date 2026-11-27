package ac.mdiq.podcini.activity

import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.viewmodel.initializer
import androidx.compose.runtime.DisposableEffect
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.ui.compose.AppThemes
import ac.mdiq.podcini.ui.compose.PodciniTheme
import ac.mdiq.podcini.ui.screens.AVPlayerVM
import ac.mdiq.podcini.ui.compose.CurrentItemPlayer
import ac.mdiq.podcini.ui.compose.ArchivePlayerTools
import ac.mdiq.podcini.ui.screens.PSState
import ac.mdiq.podcini.ui.screens.psState
import ac.mdiq.podcini.ui.compose.ErrorSnackbarHost
import android.content.Intent
import ac.mdiq.podcini.utils.Logd
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

private const val TAG = "PlayerUIActivity"
class PlayerUIActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawableResource(android.R.color.transparent)

        ac.mdiq.podcini.config.AppConfig.whenInitialized(this) { onInitialized(savedInstanceState) }
    }

    private fun onInitialized(savedInstanceState: Bundle?) {

        Logd(TAG) { "in onCreate" }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                moveTaskToBack(true)
            }
        })

        setContent {
            PodciniTheme(AppThemes.BLACK) {
                Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 6.dp, modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)) {
                    val vm: AVPlayerVM = viewModel(key = "0", factory = viewModelFactory { initializer { AVPlayerVM(playerId = 0) } })
                    DisposableEffect(vm) {
                        vm.start()
                        onDispose { vm.stop() }
                    }
                    val player_ by theatres[0].mPlayerFlow.collectAsStateWithLifecycle()
                    if (player_ == null) return@Surface
                    Column(Modifier.fillMaxWidth()) {
                    ErrorSnackbarHost {
                        startActivity(Intent(this@PlayerUIActivity, MainActivity::class.java).putExtra("shortcut_route", "Notifications"))
                    }
                    CurrentItemPlayer(playerId = vm.playerId, onOpenPlayer = {
                        psState = PSState.Expanded
                        startActivity(Intent(this@PlayerUIActivity, MainActivity::class.java))
                    })
                    ArchivePlayerTools(vm)
                    }
                }
            }
        }

        val params = window.attributes
        params.width = (resources.displayMetrics.widthPixels * 0.95).toInt()
        params.height = WindowManager.LayoutParams.WRAP_CONTENT
        params.gravity = Gravity.BOTTOM
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        window.attributes = params
    }

    override fun onDestroy() {
        super.onDestroy()
        Logd(TAG) { "onDestroy called" }
    }
}