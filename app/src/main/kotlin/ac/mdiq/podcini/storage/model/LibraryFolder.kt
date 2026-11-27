package ac.mdiq.podcini.storage.model

import io.github.xilinjia.krdb.types.RealmObject
import io.github.xilinjia.krdb.types.annotations.PrimaryKey
import io.github.xilinjia.krdb.types.annotations.Index

class LibraryFolder : RealmObject {
    @PrimaryKey var id: String = ""
    var uri: String = ""
    var name: String = ""
    var connected: Boolean = true
    var writable: Boolean = false
    var status: String = "pending"
    var scannedAt: Long = 0
    var error: String = ""
    var mediaCount: Int = 0
    var downloadUri: String = ""
}

/** One document may be visible through multiple roots, but always references the same episode. */
class LibraryLocation : RealmObject {
    @PrimaryKey var key: String = ""
    @Index var folderId: String = ""
    var documentId: String = ""
    var parentId: String = ""
    var uri: String = ""
    var name: String = ""
    var directory: Boolean = false
    @Index var episodeId: Long = 0
    var available: Boolean = true
    var appOwned: Boolean = false
    var generation: Long = 0
}

/** Copy-before-switch journal. A committed reference is never rolled back on a cleanup failure. */
class LibraryFileMove : RealmObject {
    @PrimaryKey var id: String = ""
    @Index var episodeId: Long = 0
    var createdAt: Long = System.currentTimeMillis()
    var source: String = ""
    var destination: String = ""
    var targetRoot: String = ""
    var relativeDirectory: String = ""
    var name: String = ""
    var state: String = "pending"
    var paused: Boolean = false
    var error: String = ""
    var asset: Boolean = false
}
