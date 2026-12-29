package ac.mdiq.podcini.storage.tags

import ac.mdiq.podcini.storage.model.FileTagValues
import java.io.File
import java.io.IOException

object NativeTagCodec {
    val metadataKeys = listOf("TITLE", "ARTIST", "ALBUM", "ALBUMARTIST", "TRACKNUMBER", "DISCNUMBER")
    init { System.loadLibrary("podcini_tags") }
    external fun addCover(path: String, jpeg: ByteArray): Boolean
    external fun readLyrics(path: String): String?
    private external fun readFields(path: String): Array<Array<String>>
    private external fun writeFields(path: String, fields: Array<Array<String>>)

    fun read(file: File): FileTagValues {
        val fields = readFields(file.absolutePath)
        if (fields.size != 10) throw IOException("Invalid metadata response")
        return FileTagValues(fields[0].toList(), fields[1].toList(), fields[2].toList(), fields[3].firstOrNull().orEmpty(),
            metadataKeys.mapIndexed { index, key -> key to fields[index + 4].toList() }.toMap())
    }

    fun write(file: File, values: FileTagValues) {
        val desired = values.copy(metadata = read(file).metadata + values.metadata)
        writeFields(file.absolutePath, arrayOf(desired.genres.toTypedArray(), desired.moods.toTypedArray(),
            desired.tags.toTypedArray(), arrayOf(desired.convention)) + metadataKeys.map { desired.metadata[it].orEmpty().toTypedArray() })
        if (read(file) != desired) throw IOException("Metadata verification failed")
    }
}
