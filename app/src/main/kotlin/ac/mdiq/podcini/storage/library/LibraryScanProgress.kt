package ac.mdiq.podcini.storage.library

/** Totals cover unique physical documents across all connected roots. */
data class LibraryScanProgress(
    val phase: String = "idle",
    val rootsDone: Int = 0, val rootsTotal: Int = 0,
    val foldersDone: Int = 0, val foldersTotal: Int = 0,
    val mediaDone: Int = 0, val mediaTotal: Int = 0,
    val current: String = "", val issues: Int = 0,
) {
    val active: Boolean get() = phase == "discovering" || phase == "indexing"
}
