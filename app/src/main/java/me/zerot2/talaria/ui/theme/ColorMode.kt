package me.zerot2.talaria.ui.theme

import androidx.annotation.StringRes
import me.zerot2.talaria.R

/** Whether the app is drawn light or dark, independent of the phone's own setting when the user asks. */
internal enum class ColorMode(val key: String, @param:StringRes val label: Int) {
    System("system", R.string.color_mode_system),
    Light("light", R.string.color_mode_light),
    Dark("dark", R.string.color_mode_dark);

    fun dark(systemDark: Boolean) = when (this) {
        System -> systemDark
        Light -> false
        Dark -> true
    }

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: System
    }
}
