package me.zerot2.talaria.ui.voice

import me.zerot2.talaria.ui.components.rememberPicture
import me.zerot2.talaria.ui.components.Picture
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.snapshotFlow
import androidx.compose.animation.core.Animatable
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import me.zerot2.talaria.ui.components.AppBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.chat.ApprovalRequest
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ClarifyRequest
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.MediaApi
import me.zerot2.talaria.chat.SecretRequest
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.chat.SetupRequest
import me.zerot2.talaria.notify.ReplyWatchService
import me.zerot2.talaria.ui.MediaLoader
import me.zerot2.talaria.ui.bots.BotsViewModel
import me.zerot2.talaria.ui.components.BotAvatar
import me.zerot2.talaria.ui.components.EmptyState
import me.zerot2.talaria.ui.components.SettingsRow
import me.zerot2.talaria.ui.components.SettingsSection
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.LocalAppearance
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.theme.look
import me.zerot2.talaria.ui.transcript.ApprovalCard
import me.zerot2.talaria.ui.transcript.ClarifyCard
import me.zerot2.talaria.ui.transcript.LinkNotice
import me.zerot2.talaria.ui.transcript.OnboardingCard
import me.zerot2.talaria.ui.transcript.SecretCard
import me.zerot2.talaria.ui.transcript.TranscriptViewModel
import me.zerot2.talaria.ui.transcript.VoicePeer
import me.zerot2.talaria.voice.LiveOffer
import me.zerot2.talaria.voice.Speech
import me.zerot2.talaria.voice.SpeechGate
import me.zerot2.talaria.voice.VoiceLoop
import me.zerot2.talaria.ui.transcript.CallAudio
import me.zerot2.talaria.ui.transcript.SpeakerToggle
import kotlinx.coroutines.flow.filter
import me.zerot2.talaria.voice.VoicePhase
import me.zerot2.talaria.voice.microphone
import me.zerot2.talaria.voice.playSpeech
import me.zerot2.talaria.voice.whileSpoken
import me.zerot2.talaria.voice.LoudnessDetector
import me.zerot2.talaria.voice.MAX_RECORDING_BYTES
import me.zerot2.talaria.voice.MIC_RATE
import me.zerot2.talaria.voice.VoiceModels
import androidx.compose.material3.Slider
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.stateDescription
import me.zerot2.talaria.ui.components.SettingsSwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn

/**
 * The Voice screen: one face to talk to one bot, and ways to what has been said and to the options.
 * A press of the face starts a conversation in which what is heard is sent as an ordinary message
 * to the bot's own chat and the reply is read out, again and again until nobody speaks. Starting
 * it is the user's word that what they say next may be sent; what the bot then asks to be allowed
 * is still answered on the screen. Nothing else is shown: what was said is in the bot's chat.
 *
 * @param onClose goes back to the chat it was opened from, where everything said here is kept
 * @param onOpenSpeechSettings shows where the bot's speech services are set up
 */
