package ac.mdiq.podcini.ui.compose

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

private const val SHOW_MUSIC_LYRICS = "show_music_lyrics"
private const val EXPANDED = "expanded"

/** Shared preference for the player, independent of the screen or activity hosting it. */
internal class PlayerControlsState(private val preferences: SharedPreferences) {
    var expanded by mutableStateOf(preferences.getBoolean(EXPANDED, true))
        private set

    var showMusicLyrics by mutableStateOf(preferences.getBoolean(SHOW_MUSIC_LYRICS, true))
        private set

    fun updateMusicLyrics(value: Boolean) {
        showMusicLyrics = value
        preferences.edit().putBoolean(SHOW_MUSIC_LYRICS, value).apply()
    }

    var dismissedEpisodeId by mutableStateOf<Long?>(null)
        private set

    fun dismiss(episodeId: Long) { dismissedEpisodeId = episodeId }

    fun restoreDismissedPlayer() {
        if (dismissedEpisodeId != null) {
            dismissedEpisodeId = null
            updateExpanded(true)
        }
    }

    fun updateExpanded(value: Boolean) {
        expanded = value
        preferences.edit().putBoolean(EXPANDED, value).apply()
    }

    fun refresh() {
        expanded = preferences.getBoolean(EXPANDED, true)
        showMusicLyrics = preferences.getBoolean(SHOW_MUSIC_LYRICS, true)
    }
}

internal val LocalPlayerControls = staticCompositionLocalOf<PlayerControlsState?> { null }

@Composable
internal fun rememberPlayerControlsState(): PlayerControlsState {
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) { context.getSharedPreferences("player_controls", Context.MODE_PRIVATE) }
    val state = remember(preferences) { PlayerControlsState(preferences) }
    DisposableEffect(preferences, state) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == EXPANDED || key == SHOW_MUSIC_LYRICS || key == null) state.refresh() }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        state.refresh()
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state
}
