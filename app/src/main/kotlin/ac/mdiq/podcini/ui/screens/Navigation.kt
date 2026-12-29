package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.database.allFeeds
import ac.mdiq.podcini.storage.database.appPrefsFlow
import ac.mdiq.podcini.ui.screens.DefaultPages.Companion.toNavKey
import ac.mdiq.podcini.ui.screens.prefscreens.PrefsScreen
import ac.mdiq.podcini.utils.Logd
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.navigation3.runtime.entryProvider
import kotlinx.serialization.Serializable

private const val TAG = "ScreensUtils"

val handleBackSubScreens = mutableStateSetOf<String>()

val backStack = mutableStateListOf(defaultNavKey)

private const val MAX_STACK = 10

enum class PopMode {
    None,
    UpTo,
    Clear
}

fun navTo(key: NavKey, popMode: PopMode = PopMode.None) {
    if (key == FindFeeds) { selectPrimary(Search); return }
    if (key in listOf(Listen, Music, Podcasts, Library, Search)) { selectPrimary(key); return }
    SearchSession.focusRequested = false
    if (popMode != PopMode.None) {
        val from = if (popMode == PopMode.UpTo) {
            val index = backStack.indexOfFirst { it.javaClass == key.javaClass }
            if (index >= 0) index else 0
        } else 0
        val toKeep = backStack.subList(from, backStack.size).filter { it::class in setOf(Library::class, Queues::class) }.toSet()
        backStack.subList(from, backStack.size).clear()
        backStack.addAll(toKeep)
    }
    if (backStack.lastOrNull() != key) backStack.add(key)
    if (backStack.size > MAX_STACK + 5) backStack.removeRange(0, 5)
}

fun navBack(): Boolean {
    if (backStack.size > 1) {
        backStack.removeLastOrNull()
        return true
    }
    return false
}

@Serializable
sealed class NavKey

@Serializable
data object Listen : NavKey()

@Serializable
data object Library : NavKey()

@Serializable
data object Podcasts : NavKey()

@Serializable
data object Music : NavKey()

@Serializable
data class Queues(val id: Long = -1L) : NavKey()

@Serializable
data class FeedDetails(val feedId: Long = -1L, val modeName: String = FeedScreenMode.List.name) : NavKey()

@Serializable
data object FeedsSettings : NavKey()

@Serializable
data class EpisodeInfo(val episodeId: Long = -1L) : NavKey()

@Serializable
data class Facets(val modeName: String = QuickAccess.None.name) : NavKey()

@Serializable
data object Search : NavKey()

@Serializable
data object AdvancedSearch : NavKey()

@Serializable
data object PodcastDirectories : NavKey()

@Serializable
data object TopChart : NavKey()

@Serializable
data class OnlineFeed(val url: String = "Error", val source: String = "", val shared: Boolean = false) : NavKey()

@Serializable
data object FindFeeds : NavKey()

@Serializable
data object Notifications : NavKey()
@Serializable
data object Diagnostics : NavKey()

@Serializable
data object Logs : NavKey()
@Serializable
data object DownloadLogs : NavKey()

@Serializable
data object DownloadTransfers : NavKey()

@Serializable
data object Statistics : NavKey()

@Serializable
data object Settings : NavKey()

val defaultNavKey: NavKey
    get() {
        if (allFeeds.isEmpty()) return Listen
        val value = appPrefsFlow!!.value.defaultPage
        Logd(TAG) { "get defaultScreen defaultPage: [$value]" }
        fun isValid(): Boolean = runCatching { Screens.valueOf(value) }.isSuccess
        if (value.isBlank() || !isValid()) return Listen
        Logd(TAG) { "get defaultScreen value: [$value]" }
        return toNavKey(value)
    }

@OptIn(ExperimentalMaterial3Api::class)
val myEntryProvider = entryProvider {
    entry<Listen>{ ListenScreen() }
    entry<Podcasts>{ UnifiedLibraryScreen("podcasts") }
    entry<Music>{ UnifiedLibraryScreen("music") }
    entry<Library>{ UnifiedLibraryScreen() }
    entry<Queues>{ k-> PlaylistScreen(k.id) }
    entry<FeedDetails>{ k-> FeedDetailsScreen(k.feedId, k.modeName) }
    entry<FeedsSettings>{ FeedsSettingsScreen() }
    entry<EpisodeInfo>{ k-> EpisodeInfoScreen(k.episodeId) }
    entry<Facets>{ k-> FacetsScreen(k.modeName) }
    entry<Search>{ UnifiedSearchScreen() }
    entry<AdvancedSearch>{ SearchScreen() }
    entry<PodcastDirectories>{ FindFeedsScreen() }
    entry<TopChart>{ TopChartScreen() }
    entry<OnlineFeed>{ k-> OnlineFeedScreen(k.url, k.source, k.shared) }
    entry<FindFeeds>{ UnifiedSearchScreen() }
    entry<DownloadTransfers>{ DownloadQueueScreen() }
    entry<Notifications>{ NotificationsScreen() }
    entry<Diagnostics>{ DiagnosticsScreen() }
    entry<Logs>{ LogsScreen() }
    entry<DownloadLogs>{ LogsScreen(initialMode = LogsModes.Downloads) }
    entry<Statistics>{ StatisticsScreen() }
    entry<Settings>{ PrefsScreen() }
}

