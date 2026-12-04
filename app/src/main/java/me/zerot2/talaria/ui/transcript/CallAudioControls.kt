package me.zerot2.talaria.ui.transcript

import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.voice.CallOutputMemory
import me.zerot2.talaria.voice.hasHeadset
import me.zerot2.talaria.voice.pickCallOutput
import me.zerot2.talaria.voice.pickSpeaker

private data class CallDevice(val id: Int, val type: Int, val name: String)

/** What a phone before Android 12 may have plugged in or paired. */
private val LEGACY_HEADSETS = setOf(
    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
)

/** The types of output a call could use now. */
@Suppress("DEPRECATION")
private fun outputTypes(manager: AudioManager?): List<Int> = when {
    manager == null -> emptyList()
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> manager.availableCommunicationDevices.map { it.type }
    else -> manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }.filter { it in LEGACY_HEADSETS } +
        listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
}

/** Sends the call's sound where [pickCallOutput] says. */
@Suppress("DEPRECATION")
private fun route(manager: AudioManager, memory: CallOutputMemory) {
    val type = pickCallOutput(outputTypes(manager), memory) ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        manager.availableCommunicationDevices.firstOrNull { it.type == type }?.let(manager::setCommunicationDevice)
    } else {
        manager.isSpeakerphoneOn = type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    }
}

/** Calls [changed] now and whenever an output is connected or taken away. */
@Composable
private fun OutputsEffect(manager: AudioManager?, changed: () -> Unit) {
    val latest by rememberUpdatedState(changed)
    DisposableEffect(manager) {
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = latest()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = latest()
        }
        manager?.registerAudioDeviceCallback(callback, android.os.Handler(android.os.Looper.getMainLooper()))
        latest()
        onDispose { manager?.unregisterAudioDeviceCallback(callback) }
    }
}

/** Keeps the phone in call audio for as long as this is shown, and puts things back after. */
@Composable
@Suppress("DEPRECATION")
private fun CallSession(manager: AudioManager?) {
    DisposableEffect(manager) {
        val owner = Any()
        VoiceUse.beginCapture(owner)
        val oldMode = manager?.mode
        val oldSpeaker = manager?.isSpeakerphoneOn
        manager?.mode = AudioManager.MODE_IN_COMMUNICATION
        onDispose {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) manager?.clearCommunicationDevice()
            else if (oldSpeaker != null) manager?.isSpeakerphoneOn = oldSpeaker
            if (oldMode != null && manager?.mode == AudioManager.MODE_IN_COMMUNICATION) manager.mode = oldMode
            VoiceUse.endCapture(owner)
        }
    }
}

/**
 * Call audio for a conversation with nothing to show of it: the sound goes to a headset or else the
 * speaker, or as [SpeakerToggle] was last left.
 */
@Composable
internal fun CallAudio(memory: CallOutputMemory) {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AudioManager::class.java) }
    CallSession(manager)
    OutputsEffect(manager) { manager?.let { route(it, memory) } }
    LaunchedEffect(manager, memory.picked(false), memory.picked(true)) { manager?.let { route(it, memory) } }
}

/**
 * Whether conversations come out of the speaker. Off, they use the headset if one is connected and
 * the earpiece if not. Nothing is shown on a device that has only the speaker.
 */
@Composable
internal fun SpeakerToggle(memory: CallOutputMemory) {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AudioManager::class.java) }
    var types by remember { mutableStateOf(outputTypes(manager)) }
    OutputsEffect(manager) { types = outputTypes(manager) }
    if (AudioDeviceInfo.TYPE_BUILTIN_SPEAKER !in types || (!hasHeadset(types) && AudioDeviceInfo.TYPE_BUILTIN_EARPIECE !in types)) return
    val on = pickCallOutput(types, memory) == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    IconToggleButton(checked = on, onCheckedChange = { pickSpeaker(types, memory, it) }) {
        Icon(
            painterResource(if (on) R.drawable.ic_volume else R.drawable.ic_volume_off), stringResource(R.string.voice_speaker_on),
            tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The controls of a live call, which also puts the phone in call audio for as long as they are shown.
 *
 * @param memory given where the output is chosen as for [CallAudio], with [SpeakerToggle] to change
 * it; without it the output is left to the system and chosen from a menu here
 */
@Composable
internal fun CallAudioControls(muted: Boolean, memory: CallOutputMemory? = null, onMuted: (Boolean) -> Unit) {
    if (memory != null) {
        CallAudio(memory)
        MuteButton(muted, onMuted)
    } else {
        SystemCallControls(muted, onMuted)
    }
}

@Composable
private fun MuteButton(muted: Boolean, onMuted: (Boolean) -> Unit) {
    TextButton(onClick = { onMuted(!muted) }) {
        Text(stringResource(if (muted) R.string.voice_unmute_mic else R.string.voice_mute_mic))
    }
}

@Composable
@Suppress("DEPRECATION")
private fun SystemCallControls(muted: Boolean, onMuted: (Boolean) -> Unit) {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AudioManager::class.java) }
    var devices by remember { mutableStateOf(emptyList<CallDevice>()) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var legacySpeaker by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var rejected by remember { mutableStateOf(false) }
    CallSession(manager)
    LaunchedEffect(manager) { legacySpeaker = manager?.isSpeakerphoneOn == true }
    OutputsEffect(manager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && manager != null) {
            devices = manager.availableCommunicationDevices.map { CallDevice(it.id, it.type, it.productName.toString()) }
            selected = selected?.takeIf { id -> devices.any { it.id == id } }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        MuteButton(muted, onMuted)
        if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Box {
                TextButton(onClick = { expanded = true }) {
                    val device = devices.firstOrNull { it.id == selected }
                    Text(device?.let { callDeviceName(it) } ?: stringResource(R.string.voice_audio_output))
                }
                DropdownMenu(expanded, { expanded = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.voice_default_output)) }, onClick = {
                        manager.clearCommunicationDevice()
                        selected = null
                        rejected = false
                        expanded = false
                    })
                    for (device in devices) {
                        DropdownMenuItem(text = { Text(callDeviceName(device)) }, onClick = {
                            val route = manager.availableCommunicationDevices.firstOrNull { it.id == device.id }
                            rejected = route == null || !manager.setCommunicationDevice(route)
                            if (!rejected) selected = device.id
                            expanded = false
                        })
                    }
                }
            }
        } else if (manager != null) {
            TextButton(onClick = {
                legacySpeaker = !legacySpeaker
                manager.isSpeakerphoneOn = legacySpeaker
            }) {
                Text(stringResource(if (legacySpeaker) R.string.voice_speaker_off else R.string.voice_speaker_on))
            }
        }
    }
    if (rejected) Text(stringResource(R.string.voice_audio_output_unavailable), color = MaterialTheme.colorScheme.error)
}

@Composable
private fun callDeviceName(device: CallDevice): String = when (device.type) {
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> stringResource(R.string.voice_speaker_on)
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> stringResource(R.string.voice_earpiece)
    else -> device.name.ifBlank { stringResource(R.string.voice_audio_output) }
}
