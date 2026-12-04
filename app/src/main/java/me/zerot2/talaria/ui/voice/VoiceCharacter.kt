package me.zerot2.talaria.ui.voice

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import me.zerot2.talaria.R

/**
 * The pictures of one character, all drawn to one size and place so that one can replace another
 * without the head moving: two for waiting, one for listening, one for thinking, and two mouths to
 * speak with.
 */
internal class Frames(
    @DrawableRes val calm: Int,
    @DrawableRes val blink: Int,
    @DrawableRes val listening: Int,
    @DrawableRes val thinking: Int,
    @DrawableRes val speaking: Int,
    @DrawableRes val talking: Int,
) {
    val all = listOf(calm, blink, listening, thinking, speaking, talking)
}

/** Who the Voice screen's one button is. The choice changes its face and nothing of what it does. */
internal enum class VoiceCharacter(val key: String, @StringRes val label: Int, val frames: Frames?) {
    /** Drawn, not pictured: the icon's sand and ink in the appearance's avatar shape. The default. */
    Orb("orb", R.string.voice_character_orb, null),
    Robot("robot", R.string.voice_character_robot, Frames(R.drawable.voice_robot_calm, R.drawable.voice_robot_blink, R.drawable.voice_robot_listening, R.drawable.voice_robot_thinking, R.drawable.voice_robot_speaking, R.drawable.voice_robot_talking)),
    Astronaut("astro", R.string.voice_character_astro, Frames(R.drawable.voice_astro_calm, R.drawable.voice_astro_blink, R.drawable.voice_astro_listening, R.drawable.voice_astro_thinking, R.drawable.voice_astro_speaking, R.drawable.voice_astro_talking));

    companion object {
        fun fromKey(key: String?): VoiceCharacter = entries.firstOrNull { it.key == key } ?: Orb
    }
}
