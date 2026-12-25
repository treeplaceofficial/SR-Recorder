package com.zenkai.recorder

import com.zenkai.recorder.rec.ScreenRule
import com.zenkai.recorder.rec.ScreenRule.Act
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the recording does when the screen goes dark and lights up again. */
class ScreenRuleTest {
    @Test fun theLightGoesOnWithWhatTheDarkPaused() {
        val r = ScreenRule(1)
        assertEquals(Act.PAUSE, r.dark(recording = true))
        assertEquals(Act.RESUME, r.light())
        assertEquals("only once", Act.NOTHING, r.light())
    }

    @Test fun aPauseMadeByThePersonStays() {
        val r = ScreenRule(1)
        assertEquals(Act.NOTHING, r.dark(recording = false))
        assertEquals(Act.NOTHING, r.light())
    }

    @Test fun theOtherChoicesStayAsTheyWere() {
        assertEquals(Act.NOTHING, ScreenRule(0).dark(true))
        val stop = ScreenRule(2)
        assertEquals(Act.STOP, stop.dark(true))
        assertEquals("stops a paused one too", Act.STOP, ScreenRule(2).dark(false))
        assertEquals(Act.NOTHING, stop.light())
    }
}
