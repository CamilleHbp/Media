package ac.mdiq.podcini.ui.screens

import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.TextButton

import ac.mdiq.podcini.ui.compose.ArchiveChoiceDialog

import ac.mdiq.podcini.utils.localizedString
import ac.mdiq.podcini.R
import ac.mdiq.podcini.ui.compose.ArchiveEmpty
import ac.mdiq.podcini.config.settings.MediaFilesTransporter
import ac.mdiq.podcini.shared.nowInMillis
import ac.mdiq.podcini.storage.database.appAttribsFlow
import ac.mdiq.podcini.storage.database.buildListInfo
import ac.mdiq.podcini.storage.database.feedsMap
import ac.mdiq.podcini.storage.database.getEpisodes
import ac.mdiq.podcini.storage.database.getEpisodesAsFlow
import ac.mdiq.podcini.storage.database.getEpisodesAsListFlow
import ac.mdiq.podcini.storage.database.getFeed
import ac.mdiq.podcini.storage.database.getFeedList
import ac.mdiq.podcini.storage.database.getHistoryAsFlow
import ac.mdiq.podcini.storage.database.inQueueEpisodeIdSet
import ac.mdiq.podcini.storage.database.queueToVirtual
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.database.runOnIOScope
import ac.mdiq.podcini.storage.database.upsert
import ac.mdiq.podcini.storage.database.upsertBlk
import ac.mdiq.podcini.storage.model.ARCHIVED_VOLUME_ID
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.FROZEN_VOLUME_ID
import ac.mdiq.podcini.storage.model.FacetsPrefs
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.storage.specs.EpisodeFilter
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder.Companion.reorderWith
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder.Companion.sortPairOf
import ac.mdiq.podcini.storage.specs.EpisodeState
import ac.mdiq.podcini.storage.utils.UnifiedFile
import ac.mdiq.podcini.storage.utils.mediaDir
import ac.mdiq.podcini.ui.actions.ButtonTypes
import ac.mdiq.podcini.ui.actions.SwipeActions
import ac.mdiq.podcini.ui.compose.AssociatedFeedsGrid
import ac.mdiq.podcini.ui.compose.ConfirmDialog
import ac.mdiq.podcini.ui.compose.DatesFilterDialog
import ac.mdiq.podcini.ui.compose.EpisodeLazyColumn
import ac.mdiq.podcini.ui.compose.EpisodeScreen
import ac.mdiq.podcini.ui.compose.EpisodeSortDialog
import ac.mdiq.podcini.ui.compose.EpisodesFilterDialog
import ac.mdiq.podcini.ui.compose.EpisodeListInfoBar
import ac.mdiq.podcini.ui.compose.StatusRowMode
import ac.mdiq.podcini.ui.compose.borderColor
import ac.mdiq.podcini.ui.compose.episodeForInfo
import ac.mdiq.podcini.ui.compose.filterChipBorder
import ac.mdiq.podcini.ui.compose.textColor
import ac.mdiq.podcini.utils.Logd
import ac.mdiq.podcini.utils.Logt
import ac.mdiq.podcini.utils.timeIt
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.xilinjia.krdb.notifications.DeletedObject
import io.github.xilinjia.krdb.notifications.InitialObject
import io.github.xilinjia.krdb.notifications.PendingObject
import io.github.xilinjia.krdb.notifications.SingleQueryChange
import io.github.xilinjia.krdb.notifications.UpdatedObject
import io.github.xilinjia.krdb.query.RealmQuery
import io.ktor.http.decodeURLQueryComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class QuickAccess {
    New, Planned, Repeats, Due, Liked, Todos, Timers, Commented, Tagged, Recorded, Queued, Downloaded, Captions, Transcript, History, Archived, Frozen, All, Custom, None;

    val labelRes: Int get() = when (this) {
        New -> R.string.browse_new
        Planned -> R.string.browse_planned
        Repeats -> R.string.browse_repeats
        Due -> R.string.browse_due
        Liked -> R.string.browse_liked
        Todos -> R.string.browse_todos
        Timers -> R.string.browse_timers
        Commented -> R.string.browse_commented
        Tagged -> R.string.browse_tagged
        Recorded -> R.string.browse_recorded
        Queued -> R.string.browse_queued
        Downloaded -> R.string.browse_downloaded
        Captions -> R.string.browse_captions
        Transcript -> R.string.browse_transcript
        History -> R.string.browse_history
        Archived -> R.string.browse_archived
        Frozen -> R.string.browse_frozen
        All -> R.string.browse_all
        Custom -> R.string.browse_custom
        None -> R.string.browse_none
    }
}

var facetsMode by mutableStateOf(QuickAccess.None)

var facetsCustomTag by mutableStateOf("")

var facetsCustomQuery: RealmQuery<Episode> = realm.query(Episode::class)

