package me.zerot2.talaria.voice

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo

/**
 * The outputs the user picked by hand for a conversation, as `AudioDeviceInfo` types. What was
 * picked with a headset connected is kept apart from what was picked without one, so that wanting
 * the earpiece when alone does not take the sound away from headphones, and the other way round.
 */
internal interface CallOutputMemory {
    /** Null while nothing was picked: the output is then chosen by [pickCallOutput]. */
    fun picked(headset: Boolean): Int?

    fun pick(headset: Boolean, type: Int?)
}

/** Whether any of these outputs is something other than the phone's own speaker and earpiece. */
internal fun hasHeadset(types: Collection<Int>): Boolean = types.any { it != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER && it != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }

// The types are plain numbers: on an older phone the newer ones simply match nothing.
@SuppressLint("InlinedApi")
private val HEADSETS_FIRST = listOf(
    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
)

/**
 * The type of output a conversation should use: what was picked by hand while it is there, else a
 * connected headset, else the speaker. Null when there is none of these.
 */
internal fun pickCallOutput(available: List<Int>, memory: CallOutputMemory): Int? {
    val headset = hasHeadset(available)
    memory.picked(headset)?.takeIf { it in available }?.let { return it }
    if (headset) {
        return HEADSETS_FIRST.firstOrNull { it in available }
            ?: available.first { hasHeadset(listOf(it)) }
    }
    return AudioDeviceInfo.TYPE_BUILTIN_SPEAKER.takeIf { it in available }
}

/**
 * Keeps what the speaker switch was set to. Off with a headset connected means the headset again,
 * and without one the earpiece.
 */
internal fun pickSpeaker(available: List<Int>, memory: CallOutputMemory, on: Boolean) {
    val headset = hasHeadset(available)
    memory.pick(headset, if (on) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE.takeUnless { headset })
}