@Composable
internal fun VoiceHome(
    container: AppContainer,
    dash: Dashboard,
    roster: BotsViewModel,
    onClose: () -> Unit,
    onOpenSpeechSettings: (Bot) -> Unit,
) {
    LifecycleStartEffect(roster) {
        roster.setActive(true)
        onStopOrDispose { roster.setActive(false) }
    }
    val bots = roster.state.bots.filterNot { it.hidden }
    val wanted = container.preferences.voiceBot
    val bot = bots.firstOrNull { it.profile == wanted } ?: bots.firstOrNull()
    var options by rememberSaveable { mutableStateOf(false) }
    val setup = bot?.let { rememberSpeechSetup(dash, it.profile) }
    val botKey = bot?.let { "${dash.id}:${it.profile}" }.orEmpty()
    val inLive = container.preferences.voiceLive(botKey)
    val chooseLive = { live: Boolean -> container.preferences.chooseVoiceLive(botKey, live) }
    // The chosen bot's chat, null until it has one.
    var chat by remember(dash.id, bot?.profile) { mutableStateOf(bot?.chat?.id) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) { innerPadding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(innerPadding)) {
            // The face is as large as the window lets it be.
            val face = minOf(maxWidth * .82f, maxHeight * .46f, 340.dp)
            Column(Modifier.fillMaxSize()) {
                when {
                    bot == null && !roster.state.loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    bot == null || setup == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        EmptyState(roster.state.error?.let { errorText(it) } ?: stringResource(R.string.bots_empty), icon = R.drawable.ic_bot.takeIf { roster.state.error == null })
                    }
                    else -> {
                        // The bot's chat is made when it is first spoken to or asked for, not by looking at this screen.
                        val known = chat
                        if (known == null) {
                            Unstarted(
                                face, container.preferences.voiceCharacter,
                                opening = roster.state.opening == bot.profile,
                                problem = roster.state.openError,
                                onStart = { roster.open(bot) { chat = it } },
                                setup = setup, inLive = inLive, onChooseLive = chooseLive,
                                onOpenSpeechSettings = { onOpenSpeechSettings(bot) },
                            )
                        } else {
                            key(dash.id, bot.profile, known) {
                                Conversation(
                                    container, dash, bot, known, face, setup, inLive, chooseLive,
                                    onOpenSpeechSettings = { onOpenSpeechSettings(bot) },
                                )
                            }
                        }
                    }
                }
            }
            // What was said and answered is in the bot's chat, where this goes back to.
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopStart).padding(Spacing.extraSmall)) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.voice_home_open_chat), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.align(Alignment.TopEnd).padding(Spacing.extraSmall)) {
                SpeakerToggle(container.preferences.voiceOutput)
                IconButton(onClick = { options = true }) {
                    Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.voice_options), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (options) {
        VoiceOptions(
            bots, bot, roster.avatars::get, onChooseBot = { container.preferences.chooseVoiceBot(it.profile) },
            character = container.preferences.voiceCharacter, onChooseCharacter = container.preferences::chooseVoiceCharacter,
            setup = setup, inLive = inLive, onChooseLive = chooseLive,
            pause = container.preferences.voicePause, onChoosePause = container.preferences::chooseVoicePause,
            smartTurn = container.preferences.voiceSmartTurn, onChooseSmartTurn = container.preferences::chooseVoiceSmartTurn,
            onOpenSpeechSettings = { bot?.let(onOpenSpeechSettings) },
            onDismiss = { options = false },
        )
    }
}

/** The room at the top, under the buttons there. */
@Composable
private fun TopRoom() {
    Spacer(Modifier.height(64.dp))
}

/**
 * The screen below its top: the face in the middle and next to nothing else. [above] is what must
 * be read or answered before the conversation can go on, and takes the room over the face when
 * there is any; [notice] is one line of what stands in the way.
 */
@Composable
private fun ColumnScope.Stage(
    above: (@Composable ColumnScope.() -> Unit)?,
    face: @Composable () -> Unit,
    notice: @Composable () -> Unit,
) {
    if (above != null) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.large, vertical = Spacing.small),
            verticalArrangement = Arrangement.spacedBy(Spacing.medium), horizontalAlignment = Alignment.CenterHorizontally,
            content = above,
        )
    } else {
        Spacer(Modifier.weight(1f))
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { face() }
    // Its room is kept whether or not it says anything, so that the face does not move when it does.
    Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = Spacing.extraLarge), contentAlignment = Alignment.Center) { notice() }
    if (above == null) Spacer(Modifier.weight(1f))
    Spacer(Modifier.height(Spacing.large))
}

