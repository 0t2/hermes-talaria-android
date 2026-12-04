package me.zerot2.talaria.ui.files

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import me.zerot2.talaria.R
import me.zerot2.talaria.ops.FilesApi
import me.zerot2.talaria.ui.theme.AppStyle

/** Both the file viewer and the transcript stream with this dashboard's authenticated client. */
// AndroidView supplies layout parameters when Compose attaches the inflated player.
@SuppressLint("InflateParams")
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun StreamingPlayer(
    address: String, api: FilesApi?, modifier: Modifier = Modifier,
    inline: Boolean = false, onError: (() -> Unit)? = null, onFirstFrame: (() -> Unit)? = null,
    onControlsVisible: ((Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val failure = rememberUpdatedState(onError)
    val firstFrame = rememberUpdatedState(onFirstFrame)
    val controlsVisible = rememberUpdatedState(onControlsVisible)
    key(address, api) {
        var inlineView by remember { mutableStateOf<PlayerView?>(null) }
        val player = remember {
            val builder = ExoPlayer.Builder(context)
            if (api != null) builder.setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(api.player)))
            builder.build()
        }
        DisposableEffect(player) {
            player.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() { firstFrame.value?.invoke() }
                override fun onPlayerError(error: PlaybackException) { failure.value?.invoke() }
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isPlaying) inlineView?.let { view ->
                        view.post { if (view.player?.isPlaying == true) view.hideController() }
                    }
                }
            })
            player.setMediaItem(MediaItem.fromUri(address))
            player.playWhenReady = inline
            player.prepare()
            onDispose { player.release() }
        }
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
        AndroidView(
            modifier = modifier.background(AppStyle.mediaBackdrop),
            factory = { ctx ->
                if (inline) {
                    val view = LayoutInflater.from(ctx).inflate(R.layout.inline_video_player, null) as PlayerView
                    view.findViewById<View>(androidx.media3.ui.R.id.exo_controls_background)
                        ?.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                        controlsVisible.value?.invoke(visibility == View.VISIBLE)
                    })
                    inlineView = view
                    view
                } else PlayerView(ctx)
            },
            update = { view ->
                if (view.player !== player) {
                    view.player = player
                    if (inline) controlsVisible.value?.invoke(view.isControllerFullyVisible)
                }
            },
            onRelease = { view ->
                if (inline) {
                    view.setControllerVisibilityListener(null as PlayerView.ControllerVisibilityListener?)
                    inlineView = null
                }
                view.player = null
            },
        )
    }
}
