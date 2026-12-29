package dev.iwai.music

/**
 * Pure LRC timestamp parser. Returns (milliseconds, lyric) pairs in playback order.
 */
internal object LrcParser {
    private val timestampPattern = Regex("\\[(\\d{1,2}):(\\d{2})(?:\\.(\\d{1,3}))?\\]")

    fun parse(text: String): List<Pair<Long, String>> =
        text.lineSequence().flatMap { line ->
            val matches = timestampPattern.findAll(line).toList()
            val lyric = line.replace(timestampPattern, "").trim()
            if (lyric.isBlank()) {
                emptySequence()
            } else {
                matches.asSequence().mapNotNull { match ->
                    val minutes = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
                    val seconds = match.groupValues[2].toLongOrNull() ?: return@mapNotNull null
                    if (seconds !in 0L..59L) return@mapNotNull null
                    val fraction = match.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
                    (minutes * 60_000L + seconds * 1_000L + fraction) to lyric
                }
            }
        }.sortedBy { it.first }.toList()
}
