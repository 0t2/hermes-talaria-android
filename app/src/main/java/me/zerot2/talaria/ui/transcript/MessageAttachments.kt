package me.zerot2.talaria.ui.transcript

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.chat.isImagePath
import me.zerot2.talaria.ops.FilesApi
import me.zerot2.talaria.ui.ImageViewer
import me.zerot2.talaria.ui.LocalOpenPicture
import me.zerot2.talaria.ui.components.PhotoStack
import me.zerot2.talaria.ui.files.LocalFiles
import me.zerot2.talaria.ui.files.LocalOpenPath
import me.zerot2.talaria.ui.files.StreamingPlayer
import me.zerot2.talaria.ui.theme.AppStyle

@Composable
internal fun MessagePhotos(paths: List<String>) {
    if (paths.isEmpty()) return
    val album = remember(paths) { paths.distinct() }
    val open = LocalOpenPicture.current
    var selected by remember(album) { mutableStateOf<String?>(null) }
    PhotoStack(album, onOpen = open ?: { selected = it })
    selected?.let { path ->
        ImageViewer(album, start = album.indexOf(path), onDismiss = { selected = null })
    }
}

@Composable
internal fun MessageAttachments(paths: List<String>) {
    var first = 0
    while (first < paths.size) {
        val path = paths[first]
        if (isImagePath(path)) {
            var end = first + 1
            while (end < paths.size && isImagePath(paths[end])) end++
            MessagePhotos(paths.subList(first, end))
            first = end
        } else {
            if (isVideoAttachment(path)) VideoAttachment(path) else FileChip(path)
            first++
        }
    }
}

internal fun isVideoAttachment(path: String) = path.substringAfterLast('.', "").lowercase() in FilesApi.VIDEO

internal class ChatVideoPlayback(val sessionId: String?) {
    var active by mutableStateOf<Any?>(null)
}

internal val LocalChatVideo = staticCompositionLocalOf<ChatVideoPlayback?> { null }

/** Allocate a player only after a tap. Each transcript can play one attachment at a time. */
@Composable
internal fun VideoAttachment(path: String) {
    val files = LocalFiles.current
    val playback = LocalChatVideo.current
    if (files == null || playback == null) {
        FileChip(path)
        return
    }
    val open = LocalOpenPath.current
    val context = LocalContext.current
    val sessionId = playback.sessionId
    val token = remember(files, sessionId, path) { Any() }
    val playing = playback.active === token
    val name = path.substringAfterLast('/')
    val playLabel = stringResource(R.string.video_play_inline, name)
    var controlsVisible by remember(token, playing) { mutableStateOf(true) }
    var poster by remember(token) { mutableStateOf(files.videoThumbnails.cached(path, sessionId)) }
    LaunchedEffect(token, playing) {
        if (!playing && poster == null) poster = files.videoThumbnails.load(context, path, sessionId)
    }
    DisposableEffect(token, playback) {
        onDispose { if (playback.active === token) playback.active = null }
    }
    Box(
        Modifier.widthIn(max = 320.dp).fillMaxWidth().aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(16.dp)).background(AppStyle.mediaBackdrop)
            .onVisibilityChanged(minFractionVisible = .01f) { visible ->
                if (!visible && playback.active === token) playback.active = null
            },
        contentAlignment = Alignment.Center,
    ) {
        if (playing) {
            InlineVideoPlayer(files.api, path, sessionId, poster) { controlsVisible = it }
        } else {
            Box(
                Modifier.fillMaxSize().clickable(role = Role.Button) { playback.active = token }
                    .semantics { contentDescription = playLabel },
                contentAlignment = Alignment.Center,
            ) {
                PosterFrame(poster)
                Icon(
                    painterResource(R.drawable.ic_play_video), contentDescription = null,
                    modifier = Modifier.size(54.dp).background(Color.Black.copy(alpha = .62f), CircleShape).padding(12.dp),
                    tint = Color.White,
                )
            }
        }
        if (controlsVisible) {
            Text(
                name, Modifier.align(Alignment.TopEnd).padding(start = 48.dp, top = 8.dp, end = 12.dp),
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White.copy(alpha = .78f),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Normal,
                    shadow = Shadow(Color.Black.copy(alpha = .85f), Offset(0f, 1f), blurRadius = 4f),
                ),
            )
            val cornerIcon = Modifier.size(28.dp).background(Color.Black.copy(alpha = .5f), CircleShape).padding(5.dp)
            if (playing) IconButton(onClick = { playback.active = null }, modifier = Modifier.align(Alignment.TopStart)) {
                Icon(painterResource(R.drawable.ic_expand), stringResource(R.string.action_collapse),
                    cornerIcon.rotate(180f), tint = Color.White)
            }
            if (open != null) IconButton(onClick = { open(path) }, modifier = Modifier.align(Alignment.BottomEnd)) {
                Icon(painterResource(R.drawable.ic_open_video), stringResource(R.string.video_fullscreen),
                    cornerIcon, tint = Color.White)
            }
        }
    }
}

@Composable
private fun PosterFrame(bitmap: Bitmap?) {
    if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}

@Composable
private fun InlineVideoPlayer(
    api: FilesApi, path: String, sessionId: String?, poster: Bitmap?, onControlsVisible: (Boolean) -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    key(api, path, sessionId, attempt) {
        var address by remember { mutableStateOf<String?>(null) }
        var failed by remember { mutableStateOf(false) }
        var firstFrame by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            onControlsVisible(true)
            try { address = api.streamAddress(path, sessionId).toString() }
            catch (_: HermesException) { failed = true }
        }
        val uri = address
        if (failed) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.video_play_failed), color = Color.White)
                TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.action_retry), color = Color.White) }
            }
        } else {
            if (uri != null) StreamingPlayer(uri, api, Modifier.fillMaxSize(), inline = true,
                onError = { failed = true; onControlsVisible(true) }, onFirstFrame = { firstFrame = true },
                onControlsVisible = onControlsVisible)
            if (!firstFrame) {
                PosterFrame(poster)
                CircularProgressIndicator(Modifier.size(28.dp), color = Color.White)
            }
        }
    }
}
