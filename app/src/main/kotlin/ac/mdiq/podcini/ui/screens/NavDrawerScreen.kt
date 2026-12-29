package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.ui.compose.LocalShowMediaCovers
import ac.mdiq.podcini.storage.model.LibraryDestination
import androidx.compose.material3.NavigationDrawerItem
import ac.mdiq.podcini.R
import ac.mdiq.podcini.playback.activeTheatresCount
import ac.mdiq.podcini.playback.PlaybackService.Companion.playbackService
import ac.mdiq.podcini.storage.database.feedCountFlow
import ac.mdiq.podcini.storage.database.getEpisodesCount
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.DownloadResult
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.storage.model.ShareLog
import ac.mdiq.podcini.storage.model.SubscriptionLog
import ac.mdiq.podcini.storage.specs.EpisodeFilter
import ac.mdiq.podcini.ui.compose.CustomTextStyles
import ac.mdiq.podcini.ui.compose.textColor
import ac.mdiq.podcini.utils.Logd
import ac.mdiq.podcini.utils.NetworkUtils.imageLoader
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import io.github.xilinjia.krdb.query.Sort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "NavDrawerScreen"

data class FeedBrief(val id: Long, val title: String?, val imageUrl: String?)

val LocalDrawerController = staticCompositionLocalOf<DrawerController?> { null }
val LocalDrawerState = staticCompositionLocalOf<DrawerState> { error("DrawerState not provided") }

