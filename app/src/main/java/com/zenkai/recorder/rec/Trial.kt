package com.zenkai.recorder.rec

/**
 * Failures on purpose, to see on a real phone that the recording survives them. Set in the service view
 * (a long press on the phone's name in Support); each one works once, in the next recording.
 */
object Trial {
    @Volatile var failRungs = 0
    @Volatile var encoderAt10 = false
    @Volatile var systemAt10 = false
    @Volatile var micSilent = false
    @Volatile var noFrames = false

    val any get() = failRungs > 0 || encoderAt10 || systemAt10 || micSilent || noFrames

    /** Called once a second of recording; true when something was just broken. */
    fun run(second: Int, onEncoder: () -> Unit, onSystem: () -> Unit): Boolean {
        if (second < 10) return false
        if (encoderAt10) { encoderAt10 = false; onEncoder(); return true }
        if (systemAt10) { systemAt10 = false; onSystem(); return true }
        return false
    }

    fun clear() { failRungs = 0; encoderAt10 = false; systemAt10 = false; micSilent = false; noFrames = false }
}
