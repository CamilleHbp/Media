package ac.mdiq.podcini.config.settings

import ac.mdiq.podcini.storage.utils.UnifiedFile

/** Never clear a user-selected tree; a rejected location is left untouched. */
internal suspend fun prepareMediaDestination(parent: UnifiedFile): UnifiedFile? {
    if (!parent.isDirectory() || parent.listChildren().isNotEmpty()) return null
    return parent.createDirectory("Podcini.media")
}