/** One line of what stands in the way. */
@Composable
private fun Notice(text: String, isError: Boolean = true) {
    Text(
        text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** A bot that has no chat yet: the first press makes one. */
@Composable
private fun ColumnScope.Unstarted(face: Dp, character: VoiceCharacter, opening: Boolean, problem: Throwable?, onStart: () -> Unit, setup: SpeechSetup, inLive: Boolean, onChooseLive: (Boolean) -> Unit, onOpenSpeechSettings: () -> Unit) {
    TopRoom()
    val unset = setup.stands(inLive)
    Stage(
        above = if (!unset) null else ({ SpeechSetupCard(setup, inLive, onOpenSpeechSettings) { onChooseLive(!inLive) } }),
        face = { VoiceFace(character, if (opening) VoicePhase.Recognising else VoicePhase.Idle, level = { 0f }, enabled = !opening, size = if (unset) minOf(face, 120.dp) else face, onPress = onStart) },
        notice = { problem?.let { Notice(errorText(it)) } },
    )
}

@Composable
private fun ColumnScope.Conversation(container: AppContainer, dash: Dashboard, bot: Bot, chat: String, face: Dp, setup: SpeechSetup, inLive: Boolean, onChooseLive: (Boolean) -> Unit, onOpenSpeechSettings: () -> Unit) {
    val context = LocalContext.current
    val own = bot.profile
    val target = own.ifEmpty { null }
    val model = viewModel(key = "voice:${dash.id}:$chat:$own") {
        TranscriptViewModel(
            ChatApi(dash.dashboard) { target }, SettingsApi(dash.dashboard) { target }, dash.session, dash.socketHttp,
            chat, bot.title, container.attachments, MediaLoader(MediaApi(dash.dashboard) { target }),
            dash.cache, dash.session.dataScope(own), dash.seen,
            profile = target, pinnedProfile = own,
        )
    }
    val speech = remember(dash, own) { Speech(dash.dashboard, dash.session, dash.socketHttp, target) }
    val scope = rememberCoroutineScope()
    var level by remember { mutableFloatStateOf(0f) }
    var muted by remember(speech) { mutableStateOf(false) }
    var live by remember { mutableStateOf(false) }
    var liveNotice by remember { mutableIntStateOf(0) }
    val loop = remember(model, speech) {
        VoiceLoop(
            scope = scope,
            hear = { partial, finished ->
                level = 0f
                val models = VoiceModels.get(context)
                val preferences = container.preferences
                val pause = preferences.voicePause
                val gate = SpeechGate(
                    detector = models?.detector() ?: LoudnessDetector(),
                    pauseMillis = pause,
                    judge = models?.judge?.takeIf { preferences.voiceSmartTurn },
                )
                coroutineScope {
                    // By the clock as well as by the sound: a microphone that delivers too slowly must not hold the conversation open.
                    val limit = launch {
                        delay(MAX_RECORDING_BYTES / 2L / MIC_RATE * 1000 + 15_000)
                        finished.complete(Unit)
                    }
                    try {
                        // The models run off the main thread, and the judge may take a tenth of a second.
                        val spoken = microphone(finished).filter { !muted }.whileSpoken(gate, finished) { level = it }.flowOn(Dispatchers.Default)
                        speech.transcribe(spoken, partial)
                    } finally {
                        limit.cancel()
                    }
                }
            },
            ask = model::spokenTurn,
            say = { text, sounding -> playSpeech(speech, text, context.cacheDir, inCall = true, sounding = sounding) },
            stopWork = model::stop,
        )
    }
    // As for the chat itself: connected only while on screen, and a reply still running when the
    // user leaves is handed to the watcher, which notifies when it ends or needs an answer.
    // Loaded before the first press, so that listening starts at once.
    LaunchedEffect(Unit) { VoiceModels.get(context) }
    LifecycleStartEffect(model) {
        model.storedId?.let { ReplyWatchService.stopWatching(context, dash.id, it, model.watchProfile) }
        model.setActive(true)
        onStopOrDispose {
            loop.end()
            live = false
            val id = model.storedId
            if (id != null && model.state.running) ReplyWatchService.watch(context, dash.id, id, model.state.title, model.watchProfile)
            model.setActive(false)
        }
    }
    val startCall = {
        loop.end()
        liveNotice = 0
        live = true
    }
    // Changing the way of talking ends what was going on the other way.
    LaunchedEffect(inLive) {
        loop.end()
        live = false
    }
    var denied by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        if (granted) {
            if (inLive) startCall() else loop.press()
        }
    }
    val state = model.state
    val ready = state.link == Link.Ready
    val phase = loop.phase
    val idle = phase == VoicePhase.Idle && !live
    LaunchedEffect(idle) { if (idle) muted = false }
    TopRoom()
    // Nothing to see: a live call brings its own, with the button to mute it.
    if (!idle && !live) CallAudio(container.preferences.voiceOutput)
    val request = state.pending.firstOrNull()
    val unread = loop.unspoken?.let { loop.reply.takeIf(String::isNotBlank) }
    // A failed turn may have been the setup's doing.
    val trouble = loop.error ?: loop.unspoken
    LaunchedEffect(trouble) { if (trouble != null) setup.recheck() }
    // Only between turns: nothing about the setup may crowd out a conversation in progress.
    val unset = idle && setup.stands(inLive)
    val waitsForUser = request != null || unread != null || unset
    val size by animateDpAsState(if (waitsForUser) minOf(face, if (unset) 120.dp else 150.dp) else face, label = "Face")
    Stage(
        above = if (!waitsForUser) null else ({
            // The reply could not be read out: here it is to be read.
            if (unread != null) Text(unread, style = MaterialTheme.typography.bodyLarge)
            if (unset) SpeechSetupCard(setup, inLive, onOpenSpeechSettings) { onChooseLive(!inLive) }
            // The agent waits for the user: these are answered by hand, never by voice.
            when (request) {
                is ApprovalRequest -> {
                    LaunchedEffect(request) { model.approvalVisible(request) }
                    Text(stringResource(R.string.voice_home_needs_you), color = MaterialTheme.colorScheme.tertiary, textAlign = TextAlign.Center)
                    ApprovalCard(request, onAnswer = { model.answer(request, it) })
                }
                is ClarifyRequest -> ClarifyCard(request, onAnswer = { model.answer(request, it, false) }, onSkip = { model.answer(request, emptyMap(), true) })
                is SetupRequest -> OnboardingCard(request) { model.answerSetup(request, it) }
                is SecretRequest -> SecretCard(request, onAnswer = { model.answer(request, it) })
                null -> Unit
            }
        }),
        face = {
            if (live) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    VoicePeer(speech.live::connect, ask = { words -> model.spokenTurn(words, "", false) }, autoSend = true, output = container.preferences.voiceOutput) { message, _ ->
                        live = false
                        liveNotice = message
                    }
                    TextButton(onClick = { live = false }) { Text(stringResource(R.string.voice_hangup)) }
                }
            } else {
                val canStart = ready && (!inLive || setup.live == LiveOffer.Available)
                VoiceFace(container.preferences.voiceCharacter, phase, level = { level }, enabled = canStart || phase != VoicePhase.Idle, size = size, sounding = loop.sounding) {
                    if (phase == VoicePhase.Idle && ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        permission.launch(Manifest.permission.RECORD_AUDIO)
                    } else if (phase == VoicePhase.Idle && inLive) {
                        startCall()
                    } else {
                        loop.press()
                    }
                }
            }
        },
        notice = {
            val failed = loop.error
            val unspoken = loop.unspoken
            when {
                denied -> Notice(stringResource(R.string.voice_permission))
                failed != null -> Notice(errorText(failed))
                unspoken != null -> Notice(stringResource(R.string.voice_home_unspoken, errorText(unspoken)))
                liveNotice != 0 -> Notice(stringResource(liveNotice), isError = false)
                else -> LinkNotice(state.link, model::retryNow)
            }
        },
    )
}