private val TAG = Screens.Facets.name

class FacetsVM(modeName_: String): ViewModel() {
    val modeName = modeName_

    var tag = TAG+QuickAccess.entries[0]

    var facetsPrefsJob: Job? by mutableStateOf(null)
    var facetsPrefs: FacetsPrefs = realm.query(FacetsPrefs::class).query("id == 0").first().find() ?: upsertBlk(FacetsPrefs()) {}

    var listIdentity by mutableStateOf("")

    var infoBarText by mutableStateOf("")
    val filterButtonColor = mutableStateOf(Color.White)

    var showFeeds by mutableStateOf(false)

    val spinnerTexts by mutableStateOf(QuickAccess.entries.filter { it != QuickAccess.None }.map { it.name })
    var curIndex by mutableIntStateOf(0)

    var historyStartDate by mutableLongStateOf(0L)
    var historyEndDate by mutableLongStateOf(nowInMillis())

    var progressing by mutableStateOf(false)

    var incSortConds = listOf<EpisodeSortOrder>()

    private var _sortOrder = mutableStateOf(EpisodeSortOrder.fromCode(facetsPrefs.sortCodesMap[facetsMode.name] ?: EpisodeSortOrder.DATE_DESC.code))
    internal var sortOrder: EpisodeSortOrder
        get() = _sortOrder.value
        set(s) {
            _sortOrder.value = s
            upsertBlk(facetsPrefs) { it.sortCodesMap[facetsMode.name] = s.code }
        }

    var filterChanged by mutableIntStateOf(0)
    var filter: EpisodeFilter
        get() = EpisodeFilter(facetsPrefs.filtersMap[facetsMode.name] ?: "", andOr = facetsPrefs.filtersMap["${facetsMode.name}.join"] ?: "AND").apply {
            durationFloor = facetsPrefs.filtersMap["${facetsMode.name}.floor"]?.toIntOrNull() ?: 0
            durationCeiling = facetsPrefs.filtersMap["${facetsMode.name}.ceiling"]?.toIntOrNull() ?: Int.MAX_VALUE
            titleText = facetsPrefs.filtersMap["${facetsMode.name}.title"].orEmpty()
        }
        set(f) {
            facetsPrefs = upsertBlk(facetsPrefs) {
                it.filtersMap[facetsMode.name] = f.encode()
                it.filtersMap["${facetsMode.name}.join"] = f.andOr
                it.filtersMap["${facetsMode.name}.floor"] = f.durationFloor.toString()
                it.filtersMap["${facetsMode.name}.ceiling"] = f.durationCeiling.toString()
                it.filtersMap["${facetsMode.name}.title"] = f.titleText
            }
        }

    suspend fun updateToolbar(episodes: List<Episode>) {
        Logd(TAG) { "updateToolbar" }
        withContext(Dispatchers.IO) {
            var info = buildListInfo(episodes)
            if (facetsMode == QuickAccess.Downloaded && episodes.isNotEmpty()) {
                var sizeMB: Long = 0
                for (item in episodes) sizeMB += item.size
                info += " • " + (sizeMB / 1000000) + " MB"
            }
            withContext(Dispatchers.Main) {
                val isFiltered = filter.propertySet.isNotEmpty()
                filterButtonColor.value = if (isFiltered) Color.Green else Color.White
                infoBarText = info
            }
        }
    }

