package com.zenkai.recorder.rec

/** The setting «When the screen goes off»: 0 keep going, 1 pause until it lights up, 2 stop. */
class ScreenRule(private val choice: Int) {
    enum class Act { NOTHING, PAUSE, RESUME, STOP }

    /** Paused by the dark, not by the person: only such a pause ends with the light. */
    private var mine = false

    fun dark(recording: Boolean): Act = when {
        choice == 2 -> Act.STOP
        choice == 1 && recording -> { mine = true; Act.PAUSE }
        else -> Act.NOTHING
    }

    fun light(): Act = if (mine) { mine = false; Act.RESUME } else Act.NOTHING
}