/** How far the mouth is open at this point of the turn: syllables, louder and softer by turns. */
private fun mouth(turn: Float, syllables: Int): Float {
    val tau = 2 * PI.toFloat()
    return abs(sin(tau * turn * syllables) * (.55f + .45f * sin(tau * turn * 5)))
}

/**
 * The one button, as a face. It nods slowly while nothing happens, looks at the user while it
 * listens, looks up and has thoughts while the bot works, and speaks while the reply is read.
 * Whose face it is, [character] says: the drawn one, or a pictured one whose pictures are changed
 * and tilted to the same effect.
 */
@Composable
private fun VoiceFace(character: VoiceCharacter, phase: VoicePhase, level: () -> Float, enabled: Boolean, size: Dp, sounding: Boolean = false, onPress: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val frames = character.frames
    val head = CircleShape
    val thinks = phase == VoicePhase.Recognising || phase == VoicePhase.Waiting
    val skin by animateColorAsState(if (enabled) colors.primary else colors.surfaceContainerHighest, label = "Head")
    // The drawn head wears the app icon's colours, whatever the appearance.
    val orb by animateColorAsState(if (enabled) OrbSand else colors.surfaceContainerHighest, label = "Orb")
    val orbInk by animateColorAsState(if (enabled) OrbInk else colors.onSurfaceVariant, label = "Orb features")
    val accent = colors.tertiary
    val clock = rememberInfiniteTransition(label = "Voice face")
    // Whole numbers of every movement fit in one turn, so that the turn can start again unseen.
    val turning = clock.animateFloat(0f, 1f, infiniteRepeatable(tween(4800, easing = LinearEasing)), label = "Turn")
    val turn by turning
    val breath by clock.animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "Breath")
    // The microphone's level is read here and in the drawing only, never while composing: it changes
    // ten times a second, and nothing but the picture has to follow it.
    val loudness = remember { Animatable(0f) }
    LaunchedEffect(phase) {
        if (phase != VoicePhase.Listening) loudness.animateTo(0f)
        else snapshotFlow(level).collectLatest { loudness.animateTo(it.coerceIn(0f, 1f), spring(stiffness = Spring.StiffnessMediumLow)) }
    }
    // Where the head is turned, up being less than nothing, and how far it nods about that.
    val gaze by animateFloatAsState(
        when (phase) {
            VoicePhase.Idle -> 0f
            VoicePhase.Listening -> -.10f
            VoicePhase.Recognising, VoicePhase.Waiting -> -.50f
            VoicePhase.Speaking -> .06f
        },
        tween(520), label = "Gaze",
    )
    val nod by animateFloatAsState(
        when (phase) {
            VoicePhase.Idle -> if (enabled) .34f else 0f
            VoicePhase.Listening -> .05f
            VoicePhase.Recognising, VoicePhase.Waiting -> .34f
            VoicePhase.Speaking -> .12f
        },
        tween(520), label = "Nod",
    )
    val nods = when (phase) {
        VoicePhase.Idle -> 1
        VoicePhase.Speaking -> 6
        else -> 3
    }
    val pondering by animateFloatAsState(if (thinks) 1f else 0f, tween(420), label = "Pondering")
    // The lips and the rings move with the sound, not with the asking for it.
    val voicing = phase == VoicePhase.Speaking && sounding
    val talking by animateFloatAsState(if (voicing) 1f else 0f, tween(260), label = "Talking")
    val wide by animateFloatAsState(
        when {
            phase == VoicePhase.Listening -> 1.18f
            thinks -> .82f
            else -> 1f
        },
        label = "Eyes",
    )
    val source = remember { MutableInteractionSource() }
    val held by source.collectIsPressedAsState()
    val press by animateFloatAsState(if (held) .93f else 1f, label = "Press")
    val says = stringResource(
        when (phase) {
            VoicePhase.Idle -> R.string.voice_home_start
            VoicePhase.Listening -> R.string.voice_home_hint_listening
            VoicePhase.Recognising -> R.string.voice_home_hint_recognising
            VoicePhase.Waiting -> R.string.voice_home_hint_waiting
            VoicePhase.Speaking -> R.string.voice_home_hint_speaking
        },
    )
    Box(
        Modifier.size(size)
            .clickable(source, indication = null, enabled = enabled && phase != VoicePhase.Recognising, role = Role.Button, onClick = onPress)
            // Nothing on the screen says in words what is going on: this does, to who cannot see the face.
            .semantics {
                contentDescription = says
                liveRegion = LiveRegionMode.Polite
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val tau = 2 * PI.toFloat()
            val outer = this.size.minDimension / 2
            // A pictured head has ears, wings and horns to leave room for.
            val r = outer * if (frames == null) .62f else .70f
            val pitch = gaze + nod * sin(tau * turn * nods)

            if (enabled) {
                val reach = outer * (1.18f + .10f * breath + .30f * loudness.value)
                drawCircle(Brush.radialGradient(listOf(skin.copy(alpha = .30f), Color.Transparent), center, reach), reach)
            }
            when (phase) {
                VoicePhase.Idle -> Unit
                // A ring of bars that rise with the voice. Two waves going opposite ways keep it moving in silence too.
                VoicePhase.Listening -> {
                    val bars = 56
                    val from = r * 1.15f
                    for (i in 0 until bars) {
                        val angle = tau * i / bars
                        val wave = .5f + (sin(angle * 3 + tau * turn * 4) + sin(angle * 5 - tau * turn * 6)) / 4f
                        val length = r * (.05f + (.08f + .38f * loudness.value) * wave)
                        val way = Offset(cos(angle), sin(angle))
                        drawLine(skin.copy(alpha = .45f + .55f * wave), center + way * from, center + way * (from + length), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                    }
                }
                // Thoughts, drawn above the head below.
                VoicePhase.Recognising, VoicePhase.Waiting -> Unit
                // Its voice going out.
                VoicePhase.Speaking -> if (voicing) for (k in 0 until 3) {
                    val gone = (turn * 3 + k / 3f) % 1f
                    outline(head, r + (outer - r) * gone, accent.copy(alpha = (1f - gone) * .55f), 2.dp.toPx())
                }
            }

            // The whole head dips a little the way it turns, so that the nod is seen from across the room.
            val centre = center + Offset(0f, pitch * r * .07f)
            if (frames == null) scale(press * (1f + .04f * loudness.value), centre) {
                val lift = pitch * r * .40f
                translate(centre.x - r, centre.y - r) {
                    // Flat, as the icon is: a darker facet below a line that tilts as the head nods.
                    orbHead(head.createOutline(Size(2 * r, 2 * r), layoutDirection, this), Size(2 * r, 2 * r), orb, lift)
                }
                // A face turned up or down is seen from an angle: its features move that way and flatten.
                val flat = cos(pitch * .9f)
                val aside = pondering * r * .13f
                val blink = (turn * 2) % 1f
                val shut = if (blink > .94f) sin((blink - .94f) / .06f * PI.toFloat()) else 0f
                val eyeWidth = r * .15f
                val eyeHeight = (r * .36f * wide * flat * (1f - shut)).coerceAtLeast(r * .04f)
                val eyes = centre.y + lift - r * .08f
                for (side in listOf(-1f, 1f)) {
                    drawRoundRect(
                        orbInk, Offset(centre.x + aside + side * r * .30f - eyeWidth / 2, eyes - eyeHeight / 2),
                        Size(eyeWidth, eyeHeight), CornerRadius(eyeWidth / 2),
                    )
                }
                if (talking > .01f) {
                    val open = mouth(turn, 14)
                    val mouthWidth = r * .30f
                    val mouthHeight = r * (.05f + .17f * open) * talking * flat
                    drawRoundRect(
                        orbInk, Offset(centre.x - mouthWidth / 2, centre.y + lift + r * .34f - mouthHeight / 2),
                        Size(mouthWidth, mouthHeight), CornerRadius(mouthHeight / 2),
                    )
                }
            }
        }
        if (frames != null) {
            // Decoded away from the main thread, each once for the app; until one is there, the calm one stands in for it.
            val pictures = frames.all.map { rememberPicture(it, size * .80f) }
            // Which picture: changed only when it is another, not with every frame of the turn.
            val shown by remember(phase, voicing) {
                derivedStateOf {
                    val now = turning.value
                    when (phase) {
                        VoicePhase.Idle -> if ((now * 2) % 1f > .955f) 1 else 0
                        VoicePhase.Listening -> 2
                        VoicePhase.Recognising, VoicePhase.Waiting -> 3
                        VoicePhase.Speaking -> if (!voicing) 0 else mouth(now, 10).let { open -> if (open > .5f) 4 else if (open > .18f) 5 else 0 }
                    }
                }
            }
            val picture = pictures[shown] ?: pictures.firstOrNull { it != null }
            if (picture != null) Image(
                bitmap = picture,
                contentDescription = null,
                modifier = Modifier.size(size * .80f).graphicsLayer {
                    // A flat picture nods by leaning back and forth about its chin.
                    val pitch = gaze + nod * sin(2 * PI.toFloat() * turning.value * nods)
                    rotationX = -pitch * 26f
                    translationY = pitch * this.size.height * .07f
                    cameraDistance = 10f * density
                    transformOrigin = TransformOrigin(.5f, .72f)
                    val grown = press * (1f + .04f * loudness.value)
                    scaleX = grown
                    scaleY = grown
                    alpha = if (enabled) 1f else .45f
                },
                colorFilter = if (enabled) null else ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }),
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            val tau = 2 * PI.toFloat()
            val r = this.size.minDimension / 2 * if (frames == null) .62f else .70f
            if (pondering > .01f) {
                // Three thoughts rising from the head, each the larger the further it has got.
                for (k in 0..2) {
                    val far = k / 2f
                    val lit = .5f + .5f * sin(tau * (turn * 4 - k * .22f))
                    drawCircle(
                        accent.copy(alpha = pondering * (.40f + .60f * lit)),
                        r * (.07f + .07f * far) * (.80f + .30f * lit),
                        Offset(center.x + r * (.80f + .40f * far), center.y - r * (.90f + .40f * far) - r * .05f * lit),
                    )
                }
            }
        }
    }
}

