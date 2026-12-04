package me.zerot2.talaria.voice

import android.annotation.SuppressLint
import android.media.*
import java.io.File
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** Read only while the visible voice dialog has microphone permission. */
@SuppressLint("MissingPermission")
internal fun microphone(stopped: CompletableDeferred<Unit>) = flow {
    val format = AudioFormat.CHANNEL_IN_MONO
    val encoding = AudioFormat.ENCODING_PCM_16BIT
    val minimum = AudioRecord.getMinBufferSize(MIC_RATE, format, encoding)
    if (minimum <= 0) throw IOException("Microphone unavailable")
    val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, MIC_RATE, format, encoding, maxOf(minimum, 6400))
    try {
        recorder.startRecording()
        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("Microphone unavailable")
        val buffer = ByteArray(3200)
        var remaining = MAX_RECORDING_BYTES
        while (!stopped.isCompleted && remaining > 0) {
            currentCoroutineContext().ensureActive()
            val count = recorder.read(buffer, 0, minOf(remaining, buffer.size))
            if (count <= 0) throw IOException("Microphone read failed")
            emit(buffer.toByteString(0, count))
            remaining -= count
        }
    } finally {
        if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        recorder.release()
    }
}.flowOn(Dispatchers.IO)

internal data class SpeechPlayback(val paused: Boolean = false, val speed: Float = 1f)

internal suspend fun playSpeech(
    speech: Speech,
    text: String,
    cache: File,
    controls: MutableStateFlow<SpeechPlayback> = MutableStateFlow(SpeechPlayback()),
    inCall: Boolean = false,
    sounding: () -> Unit = {},
) = playSpeechAudio(cache, controls, inCall, sounding) { pcm, file -> speech.speak(text, pcm, file) }

internal suspend fun playSpeechAudio(
    cache: File,
    controls: MutableStateFlow<SpeechPlayback>,
    inCall: Boolean = false,
    /** Called once, as the first of the sound goes to the speaker. */
    sounding: () -> Unit = {},
    audio: suspend (pcm: suspend (Int, ByteString) -> Unit, file: suspend (ByteString) -> Unit) -> Unit,
) = withContext(Dispatchers.IO) {
    var track: AudioTrack? = null
    var written = 0L
    var speed = 1f
    val attributes = AudioAttributes.Builder()
        .setUsage(if (inCall) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    suspend fun apply(speaker: AudioTrack) {
        if (controls.value.paused) {
            if (speaker.playState == AudioTrack.PLAYSTATE_PLAYING) speaker.pause()
            controls.first { !it.paused }
        }
        val desired = controls.value.speed
        if (desired != speed) {
            speaker.playbackParams = PlaybackParams().allowDefaults().setSpeed(desired).setPitch(1f)
            speed = desired
        }
        if (speaker.playState != AudioTrack.PLAYSTATE_PLAYING) speaker.play()
    }
    try {
        audio({ rate, chunk ->
            val speaker = track ?: AudioTrack.Builder().setAudioAttributes(attributes)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(4096, AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)))
                .setTransferMode(AudioTrack.MODE_STREAM).build().also { track = it }
            if (written == 0L) sounding()
            val bytes = chunk.toByteArray()
            var offset = 0
            while (offset < bytes.size) {
                currentCoroutineContext().ensureActive()
                apply(speaker)
                val count = speaker.write(bytes, offset, minOf(bytes.size - offset, 4096), AudioTrack.WRITE_NON_BLOCKING)
                if (count < 0) throw IOException("Playback failed")
                if (count == 0) delay(12) else offset += count
            }
            written += bytes.size / 2
        }, { bytes -> sounding(); playFile(cache, attributes, bytes, controls) })
        track?.let { speaker ->
            var idle = 0
            var previous = -1L
            while (speaker.playbackHeadPosition.toLong() < written && idle < 150) {
                apply(speaker)
                val position = speaker.playbackHeadPosition.toLong()
                idle = if (previous == position) idle + 1 else 0
                previous = position
                delay(20)
            }
        }
    } finally {
        track?.let { speaker -> try { if (speaker.playState == AudioTrack.PLAYSTATE_PLAYING) speaker.pause() } finally { speaker.release() } }
    }
    Unit
}

private suspend fun playFile(cache: File, attributes: AudioAttributes, bytes: ByteString, controls: MutableStateFlow<SpeechPlayback>) {
    val source = File.createTempFile("speech-", ".audio", cache)
    try {
        source.outputStream().use { bytes.write(it) }
        withContext(Dispatchers.Main.immediate) {
            coroutineScope {
                val player = MediaPlayer()
                val prepared = CompletableDeferred<Unit>()
                val complete = CompletableDeferred<Unit>()
                try {
                    player.setAudioAttributes(attributes)
                    player.setDataSource(source.path)
                    player.setOnPreparedListener { prepared.complete(Unit) }
                    player.setOnCompletionListener { complete.complete(Unit) }
                    player.setOnErrorListener { _, _, _ ->
                        val failure = IOException("Playback failed")
                        prepared.completeExceptionally(failure)
                        complete.completeExceptionally(failure)
                        true
                    }
                    player.prepareAsync()
                    prepared.await()
                    val changes = launch {
                        var speed = 1f
                        controls.collect { settings ->
                            if (settings.paused) {
                                if (player.isPlaying) player.pause()
                            } else {
                                if (speed != settings.speed) {
                                    player.playbackParams = PlaybackParams().allowDefaults().setSpeed(settings.speed).setPitch(1f)
                                    speed = settings.speed
                                }
                                if (!player.isPlaying) player.start()
                            }
                        }
                    }
                    try { complete.await() } finally { changes.cancelAndJoin() }
                } finally {
                    player.release()
                }
            }
        }
    } finally { source.delete() }
}
