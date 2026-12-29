package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.PodciniApp.Companion.getAppContext
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.Image
import ac.mdiq.podcini.storage.tags.MediaTagRepository
import ac.mdiq.podcini.utils.MobileUpdateOptions
import ac.mdiq.podcini.utils.NetworkUtils
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import ac.mdiq.podcini.storage.model.Feed
import androidx.compose.runtime.*
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private val artworkChanges = MutableStateFlow(0L)
private val artworkLock = Mutex()
private fun keyFile(kind: String, vararg parts: String): File {
    val key = parts.joinToString("\u0000") { it.trim().lowercase() }
    val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
    return File(getAppContext().filesDir, "music-artwork/$kind-$hash.jpg")
}

@Composable
fun artistPortrait(name: String): String? {
    val revision by artworkChanges.collectAsState()
    val portrait by produceState<String?>(null, name, revision) {
        value = withContext(Dispatchers.IO) { keyFile("artist", name).takeIf { it.isFile }?.toURI()?.toString() }
    }
    return portrait
}

class MusicArtworkWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        private fun mobileAllowed() = NetworkUtils.isAllowedOnMobile(MobileUpdateOptions.music_artwork.name)

        private fun constraints(mobile: Boolean): Constraints {
            val builder = Constraints.Builder()
            if (!mobile && android.os.Build.VERSION.SDK_INT >= 28) {
                val wifi = android.net.NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
                builder.setRequiredNetworkRequest(wifi, NetworkType.CONNECTED)
            } else builder.setRequiredNetworkType(NetworkType.CONNECTED)
            return builder.build()
        }

        fun schedule(mobile: Boolean = mobileAllowed(), replace: Boolean = false) {
            val periodic = PeriodicWorkRequestBuilder<MusicArtworkWorker>(12, TimeUnit.HOURS)
                .setInitialDelay(12, TimeUnit.HOURS).setConstraints(constraints(mobile)).build()
            WorkManager.getInstance(getAppContext()).enqueueUniquePeriodicWork("music-artwork-periodic", ExistingPeriodicWorkPolicy.UPDATE, periodic)
            request(mobile, replace)
        }

        fun request(mobile: Boolean = mobileAllowed(), replace: Boolean = false) {
            WorkManager.getInstance(getAppContext()).enqueueUniqueWork("music-artwork",
                if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<MusicArtworkWorker>().setConstraints(constraints(mobile)).build())
        }
    }

    private fun network() = applicationContext.getSystemService(ConnectivityManager::class.java).let { manager ->
        manager.activeNetwork?.takeIf { active ->
            manager.getNetworkCapabilities(active)?.let { caps ->
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && NetworkUtils.isAllowedOnMobile(MobileUpdateOptions.music_artwork.name))
            } == true
        }
    }

    private fun fetch(url: URL, limit: Int): ByteArray {
        require(url.protocol == "https")
        val connection = (network() ?: throw IOException("Waiting for network")).openConnection(url) as HttpURLConnection
        try {
            connection.connectTimeout = 8000
            connection.readTimeout = 10000
            connection.instanceFollowRedirects = false
            if (connection.responseCode != 200) throw IOException("Artwork HTTP ${connection.responseCode}")
            return connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > limit) throw IOException("Artwork exceeds size limit")
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally { connection.disconnect() }
    }

    private fun thumbnail(bytes: ByteArray, file: File) {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val edge = maxOf(options.outWidth, options.outHeight)
        if (edge <= 0) throw IOException("Invalid artwork")
        options.inJustDecodeBounds = false
        while (edge / options.inSampleSize.coerceAtLeast(1) > 1024) options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
        val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: throw IOException("Invalid bitmap")
        val ratio = minOf(1f, 320f / maxOf(source.width, source.height))
        val small = Bitmap.createScaledBitmap(source, maxOf(1, (source.width * ratio).toInt()), maxOf(1, (source.height * ratio).toInt()), true)
        file.parentFile!!.mkdirs()
        val tmp = File.createTempFile("cover-", ".tmp", file.parentFile)
        try {
            tmp.outputStream().use { if (!small.compress(Bitmap.CompressFormat.JPEG, 78, it)) throw IOException("JPEG encoding failed") }
            if (!tmp.renameTo(file)) throw IOException("Could not save artwork")
        } finally {
            tmp.delete()
            if (small !== source) small.recycle()
            source.recycle()
        }
    }

    private suspend fun catalogue(file: File, entity: String, terms: String, match: (JSONObject) -> String?): Boolean {
        if (file.isFile) return true
        val misses = applicationContext.getSharedPreferences("artwork-lookups", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - misses.getLong(file.name, 0) < TimeUnit.DAYS.toMillis(14)) return false
        delay(300)
        val url = URL("https://api.deezer.com/search$entity?q=${Uri.encode(terms)}&limit=20")
        val rows = JSONObject(fetch(url, 256 * 1024).toString(Charsets.UTF_8)).getJSONArray("data")
        for (i in 0 until rows.length()) {
            val value = match(rows.getJSONObject(i))?.takeIf { it.startsWith("https://") } ?: continue
            thumbnail(fetch(URL(value), 1024 * 1024), file)
            if (entity == "/artist") artworkChanges.value++
            return true
        }
        misses.edit().putLong(file.name, now).apply()
        return false
    }

    private suspend fun portrait(name: String) {
        catalogue(keyFile("artist", name), "/artist", name) {
            if (name.equals(it.optString("name"), true)) it.optString("picture_medium") else null
        }
    }

    private suspend fun cover(item: Episode, artist: String): File? {
        val first = item.images.firstOrNull()
        if (first?.purpose == "music-thumbnail") {
            val path = Uri.parse(first.href).path
            if (path != null) {
                val cached = File(path)
                if (cached.parentFile == File(applicationContext.filesDir, "music-artwork") &&
                    cached.name.matches(Regex("(album|track|source|embedded)-[0-9a-f]{64}\\.jpg")) && cached.isFile) return cached
            }
        }
        val original = item.images.firstOrNull { it.purpose != "music-thumbnail" }?.href
        if (item.hasEmbeddedPicture == true && !item.fileUrl.isNullOrBlank()) {
            val reader = MediaMetadataRetriever()
            val bytes = try {
                reader.setDataSource(applicationContext, Uri.parse(item.fileUrl))
                reader.embeddedPicture
            } catch (_: RuntimeException) { null } finally { reader.release() }
            if (bytes != null) {
                val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                val local = keyFile("embedded", digest)
                if (!local.exists()) thumbnail(bytes, local)
                return local
            }
        }
        if (original?.startsWith("https://") == true) {
            val file = keyFile("source", original)
            if (!file.exists()) thumbnail(fetch(URL(original), 4 * 1024 * 1024), file)
            return file
        }
        if (original != null || artist.isBlank()) return null
        val album = item.album.trim()
        val title = item.title.orEmpty().trim()
        val albumArtist = item.albumArtist.ifBlank { artist }.trim()
        if (album.isNotEmpty()) {
            val file = keyFile("album", albumArtist, album)
            if (catalogue(file, "/album", "$albumArtist $album") {
                if (album.equals(it.optString("title"), true) && albumArtist.equals(it.optJSONObject("artist")?.optString("name"), true))
                    it.optString("cover_medium") else null
            }) return file
        }
        if (title.isBlank()) return null
        val file = keyFile("track", artist, title, album)
        return file.takeIf { catalogue(file, "", "$artist $title") {
            val release = it.optJSONObject("album")
            if (artist.equals(it.optJSONObject("artist")?.optString("name"), true) && title.equals(it.optString("title"), true)
                && (album.isEmpty() || album.equals(release?.optString("title"), true))) release?.optString("cover_medium") else null
        } }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        AppConfig.awaitInitialized()
        artworkLock.withLock {
            val artists = mutableSetOf<String>()
            val musicFeeds = realm.query(Feed::class, "audioType == $0", Feed.AudioType.MUSIC.code).find().map { it.id }.toSet()
            for (item in realm.query(Episode::class, "contentKind == 'music' OR contentKind == ''").find()) {
                if (item.contentKind != "music" && item.feedId !in musicFeeds) continue
                ensureActive()
                if (network() == null) return@withLock Result.retry()
                val artist = item.artist.ifBlank { item.albumArtist }.trim()
                for (name in listOf(artist, item.albumArtist.trim())) {
                    if (name.isBlank() || !artists.add(name.lowercase())) continue
                    try { portrait(name) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { android.util.Log.w("MusicArtwork", "Portrait unavailable", error) }
                }
                try {
                    val file = cover(item, artist) ?: continue
                    val href = Uri.fromFile(file).toString()
                    if (item.images.firstOrNull()?.href != href) realm.write {
                        val target = query(Episode::class, "id == $0", item.id).first().find() ?: return@write
                        if (target.artist != item.artist || target.album != item.album || target.title != item.title || target.fileUrl != item.fileUrl) return@write
                        if (target.images.firstOrNull()?.purpose == "music-thumbnail") target.images.removeAt(0)
                        target.images.add(0, Image(href, purpose = "music-thumbnail"))
                    }
                    if (item.hasEmbeddedPicture != true && !item.fileUrl.isNullOrBlank()) MediaTagRepository.embedCover(item, file.readBytes())
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { android.util.Log.w("MusicArtwork", "Artwork unavailable for item ${item.id}", error) }
            }
            val directory = File(applicationContext.filesDir, "music-artwork")
            val referenced = realm.query(Episode::class).find().mapNotNull { item ->
                item.images.firstOrNull { it.purpose == "music-thumbnail" }?.href?.let { Uri.parse(it).lastPathSegment }
            }.toMutableSet()
            artists.mapTo(referenced) { keyFile("artist", it).name }
            // Give concurrent imports and interrupted runs time to attach their thumbnails.
            val expiry = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7)
            directory.listFiles()?.filter { it.name !in referenced && it.lastModified() < expiry }?.forEach { it.delete() }
            Result.success()
        }
    }
}