/** The line of [shape] drawn [radius] from the middle: a ring round a round head, a frame round a square one. */
private fun DrawScope.outline(shape: Shape, radius: Float, color: Color, width: Float) {
    translate(center.x - radius, center.y - radius) {
        drawOutline(shape.createOutline(Size(2 * radius, 2 * radius), layoutDirection, this), color, style = Stroke(width))
    }
}

/**
 * The choices behind the gear: whom to talk to, how, and whose face it is.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VoiceOptions(
    bots: List<Bot>,
    chosen: Bot?,
    avatar: (String) -> ImageBitmap?,
    onChooseBot: (Bot) -> Unit,
    character: VoiceCharacter,
    onChooseCharacter: (VoiceCharacter) -> Unit,
    setup: SpeechSetup?,
    inLive: Boolean,
    onChooseLive: (Boolean) -> Unit,
    pause: Int,
    onChoosePause: (Int) -> Unit,
    smartTurn: Boolean,
    onChooseSmartTurn: (Boolean) -> Unit,
    onOpenSpeechSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val pill = LocalAppearance.current.look?.field ?: CircleShape
    val tile = MaterialTheme.shapes.large
    // Opened whole: it is short enough to be seen at once.
    AppBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = Spacing.large)) {
            if (bots.isNotEmpty()) {
                SettingsSection(stringResource(R.string.voice_options_bot))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup().padding(horizontal = Spacing.large),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (choice in bots) {
                        val selected = choice.profile == chosen?.profile
                        Row(
                            Modifier.height(48.dp).clip(pill)
                                .background(if (selected) colors.primaryContainer else colors.surfaceContainerHigh)
                                .then(if (selected) Modifier.border(1.5.dp, colors.primary, pill) else Modifier)
                                .selectable(selected, role = Role.RadioButton) { onChooseBot(choice) }
                                .padding(start = 5.dp, end = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BotAvatar(choice.profile, choice.color, choice.title, 38.dp, image = avatar(choice.profile), textStyle = MaterialTheme.typography.labelLarge)
                            Text(choice.title, Modifier.widthIn(max = 148.dp), color = if (selected) colors.onPrimaryContainer else colors.onSurface, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (setup != null) {
                SettingsSection(stringResource(R.string.voice_talk_title))
                Column(Modifier.selectableGroup()) {
                    val report = setup.report
                    val lacking = when {
                        setup.checking || report == null -> listOf(stringResource(R.string.voice_setup_checking))
                        report.issues.isNotEmpty() -> speechIssueLines(report.issues)
                        report.hearing.isNotEmpty() && report.speaking.isNotEmpty() -> listOf(stringResource(R.string.voice_setup_services, report.hearing, report.speaking))
                        else -> emptyList()
                    }
                    TalkChoice(stringResource(R.string.voice_talk_chained), (listOf(stringResource(R.string.voice_talk_chained_help)) + lacking).joinToString("\n"), selected = !inLive) { onChooseLive(false) }
                    val offered = setup.live == LiveOffer.Available
                    val about = stringResource(
                        when (setup.live) {
                            LiveOffer.Available -> R.string.voice_talk_live_help
                            LiveOffer.Asking -> R.string.voice_talk_live_asking
                            LiveOffer.NeedsKey -> R.string.voice_talk_live_needs_key
                            LiveOffer.Unknown -> R.string.voice_talk_live_unknown
                        },
                    )
                    TalkChoice(stringResource(R.string.voice_talk_live), about, selected = inLive, enabled = offered) { onChooseLive(true) }
                }
                if (setup.live == LiveOffer.NeedsKey) {
                    Text(stringResource(R.string.voice_talk_live_how), Modifier.padding(horizontal = Spacing.extraLarge), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    TextButton(
                        onClick = {
                            onDismiss()
                            onOpenSpeechSettings()
                        },
                        modifier = Modifier.padding(horizontal = Spacing.medium),
                    ) { Text(stringResource(R.string.voice_setup_open)) }
                }
            }
            // Only taking turns waits for the user to finish: a live call hears them as they go.
            if (!inLive) SendingChoices(pause, onChoosePause, smartTurn, onChooseSmartTurn)
            SettingsSection(stringResource(R.string.voice_character))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup().padding(horizontal = Spacing.large),
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                for (one in VoiceCharacter.entries) {
                    val selected = one == character
                    Column(
                        Modifier.clip(tile)
                            .then(if (selected) Modifier.background(colors.primaryContainer).border(2.dp, colors.primary, tile) else Modifier)
                            .selectable(selected, role = Role.RadioButton) { onChooseCharacter(one) }
                            .padding(Spacing.small),
                        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall), horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                            val frames = one.frames
                            if (frames != null) Picture(frames.calm, 72.dp, Modifier.fillMaxSize()) else OrbPicture()
                        }
                        Text(stringResource(one.label), color = if (selected) colors.onPrimaryContainer else colors.onSurface, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(Spacing.medium))
        }
    }
}

/** When what was said is sent: at a pause that sounds like the end, and after how long a silence. */
@Composable
private fun SendingChoices(pause: Int, onChoosePause: (Int) -> Unit, smartTurn: Boolean, onChooseSmartTurn: (Boolean) -> Unit) {
    val manual = pause == 0
    SettingsSection(stringResource(R.string.voice_send_title))
    SettingsSwitchRow(stringResource(R.string.voice_smart_turn), stringResource(R.string.voice_smart_turn_help), checked = smartTurn && !manual, enabled = !manual, onCheckedChange = onChooseSmartTurn)
    val pauses = SpeechGate.PAUSES
    val at = pauses.indexOf(pause).coerceAtLeast(0)
    val said = if (manual) stringResource(R.string.voice_pause_manual)
    else stringResource(R.string.voice_pause_seconds, (pause / 1000.0).toString().removeSuffix(".0"))
    Column(Modifier.padding(horizontal = Spacing.extraLarge, vertical = Spacing.small)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(if (smartTurn && !manual) R.string.voice_pause_smart else R.string.voice_pause), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(said, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = at.toFloat(),
            onValueChange = { onChoosePause(pauses[it.roundToInt().coerceIn(pauses.indices)]) },
            valueRange = 0f..pauses.lastIndex.toFloat(),
            steps = pauses.size - 2,
            modifier = Modifier.semantics { stateDescription = said },
        )
    }
}

