package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.PodciniApp.Companion.getAppContext
import ac.mdiq.podcini.storage.tags.TagFileAccess
import ac.mdiq.podcini.storage.tags.tagHash
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal object NativeAlignment {
    init { System.loadLibrary("podcini_alignment") }
    external fun newFlag(): Long
    external fun cancel(flag: Long)
    external fun freeFlag(flag: Long)
    external fun recognize(model: String, pcm: String, language: String, flag: Long): ByteArray
}

internal object AudioTiming {
    private const val HASH = "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898"
    private const val URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base-q5_1.bin?download=true"
    private val mutex = Mutex()
    private val model get() = File(getAppContext().noBackupFilesDir, "ggml-base-q5_1.bin")
    val installed get() = model.isFile
    private suspend fun download() {
        val tmp = File.createTempFile("lyric-model-", ".part", model.parentFile)
        try {
            val call = OkHttpClient().newCall(Request.Builder().url(URL).build())
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("Model download failed")
                response.body.byteStream().use { input ->
                    tmp.outputStream().use { out ->
                        val buffer = ByteArray(65536)
                        var total = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > 61_000_000) throw IOException("Unexpected model size")
                            out.write(buffer, 0, n)
                        }
                    }
                }
            }
            if (tmp.tagHash() != HASH) throw IOException("Invalid model checksum")
            Files.move(tmp.toPath(), model.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { tmp.delete() }
    }
    suspend fun suggest(location: String, lines: List<LyricLine>, allowDownload: Boolean): List<LyricLine> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!installed || model.tagHash() != HASH) {
                    if (!allowDownload) throw IOException("Model unavailable")
                    download()
                }
                // The mutex protects this scratch file. A later run replaces any bytes left by process death.
                val pcm = File(getAppContext().cacheDir, "podcini-lyric-analysis.pcm")
                try {
                    decode(location, pcm)
                    val bytes = coroutineScope {
                        val flag = NativeAlignment.newFlag()
                        val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
                            try { awaitCancellation() } finally { NativeAlignment.cancel(flag) }
                        }
                        try { withContext(Dispatchers.Default) { NativeAlignment.recognize(model.path, pcm.path, recognitionLanguage(lines), flag) } }
                        finally {
                            withContext(NonCancellable) { cancellation.cancelAndJoin() }
                            NativeAlignment.freeFlag(flag)
                        }
                    }
                    alignLyrics(lines, recognizedWords(bytes.decodeToString()))
                } finally { pcm.delete() }
            }
        }

    private suspend fun decode(location: String, output: File) {
        val extractor = MediaExtractor()
        try {
            val access = TagFileAccess(location)
            val path = access.localFile
            if (path != null) extractor.setDataSource(path.absolutePath)
            else extractor.setDataSource(getAppContext(), access.uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("Missing audio track")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var inputEnded = false
                var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                var encoding = AudioFormat.ENCODING_PCM_16BIT
                var phase = 0L
                val floats = ByteBuffer.allocate(32768).order(ByteOrder.LITTLE_ENDIAN)
                output.outputStream().buffered().use { stream ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val index = if (inputEnded) -1 else codec.dequeueInputBuffer(10000)
                        if (index >= 0) {
                            val n = extractor.readSampleData(requireNotNull(codec.getInputBuffer(index)), 0)
                            if (n < 0) {
                                codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEnded = true
                            } else {
                                codec.queueInputBuffer(index, 0, n, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                        when (val out = codec.dequeueOutputBuffer(info, 10000)) {
                            MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val f = codec.outputFormat
                                rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                                require(rate > 0 && channels > 0 && encoding in listOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_16BIT))
                            }
                            else -> if (out >= 0) {
                                val buf = requireNotNull(codec.getOutputBuffer(out)).order(ByteOrder.nativeOrder())
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                val frameBytes = channels * if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                                while (buf.remaining() >= frameBytes) {
                                    var sum = 0f
                                    repeat(channels) { sum += if (encoding == AudioFormat.ENCODING_PCM_FLOAT) buf.float else buf.short / 32768f }
                                    phase += 16000
                                    while (phase >= rate) {
                                        phase -= rate
                                        floats.putFloat(sum / channels)
                                        if (!floats.hasRemaining()) { stream.write(floats.array()); floats.clear() }
                                    }
                                }
                                codec.releaseOutputBuffer(out, false)
                                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                            }
                        }
                    }
                    stream.write(floats.array(), 0, floats.position())
                }
            } finally { codec.release() }
        } finally { extractor.release() }
    }
}