    private fun buildFlow(): Flow<List<Episode>> {
        Logd(TAG) { "buildFlow() called" }
        listIdentity = "Facets.${facetsMode.name}"
        incSortConds = listOf()
        val realmFlow = when (facetsMode) {
            QuickAccess.New -> {
                listIdentity += ".${sortOrder.name}"
                getEpisodesAsFlow(EpisodeFilter(EpisodeFilter.States.NEW.name).add(filter), sortOrder).map { it.list }
            }
            QuickAccess.Planned -> {
                listIdentity += ".${sortOrder.name}"
                incSortConds = listOf(EpisodeSortOrder.FEED_TITLE_ASC, EpisodeSortOrder.FEED_TITLE_DESC, EpisodeSortOrder.FEED_SCORE_ASC, EpisodeSortOrder.FEED_SCORE_DESC, EpisodeSortOrder.FEED_SCORE_COUNT_ASC, EpisodeSortOrder.FEED_SCORE_COUNT_DESC)
                getEpisodesAsListFlow(EpisodeFilter(EpisodeFilter.States.SOON.name, EpisodeFilter.States.LATER.name).add(filter), sortOrder)
            }
            QuickAccess.Repeats -> {
                listIdentity += ".${sortOrder.name}"
                incSortConds = listOf(EpisodeSortOrder.FEED_TITLE_ASC, EpisodeSortOrder.FEED_TITLE_DESC, EpisodeSortOrder.FEED_SCORE_ASC, EpisodeSortOrder.FEED_SCORE_DESC, EpisodeSortOrder.FEED_SCORE_COUNT_ASC, EpisodeSortOrder.FEED_SCORE_COUNT_DESC)
                getEpisodesAsListFlow(EpisodeFilter(EpisodeFilter.States.AGAIN.name, EpisodeFilter.States.FOREVER.name).add(filter), sortOrder)
            }
            QuickAccess.Due -> {
                listIdentity += ".${sortOrder.name}"
                val time = nowInMillis()
                incSortConds = listOf(EpisodeSortOrder.FEED_TITLE_ASC, EpisodeSortOrder.FEED_TITLE_DESC, EpisodeSortOrder.FEED_SCORE_ASC, EpisodeSortOrder.FEED_SCORE_DESC, EpisodeSortOrder.FEED_SCORE_COUNT_ASC, EpisodeSortOrder.FEED_SCORE_COUNT_DESC)
                realm.query(Episode::class).query("playState == ${EpisodeState.AGAIN.code} OR playState == ${EpisodeState.FOREVER.code}").query("repeatTime <= $time").asFlow().map { result ->
                    val list = result.list.toMutableList()
                    list.reorderWith(sortOrder)
                    list.toMutableList()
                }
            }
            QuickAccess.Liked -> {
                listIdentity += ".${sortOrder.name}"
                incSortConds = listOf(EpisodeSortOrder.FEED_TITLE_ASC, EpisodeSortOrder.FEED_TITLE_DESC, EpisodeSortOrder.FEED_SCORE_ASC, EpisodeSortOrder.FEED_SCORE_DESC, EpisodeSortOrder.FEED_SCORE_COUNT_ASC, EpisodeSortOrder.FEED_SCORE_COUNT_DESC)
                getEpisodesAsListFlow(EpisodeFilter(EpisodeFilter.States.good.name, EpisodeFilter.States.superb.name).add(filter), sortOrder)
            }
            QuickAccess.Commented -> {
                listIdentity += ".${sortOrder.name}"
                incSortConds = listOf(EpisodeSortOrder.FEED_TITLE_ASC, EpisodeSortOrder.FEED_TITLE_DESC, EpisodeSortOrder.FEED_SCORE_ASC, EpisodeSortOrder.FEED_SCORE_DESC, EpisodeSortOrder.FEED_SCORE_COUNT_ASC, EpisodeSortOrder.FEED_SCORE_COUNT_DESC)
                getEpisodesAsListFlow(EpisodeFilter(EpisodeFilter.States.has_comments.name).add(filter), sortOrder)
            }
            QuickAccess.Tagged -> {
                listIdentity += ".${sortOrder.name}"
                incSortConds = listOf(EpisodeSortOrder.FEED_TITLE_ASC, EpisodeSortOrder.FEED_TITLE_DESC, EpisodeSortOrder.FEED_SCORE_ASC, EpisodeSortOrder.FEED_SCORE_DESC, EpisodeSortOrder.FEED_SCORE_COUNT_ASC, EpisodeSortOrder.FEED_SCORE_COUNT_DESC)
                getEpisodesAsListFlow(EpisodeFilter(EpisodeFilter.States.tagged.name).add(filter), sortOrder)
            }
            QuickAccess.Timers -> {
                listIdentity += ".${sortOrder.name}"
                val time = nowInMillis()
                val ids = appAttribsFlow!!.value.timetable.filter { it.triggerTime > time }.map { it.episodeId }
                runOnIOScope { upsert(appAttribsFlow!!.value) { it.timetable.removeAll { timer -> timer.triggerTime < time } } }
                incSortConds = listOf(EpisodeSortOrder.FEED_TITLE_ASC, EpisodeSortOrder.FEED_TITLE_DESC, EpisodeSortOrder.FEED_SCORE_ASC, EpisodeSortOrder.FEED_SCORE_DESC, EpisodeSortOrder.FEED_SCORE_COUNT_ASC, EpisodeSortOrder.FEED_SCORE_COUNT_DESC)
                realm.query(Episode::class).query("id IN $0", ids).asFlow().map { result ->
                    val list = result.list.toMutableList()
                    list.reorderWith(sortOrder)
                    list.toMutableList()
                }
            }
            QuickAccess.Todos -> {
                listIdentity += ".${sortOrder.name}"
                incSortConds = listOf(EpisodeSortOrder.FEED_TITLE_ASC, EpisodeSortOrder.FEED_TITLE_DESC, EpisodeSortOrder.FEED_SCORE_ASC, EpisodeSortOrder.FEED_SCORE_DESC, EpisodeSortOrder.FEED_SCORE_COUNT_ASC, EpisodeSortOrder.FEED_SCORE_COUNT_DESC)
                getEpisodesAsListFlow(EpisodeFilter(EpisodeFilter.States.has_todos.name).add(filter), sortOrder)
            }
            QuickAccess.Recorded -> {
                listIdentity += ".${sortOrder.name}"
                incSortConds = listOf(EpisodeSortOrder.FEED_TITLE_ASC, EpisodeSortOrder.FEED_TITLE_DESC, EpisodeSortOrder.FEED_SCORE_ASC, EpisodeSortOrder.FEED_SCORE_DESC, EpisodeSortOrder.FEED_SCORE_COUNT_ASC, EpisodeSortOrder.FEED_SCORE_COUNT_DESC)
                getEpisodesAsListFlow(EpisodeFilter(EpisodeFilter.States.has_clips.name, EpisodeFilter.States.has_marks.name, andOr = "OR"), sortOrder)
            }
            QuickAccess.Captions -> {
                listIdentity += ".${sortOrder.name}"
                incSortConds = listOf(EpisodeSortOrder.FEED_TITLE_ASC, EpisodeSortOrder.FEED_TITLE_DESC, EpisodeSortOrder.FEED_SCORE_ASC, EpisodeSortOrder.FEED_SCORE_DESC, EpisodeSortOrder.FEED_SCORE_COUNT_ASC, EpisodeSortOrder.FEED_SCORE_COUNT_DESC)
                getEpisodesAsListFlow(EpisodeFilter(EpisodeFilter.States.has_captions.name), sortOrder)
            }
            QuickAccess.Transcript -> {
                listIdentity += ".${sortOrder.name}"
                incSortConds = listOf(EpisodeSortOrder.FEED_TITLE_ASC, EpisodeSortOrder.FEED_TITLE_DESC, EpisodeSortOrder.FEED_SCORE_ASC, EpisodeSortOrder.FEED_SCORE_DESC, EpisodeSortOrder.FEED_SCORE_COUNT_ASC, EpisodeSortOrder.FEED_SCORE_COUNT_DESC)
                getEpisodesAsListFlow(EpisodeFilter(EpisodeFilter.States.has_transcript.name), sortOrder)
            }
            QuickAccess.Queued -> {
                val qstr = EpisodeFilter(EpisodeFilter.States.QUEUE.name).add(filter).queryString()
                val ids = inQueueEpisodeIdSet()
                listIdentity += ".${sortOrder.name}"
                incSortConds = listOf(EpisodeSortOrder.FEED_TITLE_ASC, EpisodeSortOrder.FEED_TITLE_DESC, EpisodeSortOrder.FEED_SCORE_ASC, EpisodeSortOrder.FEED_SCORE_DESC, EpisodeSortOrder.FEED_SCORE_COUNT_ASC, EpisodeSortOrder.FEED_SCORE_COUNT_DESC)
                realm.query(Episode::class).query("$qstr OR id IN $0", ids).asFlow().map { result ->
                    val list = result.list.toMutableList()
                    list.reorderWith(sortOrder)
                    list.toMutableList()
                }
            }
            QuickAccess.History -> {
                listIdentity += ".${historyStartDate}-${historyEndDate}"
                getHistoryAsFlow(start = historyStartDate, end = historyEndDate, filter = filter).map { it.list }
            }
            QuickAccess.Archived -> {
                listIdentity += ".${sortOrder.name}"
                val archFeeds = getFeedList("volumeId == $ARCHIVED_VOLUME_ID")
                val sortPair = sortPairOf(sortOrder)
                realm.query(Episode::class).query("feedId IN $0", archFeeds.map { it.id }).sort(sortPair).asFlow().map { it.list }
            }
            QuickAccess.Frozen -> {
                listIdentity += ".${sortOrder.name}"
                val archFeeds = getFeedList("volumeId == $FROZEN_VOLUME_ID")
                val sortPair = sortPairOf(sortOrder)
                realm.query(Episode::class).query("feedId IN $0", archFeeds.map { it.id }).sort(sortPair).asFlow().map { it.list }
            }
            QuickAccess.Downloaded -> {
                listIdentity += ".${sortOrder.name}"
                incSortConds = listOf(EpisodeSortOrder.FEED_TITLE_ASC, EpisodeSortOrder.FEED_TITLE_DESC, EpisodeSortOrder.FEED_SCORE_ASC, EpisodeSortOrder.FEED_SCORE_DESC, EpisodeSortOrder.FEED_SCORE_COUNT_ASC, EpisodeSortOrder.FEED_SCORE_COUNT_DESC)
                getEpisodesAsListFlow(EpisodeFilter(EpisodeFilter.States.downloaded.name).add(filter), sortOrder)
            }
            QuickAccess.Custom -> {
                if (facetsCustomTag.isNotBlank()) {
                    listIdentity += ".${sortOrder.name}"
                    incSortConds = listOf(EpisodeSortOrder.FEED_TITLE_ASC, EpisodeSortOrder.FEED_TITLE_DESC, EpisodeSortOrder.FEED_SCORE_ASC, EpisodeSortOrder.FEED_SCORE_DESC, EpisodeSortOrder.FEED_SCORE_COUNT_ASC, EpisodeSortOrder.FEED_SCORE_COUNT_DESC)
                    facetsCustomQuery.query(filter.queryString()).asFlow().map { result ->
                        val list = result.list.toMutableList()
                        list.reorderWith(sortOrder)
                        list.toMutableList()
                    }
                } else facetsCustomQuery.query("id == 0").asFlow().map { it.list }
            }
            else -> {   // All or None
                listIdentity += ".${sortOrder.name}"
                getEpisodesAsFlow(filter, sortOrder).map { it.list }
            }
        }
        return realmFlow
    }

