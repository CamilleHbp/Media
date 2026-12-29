package ac.mdiq.podcini.playback

/** Main-thread presentation clock. The audio driver can repeat a timestamp while offloaded. */
internal class PlaybackClock {
    private var anchor = -1L
    private var at = 0L
    private var rate = 0f

    fun update(position: Long, now: Long, playing: Boolean, speed: Float, reset: Boolean = false): Long {
        val nextRate = if (playing) speed else 0f
        val estimated = anchor + ((now - at) * rate.toDouble()).toLong()
        // A seek or track change establishes a new media time. Within a continuous
        // offloaded segment the driver may both repeat timestamps and jump ahead by
        // a whole hardware buffer, including immediately after a seek or resume.
        val next = if (reset || anchor < 0) position else estimated
        if (reset || anchor < 0 || nextRate != rate) {
            anchor = next
            at = now
            rate = nextRate
        }
        return next
    }
}
