package com.zenkai.recorder

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** The settings are sorted into pages: nothing is lost on the way and nothing stands in two places. */
class MenuTest {
    private val source = listOf("src/main", "app/src/main").map { File("$it/java/com/zenkai/recorder/ui/settings/SettingsScreen.kt") }.first { it.exists() }.readText()
    private val titles = Regex("(?:MenuRow|ItemRow|SwitchRow|ChoiceRow|SliderRow)\\(Icons\\.\\S+, stringResource\\(R\\.string\\.(\\w+)").findAll(source).map { it.groupValues[1] }.toList()

    /** Every setting of 1.5.1; the two switches for a dark screen became the one choice "screen_off". */
    private val all = setOf(
        "aspect", "audio_bitrate_t", "audio_codec", "auto_file", "banner", "banner_show", "banner_text", "bitrate_mode",
        "bitrate_t", "cam_alpha", "cam_on", "cam_shape", "cam_size", "cam_which", "cfr", "channel",
        "codec", "countdown", "custom_size", "dynamic", "engine", "fit_mode", "folder", "folder_reset",
        "fps_t2", "heat_save", "inner_volume", "island", "island_allow", "island_show", "key_interval", "language",
        "limit", "lock", "logo", "logo_pick", "logo_show", "magic", "magic_alpha", "magic_show",
        "magic_simple", "magic_size", "mic_clean", "mic_device", "mic_volume", "name_format", "orientation", "position",
        "prefix", "profile", "quick_btn", "raw", "record_audio", "resolution", "safe_file", "sample_rate",
        "shake", "shot_format", "shot_quality", "size", "source", "split", "stop_notif", "stop_options",
        "test_title", "text_bg", "text_bold", "text_color", "text_size", "theme_t", "tiles_add", "touches",
        "whole_screen", "app_icon",
        "screen_off",
    )

    @Test fun nothingIsLost() = assertEquals(emptySet<String>(), all.filter { it !in titles && "R.string.$it)" !in source }.toSet())

    /** The logo and the text each have a place, the logo and the camera each an opacity: different settings, one word. */
    @Test fun nothingStandsTwice() = assertEquals(setOf("position", "cam_alpha"), titles.groupingBy { it }.eachCount().filter { it.value > 1 }.keys)

    /** One long list became a short menu. */
    @Test fun theFirstPageIsAMenu() {
        val main = source.substringAfter("private fun Main(").substringBefore("\n}\n")
        assertEquals(emptyList<String>(), Regex("(SwitchRow|ChoiceRow|SliderRow)\\(").findAll(main).map { it.value }.toList())
    }
}