/** One way of talking, as a choice among them. */
@Composable
private fun TalkChoice(title: String, about: String, selected: Boolean, enabled: Boolean = true, onChoose: () -> Unit) {
    SettingsRow(
        title,
        modifier = Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onChoose),
        summary = about,
        enabled = enabled,
        trailing = { RadioButton(selected = selected, onClick = null, enabled = enabled) },
    )
}

private val OrbSand = Color(0xFFD9D2BE)
private val OrbInk = Color(0xFF2B2A26)

/** The drawn head in [outline], [box] in size: sand, with a darker facet across its lower part that [lift] tilts. */
private fun DrawScope.orbHead(outline: Outline, box: Size, color: Color, lift: Float) {
    drawOutline(outline, color)
    val w = box.width
    val h = box.height
    val facet = Path().apply {
        moveTo(0f, h * .70f + lift * .5f)
        lineTo(w, h * .52f + lift * .5f)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    clipPath(Path().apply { addOutline(outline) }) {
        drawPath(facet, lerp(color, Color.Black, .10f))
    }
}

/** The drawn face, standing still, for where the characters are chosen. */
@Composable
private fun OrbPicture() {
    val head = CircleShape
    Canvas(Modifier.size(60.dp)) {
        val r = size.minDimension / 2
        orbHead(head.createOutline(size, layoutDirection, this), size, OrbSand, 0f)
        val eye = Size(r * .15f, r * .36f)
        for (side in listOf(-1f, 1f)) {
            drawRoundRect(OrbInk, Offset(center.x + side * r * .30f - eye.width / 2, center.y - r * .08f - eye.height / 2), eye, CornerRadius(eye.width / 2))
        }
    }
}
