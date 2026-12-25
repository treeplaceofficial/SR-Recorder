package com.zenkai.recorder

import com.zenkai.recorder.rec.Journal
import org.junit.Assert.assertEquals
import org.junit.Test

class JournalTest {
    @Test fun whatWasWrittenIsReadBack() {
        val head = linkedMapOf("fps" to "120", "codec" to "H.265", "odd" to "a=b|c\nd%")
        val text = Journal.head(head) + Journal.line(Journal.Event(1500, "pause")) + Journal.line(Journal.Event(61_000, "heat_down", listOf("40", "a|b\nc")))
        val j = Journal.parse(text)
        assertEquals(head, j.settings)
        assertEquals(listOf(Journal.Event(1500, "pause"), Journal.Event(61_000, "heat_down", listOf("40", "a|b\nc"))), j.events)
    }

    @Test fun aLineCutByASuddenStopLosesOnlyItself() {
        val j = Journal.parse(Journal.head(mapOf("fps" to "60")) + Journal.line(Journal.Event(10, "pause")) + "event|12")
        assertEquals("60", j.settings["fps"])
        assertEquals(1, j.events.size)
    }

    @Test fun theSameRecordingIsFoundUnderEveryMediaAddress() {
        assertEquals(Journal.key("content://media/external_primary/video/media/42"), Journal.key("content://media/external/video/media/42"))
    }

    @Test fun differentRecordingsAreKeptApart() {
        assertEquals(3, setOf(Journal.key("content://media/external/video/media/42"), Journal.key("content://media/external/video/media/43"), Journal.key("file:///x/42")).size)
    }
}