    val episodesFlow: StateFlow<List<Episode>> = snapshotFlow { listOf(facetsMode, filterChanged, sortOrder, historyStartDate, historyEndDate) }.distinctUntilChanged().flatMapLatest { buildFlow() }
        .distinctUntilChanged().stateIn(scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = emptyList())

    val feedsAssFlow: StateFlow<List<Feed>> = combine(episodesFlow, snapshotFlow { showFeeds }) { episodes, showFeeds -> Pair(episodes, showFeeds) }.distinctUntilChanged().flatMapLatest { (episodes, showFeeds) ->
        if (!showFeeds) updateToolbar(episodes)
        when {
            !showFeeds -> emptyFlow()
            facetsMode == QuickAccess.All -> realm.query(Feed::class).asFlow().map { it.list }
            else -> episodesFlow.map { episodes -> episodes.mapNotNull { it.feed }.distinctBy { it.id } }
        }
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun clearHistory() : Job {
        Logd(TAG) { "clearHistory called" }
        return runOnIOScope {
            progressing = true
            while (realm.query(Episode::class).query("playbackCompletionTime > 0 || lastPlayedTime > 0").count().find() > 0) {
                realm.write {
                    val episodes_ = query(Episode::class).query("playbackCompletionTime > 0 || lastPlayedTime > 0").find()
                    for (e in episodes_) {
                        e.playbackCompletionTime = 0L
                        e.lastPlayedTime = 0
                    }
                }
            }
            Logt(TAG, localizedString(R.string.message_history_cleared))
            withContext(Dispatchers.Main) { progressing = false }
        }
    }

    fun reconcile() {
        val nameEpisodeMap: MutableMap<String, Episode> = mutableMapOf()
        val filesRemoved: MutableList<String> = mutableListOf()
        suspend fun traverse(srcFile: UnifiedFile) {
            val filename = srcFile.name
            if (srcFile.isDirectory()) {
                Logd(TAG) { "traverse folder title: $filename" }
                srcFile.listChildren().forEach { file -> traverse(file) }
            } else {
                Logd(TAG) { "traverse: ${srcFile.absPath} filename: $filename" }
                val episode = nameEpisodeMap.remove(filename)
                if (episode == null) {
                    Logd(TAG) { "traverse: error: episode not exist in map: $filename" }
                    filesRemoved.add(filename)
                    runOnIOScope { srcFile.delete() }
                    return
                }
                Logd(TAG) { "traverse found episode: ${episode.title}" }
            }
        }
        runOnIOScope {
            progressing = true
            nameEpisodeMap.clear()
            MediaFilesTransporter("").updateDB()    // TODO: check out, may run out of memory?
            var eList = getEpisodes(EpisodeFilter(facetsPrefs.filtersMap[QuickAccess.Downloaded.name] ?: EpisodeFilter.States.downloaded.name), sortOrder, copy=false)
            Logd(TAG) { "reconcile eList: ${eList.size}" }
            val feMap = eList.groupBy { it.feedId }.toMutableMap()
            val iterator = feMap.iterator()
            while (iterator.hasNext()) {
                val en = iterator.next()
                if (en.key == null) continue
                val f = getFeed(en.key!!) ?: continue
                if (f.isLocal) iterator.remove()
            }
            for (fid in feMap.keys) {
                val el = feMap[fid] ?: continue
                for (e in el) {
                    var fileUrl = e.fileUrl
                    Logd(TAG) { "reconcile e: ${e.title} [$fileUrl]" }
                    if (fileUrl.isNullOrBlank()) continue
                    Logd(TAG) { "reconcile: fileUrl: $fileUrl" }
                    fileUrl = fileUrl.substring(fileUrl.lastIndexOf('/') + 1).decodeURLQueryComponent()
                    Logd(TAG) { "reconcile: add to map: fileUrl: $fileUrl" }
                    nameEpisodeMap[fileUrl] = e
                }
            }
            eList = listOf()
            mediaDir.listChildren().forEach { file -> traverse(file) }
            Logd(TAG) { "reconcile: end, episodes missing file: ${nameEpisodeMap.size}" }
            if (nameEpisodeMap.isNotEmpty()) for (e in nameEpisodeMap.values) { upsertBlk(e) { it.fileUrl = null } }
            val count = nameEpisodeMap.size
            nameEpisodeMap.clear()
            Logt(TAG, localizedString(R.string.message_episodes_reconciled_nfiles_removed, (count).toString(), (filesRemoved.size).toString()))

            realm.write {
                val el = query(Episode::class, "feedId == nil").find()
                if (el.isNotEmpty()) {
                    val size = el.size
                    for (e in el) Logd(TAG) { "deleting ${e.title}" }
                    delete(el)
                    Logt(TAG, localizedString(R.string.message_reconcile_deleted_loose_episodes, (size).toString()))
                }
            }

            val ids = realm.query(Episode::class).find().mapNotNull { it.feedId }.toSet()
            for (id in ids) {
                val f = feedsMap[id]
                if (f == null) {
                    realm.write {
                        val el = query(Episode::class, "feedId == $id").find()
                        if (el.isNotEmpty()) {
                            val size = el.size
                            for (e in el) Logd(TAG) { "deleting ${e.title}" }
                            delete(el)
                            Logt(TAG, localizedString(R.string.message_reconcile_deleted_episodes_in_non_existent_feed, (size).toString(), (id).toString()))
                        }
                    }
                }
            }
            withContext(Dispatchers.Main) { progressing = false }
        }
    }

    init {
        timeIt("$TAG start of init")
        if (facetsPrefsJob == null) {
//            facetsPrefs = realm.query(FacetsPrefs::class).first().find() ?: upsertBlk(FacetsPrefs()) {}
            facetsPrefsJob = viewModelScope.launch(Dispatchers.IO) {
                val flow = realm.query(FacetsPrefs::class).first().asFlow()
                flow.collect { changes: SingleQueryChange<FacetsPrefs> ->
                    when (changes) {
                        is InitialObject -> facetsPrefs = changes.obj
                        is UpdatedObject -> facetsPrefs = changes.obj
                        is DeletedObject -> {}
                        is PendingObject -> {}
                    }
                }
            }
        }
        Logd(TAG) { "facetsMode: ${facetsMode.name} ${facetsPrefs.screenMode}" }
        when {
            modeName == QuickAccess.None.name -> {
                facetsMode = QuickAccess.entries.find { it.name == facetsPrefs.screenMode } ?: QuickAccess.New
                curIndex = facetsMode.ordinal
            }
            facetsMode != QuickAccess.Custom -> {
                if (modeName.isNotEmpty()) {
                    facetsMode = QuickAccess.entries.find { it.name == modeName } ?: QuickAccess.New
                    curIndex = facetsMode.ordinal
                } else {
                    curIndex = facetsPrefs.prefFacetsCurIndex
                    facetsMode = QuickAccess.valueOf(spinnerTexts[curIndex])
                }
                upsertBlk(facetsPrefs) { it.screenMode = facetsMode.name }
            }
            else -> curIndex = QuickAccess.Custom.ordinal
        }
        tag = TAG + QuickAccess.entries[curIndex]
        Logd(TAG) { "facetsMode 1: ${facetsMode.name} ${facetsPrefs.screenMode}" }
        timeIt("$TAG end of init")
    }

    override fun onCleared() {
        Logd(TAG) { "VM onCleared" }
        facetsPrefsJob?.cancel()
        facetsPrefsJob = null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FacetsScreen(modeName: String = "") {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context by rememberUpdatedState(LocalContext.current)
    val drawerController = LocalDrawerController.current

    val vm: FacetsVM = viewModel(key = modeName, factory = viewModelFactory { initializer { FacetsVM(modeName) } })

    var swipeActions by remember { mutableStateOf(SwipeActions(TAG+"_${facetsMode.name}")) }

    var actionButtonType by remember { mutableStateOf<ButtonTypes?>(null) }

    var showFilterDialog by remember { mutableStateOf(false) }
    var showSortDialog by remember { mutableStateOf(false) }
    var showDatesFilterDialog by remember { mutableStateOf(false) }
    val showClearHistoryDialog = remember { mutableStateOf(false) }
    var showChooseMode by remember { mutableStateOf(false) }

    val episodes by vm.episodesFlow.collectAsStateWithLifecycle()
    val feedsAssociated by vm.feedsAssFlow.collectAsStateWithLifecycle()
    val hasFilters = vm.filter.propertySet.isNotEmpty()
    val historyCount by remember {
        realm.query(Episode::class, "lastPlayedTime > 0 OR playbackCompletionTime > 0").count().asFlow()
    }.collectAsStateWithLifecycle(initialValue = 0L)

    fun resetSwipes() {
        swipeActions = SwipeActions("${TAG}_${facetsMode.name}")
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_CREATE -> resetSwipes()
                Lifecycle.Event.ON_START -> {}
                Lifecycle.Event.ON_STOP -> {}
                Lifecycle.Event.ON_DESTROY -> {}
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(vm.showFeeds, episodeForInfo) {
        if (vm.showFeeds || episodeForInfo != null) handleBackSubScreens.add(TAG)
        else handleBackSubScreens.remove(TAG)
        onDispose { handleBackSubScreens.remove(TAG) }
    }

    BackHandler(enabled = handleBackSubScreens.contains(TAG)) {
        if (episodeForInfo != null) episodeForInfo = null
        else vm.showFeeds = false
    }

    @Composable
    fun TopBar() {
        var expanded by remember { mutableStateOf(false) }
        Row(modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { navBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.archive_back)) }
            TextButton(onClick = { showChooseMode = true }, modifier = Modifier.weight(1f)) {
                Text(stringResource(facetsMode.labelRes), style = MaterialTheme.typography.titleLarge, maxLines = 2)
            }
            val feedsIconRes = remember(vm.showFeeds) { if (vm.showFeeds) R.drawable.baseline_list_alt_24 else R.drawable.baseline_dynamic_feed_24 }
            if (episodes.isNotEmpty() || vm.showFeeds) IconButton(onClick = { vm.showFeeds = !vm.showFeeds }) { Icon(imageVector = ImageVector.vectorResource(feedsIconRes), contentDescription = stringResource(R.string.archive_sources)) }
            if ((episodes.isNotEmpty() || hasFilters) && !vm.showFeeds && facetsMode !in listOf(QuickAccess.Recorded, QuickAccess.Captions, QuickAccess.Transcript, QuickAccess.Due, QuickAccess.Timers, QuickAccess.Archived, QuickAccess.Frozen)) IconButton(onClick = { showFilterDialog = true }) { Icon(imageVector = ImageVector.vectorResource(R.drawable.ic_filter), tint = if (vm.filterButtonColor.value == Color.White) textColor else vm.filterButtonColor.value, contentDescription = stringResource(R.string.filter)) }
            if (vm.showFeeds && feedsAssociated.isNotEmpty()) IconButton(onClick = {
                feedIdsToUse = feedsAssociated.map { it.id }
                navTo(Library)
            }) { Icon(imageVector = ImageVector.vectorResource(R.drawable.ic_subscriptions), contentDescription = stringResource(R.string.library)) }
            run {
                Box(modifier = Modifier.wrapContentSize(Alignment.TopEnd)) {
                    IconButton(onClick = { expanded = true }) { Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.archive_more)) }
                    DropdownMenu(expanded = expanded, border = BorderStroke(1.dp, borderColor), onDismissRequest = { expanded = false }) {
                        if (episodes.isNotEmpty() && facetsMode != QuickAccess.History && !vm.showFeeds) DropdownMenuItem(text = { Text(stringResource(R.string.archive_sort)) }, onClick = { expanded = false; showSortDialog = true })
                        DropdownMenuItem(text = { Text(stringResource(R.string.archive_search)) }, onClick = { expanded = false; navTo(Search) })
                        if (facetsMode == QuickAccess.History) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.between_dates)) }, onClick = {
                                showDatesFilterDialog = true
                                expanded = false
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.clear_history_label)) }, onClick = {
                                showClearHistoryDialog.value = true
                                expanded = false
                            })
                        }
                        if (facetsMode == QuickAccess.Downloaded) DropdownMenuItem(text = { Text(stringResource(R.string.reconcile_label)) }, onClick = {
                            vm.reconcile()
                            expanded = false
                        })
                        if (episodes.isNotEmpty() && facetsMode == QuickAccess.New) DropdownMenuItem(text = { Text(stringResource(R.string.clear_new_label)) }, onClick = {
                            vm.progressing = true
                            runOnIOScope {
                                realm.write { for (e in episodes) if (e.playState == EpisodeState.NEW.code) findLatest(e)?.setPlayState(EpisodeState.UNPLAYED) }
                                Logt(TAG, localizedString(R.string.message_new_items_cleared))
                                withContext(Dispatchers.Main) { vm.progressing = false }
                                resetSwipes()
                            }
                            expanded = false
                        })
                    }
                }
            }
        }
    }

    @Composable
    fun OpenDialogs() {
        fun filtersDisabled(): MutableSet<EpisodeFilter.EpisodesFilterGroup> {
            return if (facetsMode == QuickAccess.Downloaded) mutableSetOf(EpisodeFilter.EpisodesFilterGroup.DOWNLOADED)
            else mutableSetOf()
        }
        if (showFilterDialog) EpisodesFilterDialog(filter_ = vm.filter, disabledSet = filtersDisabled(), preview = facetsMode in listOf(QuickAccess.All, QuickAccess.None), showAndOr = facetsMode in listOf(QuickAccess.All, QuickAccess.Custom), onDismiss = { showFilterDialog = false }) { filter ->
            Logd(TAG) { "EpisodesFilterDialog cb: filter: ${filter.propertySet}" }
            vm.filter = filter
            vm.filterChanged++
            resetSwipes()
        }
        if (showSortDialog) EpisodeSortDialog(initOrder = vm.sortOrder, includeConditionals = vm.incSortConds , onDismiss = { showSortDialog = false }) { order ->
            Logd(TAG) { "EpisodeSortDialog order: $order" }
            if (order != null) {
                vm.sortOrder = order
                resetSwipes()
            }
        }
        swipeActions.ActionOptionsDialog()
        ConfirmDialog(titleRes = R.string.clear_history_label, message = stringResource(R.string.clear_playback_history_msg), showDialog = showClearHistoryDialog) { vm.clearHistory() }
        if (showDatesFilterDialog) DatesFilterDialog(oldestDate = 0L, onDismiss = { showDatesFilterDialog = false} ) { timeFilterFrom, timeFilterTo ->
            vm.historyStartDate = timeFilterFrom
            vm.historyEndDate = timeFilterTo
        }

        @Composable
        fun ChooseMode() {
        ArchiveChoiceDialog(stringResource(R.string.ux_choose_view), vm.spinnerTexts.map { stringResource(QuickAccess.valueOf(it).labelRes) }, vm.curIndex,
            onDismiss = { showChooseMode = false }) { index ->
                vm.curIndex = index
                facetsMode = QuickAccess.valueOf(vm.spinnerTexts[index])
                vm.tag = TAG + facetsMode
                upsertBlk(vm.facetsPrefs) { it.prefFacetsCurIndex = index; it.screenMode = facetsMode.name }
                actionButtonType = if (facetsMode == QuickAccess.Downloaded) ButtonTypes.DELETE else null
                resetSwipes()
                showChooseMode = false
            }
    }
        if (showChooseMode) ChooseMode()
    }

    OpenDialogs()

    val lazyListState = rememberLazyListState()

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(topBar = { TopBar() }) { innerPadding ->
            if (vm.showFeeds) Box(modifier = Modifier.padding(innerPadding).fillMaxSize().background(MaterialTheme.colorScheme.surface)) { AssociatedFeedsGrid(feedsAssociated) }
            else Column(modifier = Modifier.padding(innerPadding).fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                val statusMode = remember(facetsMode) {
                    when (facetsMode) {
                        QuickAccess.Commented -> StatusRowMode.Comment
                        QuickAccess.Tagged -> StatusRowMode.Tags
                        QuickAccess.Todos -> StatusRowMode.Todos
                        else -> StatusRowMode.Normal
                    }
                }
                val info = remember(vm.infoBarText, vm.progressing, facetsMode) {
                    (if (facetsMode == QuickAccess.Custom) "$facetsCustomTag | " else "") + vm.infoBarText + (if (vm.progressing) " - ${context.getString(R.string.progressing_label)}" else "")
                }
                EpisodeListInfoBar(episodes, info, swipeActions)
                if (episodes.isEmpty()) {
                    when {
                        hasFilters -> ArchiveEmpty(R.string.archive_no_filter_matches, R.string.archive_no_filter_matches_body, R.string.archive_clear_filters) {
                            vm.filter = EpisodeFilter("")
                            vm.filterChanged++
                        }
                        facetsMode == QuickAccess.History && historyCount > 0L -> ArchiveEmpty(R.string.archive_no_history_dates, R.string.archive_no_history_dates_body, R.string.between_dates) { showDatesFilterDialog = true }
                        else -> ArchiveEmpty(R.string.archive_empty_episode_list, R.string.archive_empty_episode_list_body, R.string.archive_browse_library) { selectPrimary(Library) }
                    }
                } else EpisodeLazyColumn(episodes, statusRowMode = statusMode, showActionButtons = facetsMode != QuickAccess.Commented, swipeActions = swipeActions, actionButtonType = actionButtonType, lazyListState = lazyListState, actionButtonCB = { e, type -> if (type in listOf(ButtonTypes.PLAY, ButtonTypes.PLAY_LOCAL, ButtonTypes.STREAM)) queueToVirtual(e, episodes, vm.listIdentity, vm.sortOrder) })
            }
        }
        if (episodeForInfo != null) EpisodeScreen(episodeForInfo!!, listFlow = vm.episodesFlow, allowOpenFeed = true)
    }
}
