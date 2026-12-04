// This isolated, bundled page owns the microphone and peer. Only Android talks to the dashboard.
const peer = new RTCPeerConnection();
const audio = document.querySelector('audio');
let microphone, events, stopped = false;
let lastUser = '', lastSpeaker = '', latestDelegation = '';
let muted = false;
function setCallMuted(value) {
    muted = value;
    if (microphone) microphone.getAudioTracks().forEach(track => { track.enabled = !muted; });
}
const emit = (kind, text = '') => TalariaVoice.event(kind, text);

function closePeer() {
    if (stopped) return;
    stopped = true;
    if (events && events.readyState === 'open') events.send(JSON.stringify({type: 'session.close'}));
    if (microphone) microphone.getTracks().forEach(track => track.stop());
    audio.srcObject = null;
    peer.close();
}
function finish(kind) {
    if (stopped) return;
    closePeer();
    emit(kind);
}
function commentary(id, text) {
    if (!events || events.readyState !== 'open' || id !== latestDelegation) return;
    const chars = Array.from(text);
    for (let i = 0; i < chars.length; i += 1000) {
        events.send(JSON.stringify({type: 'session.commentary.append', delegation_id: id,
            event_id: 'reply-' + Date.now() + '-' + i, content: chars.slice(i, i + 1000).join('')}));
    }
}
function onEvent(message) {
    let e;
    try { e = JSON.parse(message.data); } catch (_) { return; }
    switch (e.type) {
    case 'session.input_transcript.delta':
        if (lastSpeaker !== 'user') lastUser = '';
        lastSpeaker = 'user';
        lastUser = (lastUser + (e.delta || '')).slice(-12000);
        break;
    case 'session.output_transcript.delta':
        lastSpeaker = 'assistant';
        break;
    case 'session.delegation.created':
        if (e.delegation && e.delegation.id && e.delegation.id !== latestDelegation) {
            latestDelegation = e.delegation.id;
            emit('request', JSON.stringify({id: latestDelegation, text: lastUser}));
        }
        break;
    case 'session.closed': finish('ended'); break;
    case 'error': if (!e.error || e.error.code !== 'context_injection_incomplete') finish('failed'); break;
    }
}
async function start() {
    microphone = await navigator.mediaDevices.getUserMedia({audio: {echoCancellation: true, noiseSuppression: true}});
    if (stopped) { microphone.getTracks().forEach(t => t.stop()); return; }
    setCallMuted(muted);
    emit('microphone');
    microphone.getAudioTracks().forEach(t => peer.addTrack(t, microphone));
    peer.ontrack = event => {
        audio.srcObject = new MediaStream([event.track]);
        audio.play().catch(() => finish('failed'));
    };
    peer.oniceconnectionstatechange = () => {
        if (['failed', 'disconnected'].includes(peer.iceConnectionState)) finish('failed');
    };
    events = peer.createDataChannel('oai-events');
    events.onopen = () => emit('connected');
    events.onmessage = onEvent;
    events.onclose = () => finish('ended');
    await peer.setLocalDescription(await peer.createOffer());
    if (peer.iceGatheringState !== 'complete') {
        await new Promise(resolve => {
            const done = () => { clearTimeout(timer); peer.removeEventListener('icegatheringstatechange', changed); resolve(); };
            const changed = () => { if (peer.iceGatheringState === 'complete') done(); };
            const timer = setTimeout(done, 2000);
            peer.addEventListener('icegatheringstatechange', changed);
            changed();
        });
    }
    if (!stopped) emit('offer', peer.localDescription.sdp);
}
async function acceptAnswer(sdp) {
    try { await peer.setRemoteDescription({type: 'answer', sdp}); } catch (_) { finish('failed'); }
}
window.addEventListener('pagehide', closePeer);
start().catch(() => finish('failed'));
