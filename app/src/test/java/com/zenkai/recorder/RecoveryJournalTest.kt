package com.zenkai.recorder

import com.zenkai.recorder.media.Item
import com.zenkai.recorder.media.RecoveryJournal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecoveryJournalTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun roundTripAcrossAllBackendsAndSpecialChars() {
        val entries = listOf(
            RecoveryJournal.Entry(
                sessionId = "sess-1",
                uri = "content://media/external_primary/video/media/42",
                name = "rec_2026|100%.mp4",
                where = Item.Where.STORE,
                startedAtSec = 1000L,
                state = RecoveryJournal.State.RECORDING,
                partIndex = 1,
            ),
            RecoveryJournal.Entry(
                sessionId = "sess-1",
                uri = "content://com.android.externalstorage.documents/document/primary%3AMovies%2Fpart2.mp4",
                name = "part 2\nline.mp4",
                where = Item.Where.TREE,
                startedAtSec = 1050L,
                state = RecoveryJournal.State.FINALIZING,
                partIndex = 2,
            ),
            RecoveryJournal.Entry(
                sessionId = "sess-2",
                uri = "file:///storage/emulated/0/Movies/Zenkai/old.mp4",
                name = "old.mp4",
                where = Item.Where.FILE,
                filePath = "/storage/emulated/0/Movies/Zenkai/old.mp4",
                startedAtSec = 900L,
                state = RecoveryJournal.State.QUARANTINED,
                partIndex = 1,
            ),
        )
        val encoded = RecoveryJournal.format(entries)
        val decoded = RecoveryJournal.parse(encoded)
        assertEquals(entries, decoded)
    }

    @Test
    fun truncatedLineDoesNotLoseValidEntries() {
        val good = RecoveryJournal.Entry("s1", "content://video/1", "a.mp4", Item.Where.STORE, "", 500L)
        val raw = RecoveryJournal.format(listOf(good)) + "s2|content://video/2|b.mp4|STORE"
        val parsed = RecoveryJournal.parse(raw)
        assertEquals(listOf(good), parsed)
    }

    @Test
    fun storeTracksTransitionsQuarantineAndCompletion() {
        val file = File(tmp.root, "recovery_journal.txt")
        val store = RecoveryJournal.Store(file)

        val e1 = RecoveryJournal.Entry("s1", "content://video/1", "v1.mp4", Item.Where.STORE, "", 100L)
        val e2 = RecoveryJournal.Entry("s1", "file:///v2.mp4", "v2.mp4", Item.Where.FILE, "/tmp/v2.mp4", 200L)
        val e3 = RecoveryJournal.Entry("s2", "content://tree/3", "v3.mp4", Item.Where.TREE, "", 500L)
        store.upsert(e1)
        store.upsert(e2)
        store.upsert(e3)

        // Only entries strictly before 300L are pending recovery.
        assertEquals(listOf(e1, e2), store.pendingBefore(300L))

        // Transition e1 to FINALIZING -> still pending recovery if process dies mid-finalization.
        assertTrue(store.markState(e1.uri, RecoveryJournal.State.FINALIZING))
        assertEquals(RecoveryJournal.State.FINALIZING, store.list().first { it.uri == e1.uri }.state)
        assertEquals(2, store.pendingBefore(300L).size)

        // Quarantine e2 -> preserved on disk, excluded from repeated automatic recovery retries.
        assertTrue(store.markState(e2.uri, RecoveryJournal.State.QUARANTINED))
        assertEquals(listOf(e1.copy(state = RecoveryJournal.State.FINALIZING)), store.pendingBefore(300L))
        assertEquals(RecoveryJournal.State.QUARANTINED, store.list().first { it.uri == e2.uri }.state)

        // Complete e1 -> removed from journal, e2 stays quarantined, e3 stays active.
        assertTrue(store.remove(e1.uri))
        assertFalse(store.remove(e1.uri))
        assertEquals(2, store.list().size)
    }

    @Test
    fun backupRecoversWhenPrimaryFileIsCorruptedOrTruncated() {
        val file = File(tmp.root, "recovery_journal.txt")
        val store = RecoveryJournal.Store(file)
        val e1 = RecoveryJournal.Entry("s1", "content://video/1", "v1.mp4", Item.Where.STORE, "", 100L)
        val e2 = RecoveryJournal.Entry("s1", "content://video/2", "v2.mp4", Item.Where.STORE, "", 200L)
        store.upsert(e1)
        store.upsert(e2) // creates .bak containing e1

        // Simulate power-loss truncation of primary file -> .bak must still recover last known-good state.
        file.writeText("", Charsets.UTF_8)
        assertEquals(listOf(e1), store.list())

        // Simulate corrupt garbage in primary file -> .bak still recovers.
        file.writeText("CORRUPT_GARBAGE_NO_DELIMITERS", Charsets.UTF_8)
        assertEquals(listOf(e1), store.list())
    }

    @Test
    fun removingLastEntryDoesNotResurrectStaleEntryFromBackup() {
        val file = File(tmp.root, "recovery_journal.txt")
        val store = RecoveryJournal.Store(file)
        val e1 = RecoveryJournal.Entry("s1", "content://video/1", "v1.mp4", Item.Where.STORE, "", 100L)
        store.upsert(e1)
        assertEquals(listOf(e1), store.list())

        // Removing the final entry must leave the journal genuinely empty (never resurrecting e1 from .bak).
        assertTrue(store.remove(e1.uri))
        assertEquals(emptyList<RecoveryJournal.Entry>(), store.list())
        assertEquals(emptyList<RecoveryJournal.Entry>(), store.pendingBefore(999L))
    }
}
