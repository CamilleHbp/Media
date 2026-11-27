package ac.mdiq.podcini.activity

import ac.mdiq.podcini.ui.compose.ArchiveChoiceDialog
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.withContext
import ac.mdiq.podcini.utils.UserError

import ac.mdiq.podcini.storage.model.displayName
import ac.mdiq.podcini.R
import androidx.compose.ui.res.stringResource
import ac.mdiq.podcini.playback.actQueueFlow
import ac.mdiq.podcini.receiver.PodciniWidget
import ac.mdiq.podcini.storage.database.queuesLive
import ac.mdiq.podcini.storage.model.toWidget
import ac.mdiq.podcini.ui.compose.AppThemes
import ac.mdiq.podcini.ui.compose.PodciniTheme
import ac.mdiq.podcini.ui.compose.filterChipBorder
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

class QueuePickerActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawableResource(android.R.color.transparent)

        ac.mdiq.podcini.config.AppConfig.whenInitialized(this) { onInitialized(savedInstanceState) }
    }

    private fun onInitialized(savedInstanceState: Bundle?) {

        setContent {
            PodciniTheme {
                var saving by remember { mutableStateOf(false) }
                if (saving) AlertDialog(onDismissRequest = {}, title = { Text(stringResource(R.string.ux_saving)) },
                    text = { LinearProgressIndicator(Modifier.fillMaxWidth()) }, confirmButton = {})
                else ArchiveChoiceDialog(stringResource(R.string.select_queue), queuesLive.map { it.displayName },
                    onDismiss = { finish() }) { index ->
                    val queue = queuesLive[index]
                    saving = true
                    lifecycleScope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                            val episodes = ac.mdiq.podcini.storage.database.playlistItems(queue).take(40).map { it.toWidget() }
                                            val json = Json.encodeToString(episodes)
                                            val manager = GlanceAppWidgetManager(this@QueuePickerActivity)
                                            val glanceIds = manager.getGlanceIds(PodciniWidget::class.java)
                                            glanceIds.forEach { glanceId ->
                                                updateAppWidgetState(this@QueuePickerActivity, PreferencesGlanceStateDefinition, glanceId) { prefs ->
                                                    prefs.toMutablePreferences().apply {
                                                        this[longPreferencesKey("queue_id")] = queue.id
                                                        this[stringPreferencesKey("queue_name")] = queue.displayName
                                                        this[intPreferencesKey("queue_size")] = queue.size()
                                                        this[stringPreferencesKey("episodes")] = json
                                                        this[stringPreferencesKey("update_type")] = "queue"
                                                    }
                                                }
                                            }
                                            PodciniWidget().updateAll(this@QueuePickerActivity)
                            }
                            finish()
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e
                        } catch (e: Exception) { UserError.Save.report("QueuePickerActivity", e)
                        } finally { saving = false }
                    }
                }
            }
        }
    }
}