enum class DefaultPages(val res: Int) {
    Listen(R.string.archive_listen),
    Podcasts(R.string.library_podcasts),
    Music(R.string.library_music),
    Library(R.string.library),
    Queues(R.string.queue_label),
    Facets(R.string.facets),
    OnlineSearch(R.string.archive_search),
    Statistics(R.string.statistics_label);

    companion object {
        @Suppress("RemoveRedundantQualifierName")
        fun toNavKey(p: String): NavKey {
            return when (p) {
                Podcasts.name -> ac.mdiq.podcini.ui.screens.Podcasts
                Music.name -> ac.mdiq.podcini.ui.screens.Music
                Listen.name -> ac.mdiq.podcini.ui.screens.Listen
                Library.name -> ac.mdiq.podcini.ui.screens.Library
                Queues.name -> Queues()
                Facets.name -> Facets()
                OnlineSearch.name, "Search", "FindFeeds" -> Search
                Statistics.name -> ac.mdiq.podcini.ui.screens.Statistics
                else -> ac.mdiq.podcini.ui.screens.Library
            }
        }
    }
}

enum class Screens {
    Listen,
    Music,
    Podcasts,
    Library,
    FeedDetails,
    FeedsSettings,
    Facets,
    EpisodeInfo,
    Queues,
    Search,
    FindFeeds,
    OnlineFeed,
    TopChart,
    Logs,
    Statistics,
    Settings
}

private val primaryStacks = mutableMapOf<NavKey, List<NavKey>>()
private var searchReturnDestination by androidx.compose.runtime.mutableStateOf<NavKey?>(null)

fun canReturnFromSearch(): Boolean = searchReturnDestination != null

fun returnFromSearch(): Boolean {
    val destination = searchReturnDestination ?: return false
    searchReturnDestination = null
    selectPrimary(destination)
    return true
}

fun primaryDestination(): NavKey {
    return backStack.lastOrNull { it == Listen || it == Music || it == Podcasts || it == Library || it == Search || it == FindFeeds }?.let { if (it == FindFeeds) Search else it }
        ?: when(backStack.firstOrNull()) { is FeedDetails, FeedsSettings, is Queues -> Podcasts; is OnlineFeed, TopChart, AdvancedSearch, PodcastDirectories -> Search; else -> Listen }
}

internal val browseTabResets = androidx.compose.runtime.mutableStateMapOf<String, Int>()

fun selectPrimary(destination: NavKey, resetToRoot: Boolean = false, fromPrimaryNavigation: Boolean = false) {
    if (destination == FindFeeds) { selectPrimary(Search, resetToRoot, fromPrimaryNavigation); return }
    if (destination == Library && resetToRoot) {
        LibraryBrowseRequest.destination = ac.mdiq.podcini.storage.model.LibraryDestination()
        LibraryBrowseRequest.revision++
    }
    SearchSession.focusRequested = destination == Search
    val current = primaryDestination()
    val returnToRoot = resetToRoot || (fromPrimaryNavigation && current == destination)
    if (returnToRoot && destination in listOf(Music, Podcasts)) {
        val section = if (destination == Music) "music" else "podcasts"
        browseTabResets[section] = (browseTabResets[section] ?: 0) + 1
    }
    if (fromPrimaryNavigation && destination == Search && current != Search && SearchSession.libraryOnly)
        requestEverywhereSearch(SearchSession.query, SearchSession.scope)
    if (fromPrimaryNavigation) searchReturnDestination = null
    else if (destination == Search && current != Search) searchReturnDestination = current
    ac.mdiq.podcini.ui.compose.episodeForInfo = null
    // An explicit Search entry always reaches the input, even if its tab last showed a preview.
    if (returnToRoot || destination == Search || destination == Library) primaryStacks.remove(destination)
    if (current == destination) {
        if (backStack.lastOrNull() != destination) { backStack.clear(); backStack.add(destination) }
        return
    }
    val rootIndex = backStack.indexOfLast { it == current }.coerceAtLeast(0)
    if (current == Library && rootIndex > 0) {
        // A restored Library overlay can still contain the caller's navigation history.
        val caller = backStack.take(rootIndex)
        val mediaRoot = caller.indexOfLast { it == Music || it == Podcasts }
        if (mediaRoot >= 0 && !(returnToRoot && caller[mediaRoot] == destination)) {
            primaryStacks[caller[mediaRoot]] = caller.drop(mediaRoot)
        }
    }
    if (current != Library) primaryStacks[current] = backStack.drop(rootIndex)
    if (destination == Library) {
        backStack.add(Library)
        return
    }
    backStack.clear()
    backStack.addAll(primaryStacks[destination] ?: listOf(destination))
}
