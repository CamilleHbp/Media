package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.config.settings.PreparedDatabaseRestore
import ac.mdiq.podcini.BuildConfig
import ac.mdiq.podcini.PodciniApp.Companion.appIOScope
import ac.mdiq.podcini.lyrics.isLocalRecording
import ac.mdiq.podcini.lyrics.manualLyricsKey
import ac.mdiq.podcini.storage.model.AppAttribs
import ac.mdiq.podcini.storage.model.AppPrefs
import ac.mdiq.podcini.storage.model.AutoDLEQ
import ac.mdiq.podcini.storage.model.CaptionCue
import ac.mdiq.podcini.storage.model.Chapter
import ac.mdiq.podcini.storage.model.CurrentState
import ac.mdiq.podcini.storage.model.DownloadResult
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.FacetsPrefs
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.storage.model.Image
import ac.mdiq.podcini.storage.model.PAFeed
import ac.mdiq.podcini.storage.model.PlayQueue
import ac.mdiq.podcini.storage.model.QueueEntry
import ac.mdiq.podcini.storage.model.ShareLog
import ac.mdiq.podcini.storage.model.SleepPrefs
import ac.mdiq.podcini.storage.model.SubscriptionLog
import ac.mdiq.podcini.storage.model.SubscriptionsPrefs
import ac.mdiq.podcini.storage.model.SyncPrefs
import ac.mdiq.podcini.storage.model.Timer
import ac.mdiq.podcini.storage.model.Todo
import ac.mdiq.podcini.storage.model.TranscriptMeta
import ac.mdiq.podcini.storage.model.Volume
import ac.mdiq.podcini.storage.model.FeedFunding
import ac.mdiq.podcini.storage.model.MediaTagState
import ac.mdiq.podcini.storage.model.TagUndo
import ac.mdiq.podcini.utils.Logd
import ac.mdiq.podcini.utils.Logs
import android.util.Log
import io.github.xilinjia.krdb.MutableRealm
import io.github.xilinjia.krdb.Realm
import io.github.xilinjia.krdb.RealmConfiguration
import io.github.xilinjia.krdb.UpdatePolicy
import io.github.xilinjia.krdb.dynamic.getNullableValue
import io.github.xilinjia.krdb.dynamic.getValue
import io.github.xilinjia.krdb.ext.isManaged
import io.github.xilinjia.krdb.ext.realmListOf
import io.github.xilinjia.krdb.types.EmbeddedRealmObject
import io.github.xilinjia.krdb.types.RealmObject
import io.github.xilinjia.krdb.types.TypedRealmObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.ContinuationInterceptor

val migrationStep = MutableStateFlow("")
val migrationProg = MutableStateFlow("")
val migrationInProgress = MutableStateFlow(false)

private const val TAG: String = "RealmDB"

val config: RealmConfiguration by lazy { createRealmConfiguration() }

