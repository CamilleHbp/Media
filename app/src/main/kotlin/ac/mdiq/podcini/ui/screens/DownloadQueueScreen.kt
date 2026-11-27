package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.R
import ac.mdiq.podcini.sourcing.download.DownloadQueue
import ac.mdiq.podcini.sourcing.download.EpisodeAdrDLManager
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.database.runOnIOScope
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.ui.compose.ArchiveTopBar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun DownloadQueueScreen() {
    val entries by DownloadQueue.entries.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        ArchiveTopBar(stringResource(R.string.download_queue_title), back = true)
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.download_queue_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            val active = entries.count { it.progress != null }
            Text(stringResource(R.string.download_queue_summary, active, entries.size - active),
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.titleSmall)
            LazyColumn {
                items(entries.sortedBy { it.progress == null }, key = { it.id }) { entry ->
                    val title = entry.title.ifBlank { entry.url }
                    ListItem(headlineContent = { Text(title) }, supportingContent = {
                        val progress = entry.progress
                        if (progress == null) Text(stringResource(R.string.download_queue_waiting))
                        else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.download_queue_progress, progress))
                            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                        }
                    }, trailingContent = {
                        IconButton(onClick = {
                            runOnIOScope {
                                if (entry.id in DownloadQueue.pendingIds()) {
                                    realm.query(Episode::class, "id == $0", entry.id).first().find()?.let {
                                        EpisodeAdrDLManager.manager.cancel(it)
                                    }
                                }
                            }
                        }) { Icon(painterResource(R.drawable.ic_cancel), stringResource(R.string.episode_download_cancel, title)) }
                    })
                }
            }
        }
    }
}
