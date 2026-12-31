package dev.iwai.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {
    @Test
    fun lyricStorageKeyAvoidsKnownJavaStringHashCollision() {
        assertEquals("Aa".hashCode(), "BB".hashCode())
        assertTrue(lyricStorageKey("Aa") != lyricStorageKey("BB"))
        assertEquals(64, lyricStorageKey("content://audio/track").length)
    }

    @Test
    fun parsesMultipleTimestampsAndSortsPlaybackOrder() {
        val result = LrcParser.parse("[00:10.00][00:02.50]A line")
        assertEquals(listOf(2_500L to "A line", 10_000L to "A line"), result)
    }

    @Test
    fun supportsCentisecondAndMillisecondFractions() {
        val result = LrcParser.parse("[01:02.3]one\n[01:03.45]two\n[01:04.456]three")
        assertEquals(
            listOf(62_300L to "one", 63_450L to "two", 64_456L to "three"),
            result
        )
    }

    @Test
    fun ignoresMetadataAndInvalidSecondValues() {
        val result = LrcParser.parse("[ar:Artist]\n[00:60.00]invalid\n[00:05.00]valid")
        assertEquals(listOf(5_000L to "valid"), result)
    }

    @Test
    fun parsesWholeSecondsAndKeepsZeroTimestamp() {
        val result = LrcParser.parse("[00:00]Intro\n[99:59.999]Outro")
        assertEquals(listOf(0L to "Intro", 5_999_999L to "Outro"), result)
    }

    @Test
    fun ignoresTimestampOnlyLinesAndMalformedTimestampShapes() {
        val result = LrcParser.parse("[00:01.00]\n[0:1]bad\n[00:02.00]  next line  ")
        assertEquals(listOf(2_000L to "next line"), result)
    }

    @Test
    fun appliesPositiveOffsetToEveryLine() {
        val result = LrcParser.parse("[offset:+1500]\n[00:01.00]first\n[00:02.25]second")
        assertEquals(listOf(2_500L to "first", 3_750L to "second"), result)
    }

    @Test
    fun appliesNegativeOffsetAndClampsAtZero() {
        val result = LrcParser.parse("[offset:-1200]\n[00:00.50]first\n[00:02.00]second")
        assertEquals(listOf(0L to "first", 800L to "second"), result)
    }

    @Test
    fun saturatesExtremePositiveOffsetWithoutOverflow() {
        val result = LrcParser.parse("[offset:9223372036854775807]\n[00:01.00]line")
        assertEquals(listOf(Long.MAX_VALUE to "line"), result)
    }

    @Test
    fun clampsExtremeNegativeOffsetToZeroWithoutOverflow() {
        val result = LrcParser.parse("[offset:-9223372036854775808]\n[99:59.999]line")
        assertEquals(listOf(0L to "line"), result)
    }

    @Test
    fun returnsEmptyWhenThereAreNoTimedLyrics() {
        assertTrue(LrcParser.parse("[ti:Title]\nplain text").isEmpty())
    }

    @Test
    fun restoredQueueIndexKeepsPreviouslySelectedTrack() {
        assertEquals(1, resolveRestoredQueueIndex(listOf(0, 1, 2), 1))
    }

    @Test
    fun restoredQueueIndexSkipsMissingSelectedTrackForward() {
        assertEquals(1, resolveRestoredQueueIndex(listOf(0, 3, 4), 2))
    }

    @Test
    fun restoredQueueIndexFallsBackToLastAvailableTrack() {
        assertEquals(1, resolveRestoredQueueIndex(listOf(0, 2), 8))
    }

    @Test
    fun restoredQueueIndexReturnsNullWhenQueueIsEmpty() {
        assertNull(resolveRestoredQueueIndex(emptyList(), 0))
    }

    @Test
    fun restoredQueueIndexClampsNegativeSavedIndex() {
        assertEquals(0, resolveRestoredQueueIndex(listOf(2, 4), -10))
    }
}
