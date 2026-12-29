package ac.mdiq.podcini.lyrics

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal object OnlineLyrics {
    private val client = OkHttpClient.Builder().callTimeout(7, TimeUnit.SECONDS).build()
    private suspend fun get(url: HttpUrl): String = suspendCancellableCoroutine { cont ->
        val call = client.newCall(Request.Builder().url(url).header("User-Agent", "Sonobulle (Android lyrics)").build())
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                try {
                    val text = response.use {
                        if (it.code == 404) return@use ""
                        if (!it.isSuccessful) throw IOException("HTTP " + it.code)
                        val source = it.body.source()
                        if (source.request(2L * 1024 * 1024 + 1)) throw IOException("Response too large")
                        source.readUtf8()
                    }
                    cont.resume(text)
                } catch (e: Exception) { cont.resumeWithException(e) }
            }
        })
    }

    private suspend fun lrclib(query: Recording, album: String? = null): List<Lyrics> {
        val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder().addQueryParameter("track_name", query.title)
        if (query.artist.isNotBlank()) url.addQueryParameter("artist_name", query.artist)
        if (album != null) url.addQueryParameter("album_name", album)
        val rows = JSONArray(get(url.build()).ifBlank { "[]" })
        return (0 until rows.length()).mapNotNull { lrclibRecord(rows.getJSONObject(it)) }
    }

    private suspend fun lrclibExact(q: Recording): List<Lyrics> {
        if (q.artist.isBlank() || q.album.isBlank() || q.duration <= 0) return emptyList()
        val url = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", q.title).addQueryParameter("artist_name", q.artist)
            .addQueryParameter("album_name", q.album).addQueryParameter("duration", (q.duration / 1000.0).toString())
        val response = get(url.build())
        return if (response.isBlank()) emptyList() else listOfNotNull(lrclibRecord(JSONObject(response))?.copy(recordingLookup = true))
    }

    private fun lrclibRecord(r: JSONObject): Lyrics? {
        val text = r.optString("syncedLyrics").takeUnless { it.isBlank() || it == "null" }
            ?: r.optString("plainLyrics").takeUnless { it == "null" }.orEmpty()
        val rich = if (r.optBoolean("hasWordSync")) {
            runCatching { parseLyricsfile(r.optString("lyricsfile")) }.getOrNull().orEmpty()
        } else emptyList()
        val inst = r.optBoolean("instrumental")
        if (!inst && rich.isEmpty() && text.isBlank()) return null
        return Lyrics("LRCLIB", Recording(r.optString("trackName"), r.optString("artistName"),
            r.optString("albumName"), (1000 * r.optDouble("duration", 0.0)).toInt()), mergeWordTimings(parseLyrics(text), rich), inst)
    }

    private suspend fun kugou(q: Recording): List<Lyrics> {
        val url = "https://lyrics.kugou.com/search".toHttpUrl().newBuilder().addQueryParameter("ver", "1")
            .addQueryParameter("client", "pc").addQueryParameter("man", "yes")
            .addQueryParameter("keyword", (q.artist + " " + q.title).trim())
        if (q.duration > 0) url.addQueryParameter("duration", q.duration.toString())
        val rows = JSONObject(get(url.build())).optJSONArray("candidates") ?: return emptyList()
        val matches = (0 until rows.length()).map { rows.getJSONObject(it) }.map { row ->
            Recording(row.optString("song"), row.optString("singer"), row.optString("album"), row.optInt("duration")) to row
        }.sortedByDescending { matchScore(q, it.first) }.take(3)
        return buildList {
            for ((track, row) in matches) {
                val download = "https://lyrics.kugou.com/download".toHttpUrl().newBuilder().addQueryParameter("ver", "1")
                    .addQueryParameter("client", "pc").addQueryParameter("charset", "utf8")
                    .addQueryParameter("id", row.getString("id")).addQueryParameter("accesskey", row.getString("accesskey"))
                val response = JSONObject(get(download.addQueryParameter("fmt", "krc").build())).optString("content")
                if (response.isBlank()) continue
                val bytes = java.util.Base64.getMimeDecoder().decode(response)
                val lines = parseLyrics(decodeKuGou(bytes))
                if (lines.isNotEmpty()) add(Lyrics("KuGou", track, lines))
            }
        }
    }

    private fun decodeKuGou(bytes: ByteArray): String {
        if (bytes.size < 4 || bytes.copyOfRange(0, 4).decodeToString() != "krc1") return bytes.decodeToString()
        val key = intArrayOf(0x40,0x47,0x61,0x77,0x5e,0x32,0x74,0x47,0x51,0x36,0x31,0x2d,0xce,0xd2,0x6e,0x69)
        val data = ByteArray(bytes.size - 4) { (bytes[it + 4].toInt() xor key[it % key.size]).toByte() }
        return java.util.zip.InflaterInputStream(data.inputStream()).use { readLyricText(it) }
    }

    private suspend fun ovh(q: Recording): List<Lyrics> {
        if (q.artist.isBlank()) return emptyList()
        val url = "https://api.lyrics.ovh/v1".toHttpUrl().newBuilder().addPathSegment(q.artist).addPathSegment(q.title).build()
        val body = get(url)
        if (body.isBlank()) return emptyList()
        val lines = parseLyrics(JSONObject(body).optString("lyrics"))
        return if (lines.isEmpty()) emptyList() else listOf(Lyrics("lyrics.ovh", q.copy(album = "", duration = 0), lines))
    }

    suspend fun search(query: Recording, progress: suspend (List<Lyrics>) -> Unit): Pair<List<Lyrics>, Boolean> =
        searchSources(query, buildList {
            add(::lrclibExact)
            if (query.album.isNotBlank()) add { lrclib(it, it.album) }
            add { lrclib(it) }
            add(::kugou)
        }, ::ovh, progress)
}

internal suspend fun searchSources(query: Recording, providers: List<suspend (Recording) -> List<Lyrics>>,
                                  fallback: suspend (Recording) -> List<Lyrics>, progress: suspend (List<Lyrics>) -> Unit):
    Pair<List<Lyrics>, Boolean> = coroutineScope {
        val results = Channel<Result<List<Lyrics>>>(providers.size)
        for (provider in providers) launch(Dispatchers.IO) {
            try { results.send(Result.success(provider(query))) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { results.send(Result.failure(e)) }
        }
        val pool = mutableListOf<Lyrics>()
        var failed = false
        repeat(providers.size) {
            val response = results.receive()
            failed = failed || response.isFailure
            pool += response.getOrDefault(emptyList())
            progress(ranked(query, pool))
        }
        if (clearMatch(query, ranked(query, pool)) == null) {
            try { pool += fallback(query) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
        }
        ranked(query, pool) to failed
    }