/** The same schema and migrations are used to validate backups before installing them. */
fun createRealmConfiguration(directory: String? = null): RealmConfiguration =
    RealmConfiguration.Builder(schema = setOf(
        Volume::class,
        ac.mdiq.podcini.storage.model.LibraryFolder::class,
        ac.mdiq.podcini.storage.model.LibraryLocation::class,
        ac.mdiq.podcini.storage.model.LibraryFileMove::class,
        Feed::class,
        FeedFunding::class,
        AutoDLEQ::class,
        Episode::class,
        Image::class,
        CurrentState::class,
        PlayQueue::class,
        QueueEntry::class,
        DownloadResult::class,
        ShareLog::class,
        SubscriptionLog::class,
        Chapter::class,
        TranscriptMeta::class,
        CaptionCue::class,
        Todo::class,
        Timer::class,
        PAFeed::class,
        AppAttribs::class,
        AppPrefs::class,
        SubscriptionsPrefs::class,
        FacetsPrefs::class,
        SleepPrefs::class,
        SyncPrefs::class,
        ac.mdiq.podcini.lyrics.RecordingLyrics::class,
        MediaTagState::class,
        TagUndo::class,
    )).name("Podcini.realm").schemaVersion(185)
        .migration({ mContext ->
            // Backup validation uses a private directory and must not affect the startup screen.
            if (directory == null) migrationInProgress.value = true
            val oldRealm = mContext.oldRealm // old realm using the previous schema
            val newRealm = mContext.newRealm // new realm using the new schema
            if (oldRealm.schemaVersion() < 177) {
                // Existing sessions are snapshots; provenance alone is not a live link.
                newRealm.query("PlayQueue").find().forEach {
                    it.set("linkedPlaylistId", -1L)
                    it.set("previousLinkedPlaylistId", -1L)
                }
            }
            if (oldRealm.schemaVersion() < 173) {
                // Upstream 12.14.1 repair, also applied to existing fork databases.
                newRealm.query("Feed", "type == $0", "YOUTUBE").find().forEach { it.set("type", "YouTube") }
            }
            if (oldRealm.schemaVersion() < 169) {
                newRealm.query("AppPrefs").find().forEach { it.set("completionPercent", 97L) }
                newRealm.query("Episode").find().forEach { episode ->
                    // Older versions reset position on completion. Preserve the evidence still available.
                    val position = episode.getValue<Long>("position")
                    val duration = episode.getValue<Long>("duration")
                    val listened = episode.getValue<Long>("playedDuration").coerceIn(0, duration.coerceAtLeast(0))
                    episode.set("playedPosition", maxOf(position, listened))
                }
            }
            if (oldRealm.schemaVersion() < 167) {
                // Existing queues keep their previous circular playback behavior.
                newRealm.query("PlayQueue").find().forEach { it.set("repeatQueue", true) }
            }
            if (oldRealm.schemaVersion() < 157) {
                migrationStep.value = "migrating for 157"
                Log.d(TAG, "migrating DB from below 157")
                var feeds = oldRealm.query("Feed").find().toList()
                var count = 0
                migrationProg.value = "feeds $count/${feeds.size}"
                for (f in feeds) {
                    val id = f.getValue<Long>("id")
                    Log.d(TAG, "migrating feed: $id")
                    val fNew = newRealm.query("Feed", "id == $id").first().find()
                    if (fNew != null) {
                        val dleq = AutoDLEQ()
                        val filterStringADL = f.getValue<String>("filterStringADL")
                        dleq.filterStringADL = filterStringADL
                        val durationFloorADL = f.getValue<Long>("durationFloorADL")
                        dleq.durationFloorADL = durationFloorADL.toInt()
                        val durationCeilingADL = f.getValue<Long>("durationCeilingADL")
                        dleq.durationCeilingADL = durationCeilingADL.toInt()
                        val sortOrderCodeADL = f.getValue<Long>("sortOrderCodeADL")
                        dleq.sortOrderCodeADL = sortOrderCodeADL.toInt()
                        val autoDLInclude = f.getNullableValue<String>("autoDLInclude")
                        dleq.autoDLInclude = autoDLInclude
                        val autoDLExclude = f.getNullableValue<String>("autoDLExclude")
                        dleq.autoDLExclude = autoDLExclude
                        val autoDLMinDuration = f.getValue<Long>("autoDLMinDuration")
                        dleq.autoDLMinDuration = autoDLMinDuration.toInt()
                        val autoDLMaxDuration = f.getValue<Long>("autoDLMinDuration")
                        dleq.autoDLMaxDuration = autoDLMaxDuration.toInt()
                        val markExcludedPlayed = f.getValue<Boolean>("markExcludedPlayed")
                        dleq.markExcludedPlayed = markExcludedPlayed
                        val autoDLPolicyCode = f.getValue<Long>("autoDLPolicyCode")
                        dleq.autoDLPolicyCode = autoDLPolicyCode.toInt()
                        val autoDLPolicyReplace = f.getValue<Boolean>("autoDLPolicyReplace")
                        dleq.autoDLPolicyReplace = autoDLPolicyReplace
                        val dleqs = realmListOf(dleq)
                        fNew.set("autoDLEQs", dleqs)
                    } else Log.d(TAG, "fNew is null")
                    migrationProg.value = "feeds ${++count}/${feeds.size}"
                }
            }
            if (oldRealm.schemaVersion() < 163) {
                migrationStep.value = "migrating for 163"
                Log.d(TAG, "migrating DB from below 163")
                val feeds = oldRealm.query("Feed").find().toList()
                var count = 0
                migrationProg.value = "feeds $count/${feeds.size}"
                for (f in feeds) {
                    val id = f.getValue<Long>("id")
                    Log.d(TAG, "migrating feed: $id")
                    val fNew = newRealm.query("Feed", "id == $id").first().find()
                    if (fNew != null) {
                        val imgurl = f.getNullableValue<String>("imageUrl")
                        if (!imgurl.isNullOrBlank()) {
                            val images = realmListOf(Image(imgurl))
                            fNew.set("images", images)
                        }
                    }
                    migrationProg.value = "feeds ${++count}/${feeds.size}"
                }
                var offset = 0
                migrationProg.value = "episodes $offset"
                while (true) {
                    Log.d(TAG, "migrating episodes: $offset")
                    val episodes = oldRealm.query("Episode").query("imageUrl != nil").find().drop(offset).take(1000)
                    if (episodes.isEmpty()) break
                    for (e in episodes) {
                        val id = e.getValue<Long>("id")
                        val eNew = newRealm.query("Episode", "id == $id").first().find()
                        if (eNew != null) {
                            val imgurl = e.getNullableValue<String>("imageUrl")
                            if (!imgurl.isNullOrBlank()) {
                                val images = realmListOf(Image(imgurl))
                                eNew.set("images", images)
                            }
                        }
                    }
                    offset += episodes.size
                    migrationProg.value = "episodes $offset"
                }
                Log.d(TAG, "migrating DB below 163 complete")
            }
            if (oldRealm.schemaVersion() < 185) {
                newRealm.query("RecordingLyrics", "manual != ''").find().forEach { lyrics ->
                    val id = lyrics.getValue<Long>("episodeId")
                    val episode = newRealm.query("Episode", "id == $0", id).first().find() ?: return@forEach
                    val location = listOfNotNull(episode.getNullableValue<String>("fileUrl"),
                        episode.getNullableValue<String>("downloadUrl")).firstOrNull(::isLocalRecording) ?: return@forEach
                    val title = episode.getNullableValue<String>("title").orEmpty()
                    val artist = episode.getValue<String>("artist").ifBlank { episode.getValue<String>("albumArtist") }
                    manualLyricsKey(location, title, artist)?.let { lyrics.set("manualKey", it) }
                }
            }
        })
        .apply { if (directory != null) directory(directory) }
        .build()

