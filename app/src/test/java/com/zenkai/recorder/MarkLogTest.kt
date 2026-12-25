package com.zenkai.recorder

import com.zenkai.recorder.core.MarkLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Moments marked during a recording belong to the file they were made in, at that file's own time. */
class MarkLogTest {
    @Test fun marksOfOneFileKeepTheirTimes() {
        val m = MarkLog()
        m.add(3_000); m.add(9_000)
        assertEquals(listOf(3_000L, 9_000L), m.part(12_000))
    }

    @Test fun afterATurnTheNextFileCountsFromItsOwnBeginning() {
        val m = MarkLog()
        m.add(3_000)
        assertEquals(listOf(3_000L), m.part(10_000))
        m.add(14_000)
        assertEquals(4_000L, m.inFile(14_000))
        assertEquals(listOf(4_000L), m.part(20_000))
        assertEquals(2, m.total)
    }

    @Test fun twoTapsInARowAreOneMark() {
        val m = MarkLog()
        assertTrue(m.add(5_000))
        assertFalse(m.add(6_000))
        assertTrue(m.add(6_500))
        assertEquals(2, m.total)
    }

    @Test fun aPartWithoutMarksGivesNone() {
        val m = MarkLog()
        assertTrue(m.part(5_000).isEmpty())
    }
}