@Composable
fun NavDrawerScreen() {
    val lifecycleOwner = LocalLifecycleOwner.current
    val drawerCtrl = LocalDrawerController.current
    val drawerState = LocalDrawerState.current

    val feedBriefs = remember { mutableStateListOf<FeedBrief>() }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_CREATE -> { }
                Lifecycle.Event.ON_START -> { }
                Lifecycle.Event.ON_RESUME -> {}
                Lifecycle.Event.ON_STOP -> {}
                Lifecycle.Event.ON_DESTROY -> {}
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val theatresCount by activeTheatresCount.collectAsStateWithLifecycle()
    LaunchedEffect(drawerState.isOpen) {
        Logd(TAG) { "LaunchedEffect(drawerState.currentValue): ${drawerState.isOpen}" }
        if (drawerState.isOpen) withContext(Dispatchers.IO) {
            navMap[Screens.Library.name]?.count = feedCountFlow.value
            navMap[Screens.Facets.name]?.count = getEpisodesCount(EpisodeFilter(""))
            navMap[Screens.Logs.name]?.count = realm.query(ShareLog::class).count().find().toInt() +
                    realm.query(SubscriptionLog::class).count().find().toInt() +
                    realm.query(DownloadResult::class).count().find().toInt()
            val feeds_ = realm.query(Feed::class).sort("lastPlayed", sortOrder = Sort.DESCENDING).limit(8).find()
            withContext(Dispatchers.Main) {
                feedBriefs.clear()
                for (f in feeds_) feedBriefs.add(FeedBrief(f.id, f.title, f.images.firstOrNull()?.href))
            }
        }
    }

    val windowSize = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val windowWidthDp = with(density) { windowSize.width.toDp() }
    val drawerWidth = min(350.dp,windowWidthDp * 0.7f)
    val myShape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)

    ModalDrawerSheet(modifier = Modifier.width(drawerWidth).border(1.dp, MaterialTheme.colorScheme.tertiary, myShape),
        drawerContainerColor = MaterialTheme.colorScheme.surface, drawerTonalElevation = 0.dp, drawerShape = myShape, windowInsets = WindowInsets.systemBars) {
        Column(modifier = Modifier.background(MaterialTheme.colorScheme.surface).padding(start = 10.dp, end = 5.dp, top = 10.dp, bottom = 10.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.app_name), modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.headlineSmall)
            val destinations = listOf(
                R.string.browse_tracks to LibraryDestination("music"),
                R.string.library_artists to LibraryDestination("creators", musicOnly = true),
                R.string.browse_albums to LibraryDestination("albums", musicOnly = true, grid = true),
                R.string.tags_label to LibraryDestination("tags", musicOnly = true),
                R.string.library_playlists to LibraryDestination("playlists"),
                R.string.folders_title to LibraryDestination("folders"),
            )
            for ((label, destination) in destinations) {
                NavigationDrawerItem(label = { Text(stringResource(label)) }, icon = { Icon(librarySectionIcon(destination.section), null) },
                    selected = destination.section == "music" && backStack.lastOrNull() == Music,
                    onClick = {
                        if (destination.section == "music") selectPrimary(Music, resetToRoot = true) else openLibrary(destination)
                        drawerCtrl?.close()
                    })
            }
            NavigationDrawerItem(label = { Text(stringResource(R.string.archive_history)) }, selected = false,
                icon = { Icon(painterResource(R.drawable.ic_history), null) }, onClick = { navTo(Facets(QuickAccess.History.name)); drawerCtrl?.close() })
            NavigationDrawerItem(label = { Text(stringResource(R.string.download_queue_title)) }, selected = false,
                icon = { Icon(painterResource(R.drawable.ic_download), null) }, onClick = { navTo(DownloadTransfers); drawerCtrl?.close() })
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            for (nav in navMap.entries) {
                NavigationDrawerItem(label = { Text(stringResource(nav.value.nameRes)) },
                    icon = { Icon(painterResource(nav.value.iconRes), null) },
                    badge = { if (nav.value.count > 0) Text(nav.value.count.toString()) },
                    selected = backStack.lastOrNull() == nav.value.navKey,
                    onClick = {
                        if (nav.key == Screens.Library.name) feedIdsToUse = listOf()
                        if (nav.value.navKey in listOf(Listen, Library, Podcasts, Search)) selectPrimary(nav.value.navKey, fromPrimaryNavigation = true)
                        else navTo(nav.value.navKey, PopMode.Clear)
                        drawerCtrl?.close()
                    })
            }
            HorizontalDivider(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 10.dp).fillMaxWidth().clickable {
                ac.mdiq.podcini.ui.screens.prefscreens.pfBackStack.apply {
                    clear()
                    add(ac.mdiq.podcini.ui.screens.prefscreens.PFNav.Portal)
                }
                navTo(Settings, PopMode.Clear)
                drawerCtrl?.close()
            }) {
                Icon(imageVector = ImageVector.vectorResource(R.drawable.ic_settings), tint = textColor, contentDescription = stringResource(R.string.archive_settings), modifier = Modifier.padding(start = 10.dp))
                Text(stringResource(R.string.settings_label), color = textColor, style = CustomTextStyles.titleCustom, modifier = Modifier.padding(start = 20.dp))
                Spacer(Modifier.weight(1f))

            }
            HorizontalDivider(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp))
            for (f in feedBriefs) {
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp).clickable {
                    navTo(FeedDetails(feedId=f.id))
                    drawerCtrl?.close()
                    psState = PSState.PartiallyExpanded
                }) {
                    if (LocalShowMediaCovers.current) AsyncImage(model = f.imageUrl, imageLoader = imageLoader, contentDescription = stringResource(R.string.ui_cover), placeholder = painterResource(R.drawable.ic_launcher_foreground), error = painterResource(R.drawable.ic_launcher_foreground), modifier = Modifier.width(40.dp).height(40.dp))
                    Text(f.title ?: stringResource(R.string.archive_no_title), color = textColor, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 10.dp))
                }
            }
            if (psState == PSState.Hidden) {
                Spacer(Modifier.height(50.dp))
                AsyncImage(model = R.drawable.teaser, contentDescription = stringResource(R.string.archive_open_player), contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxWidth().height(60.dp).clickable { psState = PSState.PartiallyExpanded })
            }
        }
    }
}

data class NavItem(val navKey: NavKey, val iconRes: Int, val nameRes: Int) {
    var count by mutableIntStateOf(0)
}

private val navMap: LinkedHashMap<String, NavItem> = linkedMapOf(
    Screens.Library.name to NavItem(Library, R.drawable.ic_library_shelf, R.string.library),
    "Listen" to NavItem(Listen, R.drawable.archive_headphones, R.string.archive_listen),
    "Podcasts" to NavItem(Podcasts, R.drawable.ic_podcast, R.string.library_podcasts),
    Screens.Facets.name to NavItem(Facets(), R.drawable.baseline_view_in_ar_24, R.string.facets),
    Screens.Search.name to NavItem(Search, R.drawable.ic_search, R.string.search_label),
    "Notifications" to NavItem(Notifications, R.drawable.ic_notifications, R.string.notice_title),
    Screens.Logs.name to NavItem(Logs, R.drawable.ic_history, R.string.logs_label),
    Screens.Statistics.name to NavItem(Statistics, R.drawable.ic_chart_box, R.string.statistics_label),
    Screens.FindFeeds.name to NavItem(FindFeeds, R.drawable.ic_add, R.string.add_feed_label),
)

interface DrawerController {
    fun isOpen(): Boolean
    fun open()
    fun close()
    fun toggle()
}