lateinit var realm: Realm
    private set

fun getRealmInstance() {
    if (::realm.isInitialized) return
    PreparedDatabaseRestore(File(config.path)).install()
    try {
        realm = Realm.open(config)
        seedEntityIds(realm)
    } finally {
        migrationInProgress.value = false
    }
}

fun <T : TypedRealmObject> unmanaged(entity: T) : T {
    if (BuildConfig.DEBUG) {
        val stackTrace = Thread.currentThread().stackTrace
        val caller = if (stackTrace.size > 3) stackTrace[3] else null
        Logd(TAG) { "${caller?.className}.${caller?.methodName} unmanaged: ${entity.javaClass.simpleName}" }
    }
    return if (entity.isManaged()) realm.copyFromRealm(entity) else entity
}

suspend fun <T : TypedRealmObject> update(entity: T, block: MutableRealm.(T) -> Unit) : T {
    return realm.write {
        val result: T = findLatest(entity)?.let {
            block(it)
            it
        } ?: entity
        result
    }
}

suspend fun <T : RealmObject> upsert(entity: T, block: MutableRealm.(T) -> Unit) : T {
//    stackTraceShort()
    return realm.write {
        var result: T = entity
        if (entity.isManaged()) {
            result = findLatest(entity)?.let {
                block(it)
                it
            } ?: entity
        } else {
            try {
                result = copyToRealm(entity, UpdatePolicy.ALL).let {
                    block(it)
                    it
                }
            } catch (e: Exception) {
                Logs(TAG, e, "copyToRealm error")
//                showStackTrace()
            }
        }
        result
    }
}

fun <T : RealmObject> upsertBlk(entity: T, block: MutableRealm.(T) -> Unit) : T {
//    if (BuildConfig.DEBUG) {
//        val stackTrace = Thread.currentThread().stackTrace
//        val caller = if (stackTrace.size > 3) stackTrace[3] else null
//        Logd(TAG) { "${caller?.className}.${caller?.methodName} upsertBlk: ${entity.javaClass.simpleName}" }
//    }
//    stackTraceShort()
    return realm.writeBlocking {
        var result: T = entity
        if (entity.isManaged()) {
            result = findLatest(entity)?.let {
                block(it)
                it
            } ?: entity
        } else {
            try {
                result = copyToRealm(entity, UpdatePolicy.ALL).let {
                    block(it)
                    it
                }
            } catch (e: Exception) {
                Logs(TAG, e, "copyToRealm error")
//                showStackTrace()
            }
        }
        result
    }
}

fun <T : EmbeddedRealmObject> upsertBlkEmb(entity: T, block: MutableRealm.(T) -> Unit) : T {
//    stackTraceShort()
    return realm.writeBlocking {
        val result: T = findLatest(entity)?.let {
                block(it)
                it
            } ?: entity
        result
    }
}


fun runOnIOScope(block: suspend () -> Unit) : Job {
    return appIOScope.launch {
        if (Dispatchers.IO == coroutineContext[ContinuationInterceptor]) block()
        else withContext(Dispatchers.IO) { block() }
    }
}
