package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.vectorResource

// One bounded set per list. VectorPainter caches its raster; a painter per lazy item
// otherwise rasterizes and uploads the same icon again as each row enters the viewport.
internal val LocalEpisodeRowPainters = staticCompositionLocalOf<Map<Int, Painter>> { emptyMap() }

@Composable
internal fun rememberEpisodeRowPainters(): Map<Int, Painter> {
    val headphones = rememberVectorPainter(ImageVector.vectorResource(R.drawable.archive_headphones))
    val play = rememberVectorPainter(ImageVector.vectorResource(R.drawable.ic_play_24dp))
    val pause = rememberVectorPainter(ImageVector.vectorResource(R.drawable.ic_pause))
    val downloaded = rememberVectorPainter(ImageVector.vectorResource(R.drawable.ic_downloaded))
    val waiting = rememberVectorPainter(ImageVector.vectorResource(R.drawable.baseline_watch_later_24))
    val cancel = rememberVectorPainter(ImageVector.vectorResource(R.drawable.ic_cancel))
    val download = rememberVectorPainter(ImageVector.vectorResource(R.drawable.ic_download))
    val more = rememberVectorPainter(Icons.Default.MoreVert)
    return remember(headphones, play, pause, downloaded, waiting, cancel, download, more) {
        mapOf(R.drawable.archive_headphones to headphones, R.drawable.ic_play_24dp to play,
            R.drawable.ic_pause to pause, R.drawable.ic_downloaded to downloaded, R.drawable.baseline_watch_later_24 to waiting,
            R.drawable.ic_cancel to cancel, R.drawable.ic_download to download, 0 to more)
    }
}

@Composable
internal fun episodeRowPainter(resource: Int): Painter = LocalEpisodeRowPainters.current[resource]
    ?: if (resource == 0) rememberVectorPainter(Icons.Default.MoreVert) else painterResource(resource)
