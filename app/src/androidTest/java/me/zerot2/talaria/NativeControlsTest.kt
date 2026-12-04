package me.zerot2.talaria

import android.Manifest
import android.view.accessibility.AccessibilityNodeInfo
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import androidx.compose.runtime.mutableStateOf
import me.zerot2.talaria.ui.transcript.CallAudioControls
import androidx.activity.compose.setContent
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import me.zerot2.talaria.voice.SpeechPlayback
import me.zerot2.talaria.voice.playSpeechAudio
import okio.ByteString.Companion.toByteString
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.management.ManagementArea
import me.zerot2.talaria.ui.management.ManagementIndex
import me.zerot2.talaria.ui.theme.TalariaTheme
import me.zerot2.talaria.voice.microphone
import org.junit.Assert.*
import org.junit.Test

class NativeControlsTest {
    @Test fun webRtcOffersMicrophoneAndDataChannelWithoutContactingAProvider() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        test.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val offer = CompletableDeferred<String>()
        try {
            test.runOnMainSync { activity.setContent {
                TalariaTheme { me.zerot2.talaria.ui.transcript.VoicePeer(
                    connect = { sdp -> offer.complete(sdp); kotlinx.coroutines.awaitCancellation() },
                    ask = { error("No delegation before an answer") },
                    end = { _, failure -> offer.completeExceptionally(failure ?: AssertionError("Peer ended before offering audio")) },
                ) }
            } }
            val sdp = runBlocking { withTimeout(30_000) { offer.await() } }
            assertTrue(sdp.contains("m=audio "))
            assertTrue(sdp.contains("m=application "))
            assertTrue(sdp.endsWith("\r\n"))
        } finally { test.runOnMainSync { activity.finish() } }
    }

    @Suppress("DEPRECATION")
    @Test fun callControlsMuteAndRestoreThePreviousAudioRoute() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val audio = checkNotNull(context.getSystemService(AudioManager::class.java))
        val modeBefore = audio.mode
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val muted = mutableStateOf(false)
        val show = mutableStateOf(true)
        fun find(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString() == label) return node
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it), label) }
        }
        suspend fun click(label: Int) = withTimeout(8_000) {
            val text = context.getString(label)
            while (true) {
                var button = find(test.uiAutomation.rootInActiveWindow, text)
                while (button != null && !button.isClickable) button = button.parent
                if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return@withTimeout
                delay(50)
            }
        }
        try {
            test.runOnMainSync { activity.setContent {
                TalariaTheme { if (show.value) CallAudioControls(muted.value) { muted.value = it } }
            } }
            runBlocking {
                click(R.string.voice_mute_mic)
                click(R.string.voice_unmute_mic)
                val speaker = if (Build.VERSION.SDK_INT >= 31) audio.availableCommunicationDevices
                    .firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } else null
                if (speaker != null && Build.VERSION.SDK_INT >= 31) {
                    click(R.string.voice_audio_output)
                    click(R.string.voice_speaker_on)
                    withTimeout(8_000) { while (audio.communicationDevice?.id != speaker.id) delay(50) }
                } else if (Build.VERSION.SDK_INT < 31) {
                    if (audio.isSpeakerphoneOn) click(R.string.voice_speaker_off)
                    click(R.string.voice_speaker_on)
                    withTimeout(8_000) { while (!audio.isSpeakerphoneOn) delay(50) }
                }
                test.runOnMainSync { show.value = false }
                withTimeout(8_000) { while (audio.mode != modeBefore) delay(50) }
            }
        } finally {
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test fun streamedSpeechWaitsWhilePausedAndDrainsAfterResume() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val controls = MutableStateFlow(SpeechPlayback(paused = true))
        val reachedPlayer = CompletableDeferred<Unit>()
        val pcm = ByteArray(32_000).toByteString()
        val playback = launch {
            playSpeechAudio(context.cacheDir, controls) { write, _ ->
                reachedPlayer.complete(Unit)
                write(16_000, pcm)
            }
        }
        try {
            withTimeout(5_000) { reachedPlayer.await() }
            delay(250)
            assertTrue("Paused audio should wait for resume", playback.isActive)
            controls.value = SpeechPlayback(speed = 1.25f)
            withTimeout(5_000) { playback.join() }
        } finally {
            playback.cancel()
        }
    }

    @Test fun managementIndexExposesNativeFeaturesAndForegroundMicrophoneCanReopen() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val picked = CompletableDeferred<ManagementArea>()
        try {
            test.runOnMainSync { activity.setContent {
                TalariaTheme { ManagementIndex(open = { picked.complete(it) }, onBack = {}) }
            } }
            val label = context.getString(R.string.native_projects)
            runBlocking {
                withTimeout(8000) {
                    fun row(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (node == null) return null
                        if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
                        return (0 until node.childCount).firstNotNullOfOrNull { row(node.getChild(it)) }
                    }
                    while (true) {
                        val title = row(test.uiAutomation.rootInActiveWindow)
                        if (title != null) {
                            var button = title
                            while (button != null && !button.isClickable) button = button.parent
                            if (button?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true) break
                        }
                        kotlinx.coroutines.delay(100)
                    }
                    assertEquals(ManagementArea.Projects, picked.await())
                }
                if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)) {
                    test.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
                    repeat(2) {
                        val packet = withTimeout(5000) { microphone(CompletableDeferred()).first() }
                        assertTrue(packet.size in 2..3200)
                        assertEquals(0, packet.size % 2)
                    }
                }
            }
        } finally { test.runOnMainSync { activity.finish() } }
    }
}
