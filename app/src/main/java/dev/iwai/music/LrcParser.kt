package dev.iwai.music

/**
 * Pure LRC timestamp parser. Returns (milliseconds, lyric) pairs in playback order.
 * A file-level [offset:...] tag is applied to every timestamp.
 */
internal object LrcParser {
    private val timestampPattern = Regex("\\[(\\d{1,2}):(\\d{2})(?:\\.(\\d{1,3}))?\\]")
    private val offsetPattern = Regex("^\\s*\\[offset:([+-]?\\d+)\\]\\s*$", RegexOption.IGNORE_CASE)

    fun parse(text: String): List<Pair<Long, String>> {
        val offsetMs = text.lineSequence()
            .mapNotNull { line -> offsetPattern.matchEntire(line)?.groupValues?.get(1)?.toLongOrNull() }
            .firstOrNull() ?: 0L

        return text.lineSequence().flatMap { line ->
            if (offsetPattern.matches(line)) return@flatMap emptySequence()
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
                    val timestamp = minutes * 60_000L + seconds * 1_000L + fraction
                    (timestamp + offsetMs).coerceAtLeast(0L) to lyric
                }
            }
        }.sortedBy { it.first }.toList()
    }
}
