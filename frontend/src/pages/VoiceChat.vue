<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, shallowRef } from 'vue'
import { useRoute } from 'vue-router'
import DOMPurify from 'dompurify'
import { marked } from 'marked'
import Icon from '../components/Icon.vue'
import { acknowledgeChatJob, previewVoiceStream, submitChatJob, waitForChatJob } from '../lib/chatQueue'
import { openVoiceCapture } from '../lib/voiceCapture'
import { playStreamedSpeech, preloadChuckle, requestSpeech } from '../lib/streamedSpeech'

const route = useRoute()
const initialId = typeof route.query.conversationId === 'string' ? route.query.conversationId : null
const conversationId = ref(initialId)
const active = ref(false)
const starting = ref(false)
const muted = ref(false)
const capturing = ref(false)
const speaking = ref(false)
const processing = ref(0)
const background = ref(0)
const level = ref(0)
const error = ref('')
const showText = ref(true)
const turns = ref([])
const lastSpoken = shallowRef(null)
const pendingReplies = ref([])
const voiceInterruptions = ref(false)
const readyReplies = []
let room, microphone, stopPlayback, playingReply, playbackTimer
let nextPlaybackAt = 0

const status = computed(() => {
  if (starting.value) return 'Aguardando o microfone…'
  if (speaking.value) return 'Ayla está falando'
  if (!active.value) return 'Conversa por voz'
  if (capturing.value) return 'Ouvindo você…'
  if (muted.value) return 'Microfone silenciado'
  if (turns.value.some((turn) => turn.phase === 'transcribing')) return 'Transcrevendo sua fala…'
  if (processing.value) return 'Ayla está preparando a resposta…'
  return 'Pode falar'
})
const turnStatus = {
  transcribing: 'Transcrevendo sua fala…',
  preparing: 'Preparando a resposta…',
  working: 'Processando seu pedido…',
  generating: 'Respondendo…',
  ready: 'Preparando o áudio…',
  speaking: 'Lendo a resposta…',
  interrupted: 'Leitura interrompida',
  pending: 'Pedido disponível no chat',
}
const chatLink = computed(() => ({
  path: '/chat',
  query: conversationId.value ? { conversationId: conversationId.value } : {},
}))

function setLevel(value) { level.value = Math.round(value * 20) / 20 }

async function start() {
  if (room) return
  error.value = ''
  starting.value = true
  const connection = {
    controller: new AbortController(), admissions: Promise.resolve(), turn: 0,
    heardThrough: 0,
  }
  room = connection
  void preloadChuckle()
  try {
    const opened = await openVoiceCapture({
      signal: connection.controller.signal,
      isPlaying: () => speaking.value,
      canInterruptPlayback: () => voiceInterruptions.value,
      onLevel: setLevel,
      onSpeech() {
        capturing.value = true
        interrupt(false)
      },
      onUtterance(blob, problem) {
        capturing.value = false
        if (problem) error.value = problem
        if (blob) void sendTurn(connection, blob)
        else playReady()
      },
      onError(message) {
        end()
        error.value = message
      },
    })
    if (room !== connection) return
    microphone = opened
    active.value = true
  } catch (failure) {
    if (room !== connection) return
    end()
    error.value = failure.name === 'NotAllowedError'
      ? 'Permita o uso do microfone nas configurações do navegador para conversar.'
      : failure.name === 'NotFoundError'
        ? 'Nenhum microfone foi encontrado neste dispositivo.'
        : failure.message || 'Não consegui ativar o microfone.'
  } finally {
    if (room === connection) starting.value = false
  }
}

function rememberReply(reply) {
  if (reply && !pendingReplies.value.some((item) => item.key === reply.key))
    pendingReplies.value = [...pendingReplies.value, reply]
}

function interrupt(keepReply = true) {
  if (!playingReply) return
  if (playingReply.row) {
    playingReply.row.phase = 'interrupted'
    playingReply.row.readingPart = null
  }
  if (playingReply.group) {
    playingReply.group.interrupted = true
    for (let index = readyReplies.length - 1; index >= 0; index--) {
      if (readyReplies[index].group !== playingReply.group) continue
      const [discarded] = readyReplies.splice(index, 1)
      discarded.prepared?.controller.abort()
    }
  } else if (keepReply || playingReply.background) rememberReply(playingReply)
  else void acknowledgeChatJob(playingReply.jobId)
  stopPlayback?.()
}

function end() {
  const connection = room
  room = null
  connection?.controller.abort()
  clearTimeout(playbackTimer)
  nextPlaybackAt = 0
  microphone = null
  interrupt()
  for (const reply of readyReplies.splice(0)) {
    reply.prepared?.controller.abort()
    if (!reply.group) rememberReply(reply)
  }
  for (const turn of turns.value) {
    if (['transcribing', 'preparing', 'working', 'generating', 'ready'].includes(turn.phase))
      turn.phase = turn.job ? 'pending' : 'interrupted'
  }
  processing.value = background.value = 0
  active.value = starting.value = capturing.value = muted.value = false
  setLevel(0)
}

function toggleMute() {
  muted.value = !muted.value
  capturing.value = false
  microphone?.setMuted(muted.value)
  playReady()
}

function uploadData(blob) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(reader.result.split(',')[1])
    reader.onerror = () => reject(new Error('Não consegui ler o áudio do microfone.'))
    reader.readAsDataURL(blob)
  })
}

async function sendTurn(connection, blob) {
  if (room !== connection) return
  const signal = connection.controller.signal
  const turn = ++connection.turn
  const row = reactive({
    id: crypto.randomUUID(), heard: '', answer: '', parts: [], supplement: '',
    phase: 'transcribing', readingPart: null, error: '', job: false,
  })
  turns.value = [row, ...turns.value.slice(0, 19)]
  const stream = { clips: [], row, interrupted: false }
  const interruptedVoice = connection.heardThrough < turn - 1
  for (let index = readyReplies.length - 1; index >= 0; index--) {
    if (readyReplies[index].background) continue
    const [superseded] = readyReplies.splice(index, 1)
    superseded.prepared?.controller.abort()
    if (superseded.row) superseded.row.phase = 'interrupted'
    void acknowledgeChatJob(superseded.jobId)
  }
  error.value = ''
  processing.value++

  // Preserve order through transcription and admission. The durable job runs independently.
  const accepted = connection.admissions.then(async () => {
    signal.throwIfAborted()
    const data = await uploadData(blob)
    signal.throwIfAborted()
    const base = { conversationId: conversationId.value, liveVoice: true, interruptedVoice }
    const preview = await previewVoiceStream({
      ...base, message: 'Mensagem de voz', audios: [{ mimeType: 'audio/wav', data }],
    }, {
      signal,
      onTranscript(text) {
        if (room !== connection) return
        row.heard = text
        row.phase = 'preparing'
      },
      onSpeech: (chunk) => queueSpeechChunk(connection, turn, stream, chunk),
    })
    signal.throwIfAborted()
    if (preview.conversationId) conversationId.value = preview.conversationId
    if (preview.transcript) row.heard = preview.transcript
    if (preview.replied) return { preview }
    if (!preview.transcript) throw new Error('Não consegui entender o áudio. Pode repetir essa parte?')
    const job = await submitChatJob({
      ...base, conversationId: conversationId.value, message: preview.transcript,
    }, { signal })
    row.job = Boolean(job.id)
    row.phase = room === connection ? 'working' : row.job ? 'pending' : 'interrupted'
    if (room === connection && job.conversationId) conversationId.value = job.conversationId
    return { job, transcript: preview.transcript, background: Boolean(preview.hold) }
  })
  connection.admissions = accepted.catch(() => {})

  let outcome
  try {
    outcome = await accepted
    if (room !== connection) return
    if (outcome.preview) {
      const preview = outcome.preview
      if (row.parts.length) finishStream(connection, turn, stream, preview)
      else queueReply(connection, { turn, row, heard: preview.transcript, answer: preview.response,
        voiceTurn: preview.voiceTurn, audio: preview.audio, background: preview.voiceTurn?.toolResult })
    }
  } catch (failure) {
    if (row.parts.length) finishStream(connection, turn, stream, null)
    if (room === connection) {
      row.phase = 'failed'
      row.error = failure.status === 422 ? 'Não peguei essa parte. Pode repetir?'
        : failure.message || 'Não consegui ouvir essa fala. Pode repetir?'
    }
    return
  } finally {
    if (room === connection) {
      processing.value--
      playReady()
    }
  }
  if (!outcome.job || room !== connection) return
  if (outcome.background) background.value++
  try {
    const job = outcome.job
    const result = job.id ? await waitForChatJob(job, { signal, pollInterval: 650 }) : job
    if (room !== connection) return
    const complete = !result.jobStatus || result.jobStatus === 'COMPLETED'
    if (!complete) {
      row.phase = 'failed'
      row.error = result.response
      return
    }
    const voiceTurn = result.voiceTurn || { speech: result.response }
    queueReply(connection, { turn, row, heard: voiceTurn.transcript || outcome.transcript,
      answer: result.response, voiceTurn, audio: result.audio, jobId: result.jobId,
      background: outcome.background || voiceTurn.toolResult === true })
  } catch (failure) {
    if (room === connection) {
      row.phase = 'pending'
      row.error = failure.message || 'Não consegui acompanhar o pedido.'
    }
  } finally {
    if (room === connection && outcome.background) background.value--
  }
}

function queueSpeechChunk(connection, turn, group, chunk) {
  if (room !== connection) return
  const partIndex = group.row.parts.push(chunk.speech) - 1
  if (turn !== connection.turn || group.interrupted) return
  if (group.row.phase !== 'speaking') group.row.phase = 'generating'
  connection.streaming = group
  group.clips.push(chunk)
  readyReplies.push({ key: crypto.randomUUID(), clip: chunk, turn, connection, group, row: group.row, partIndex,
    prepared: requestSpeech(chunk) })
  playReady()
}

function finishStream(connection, turn, group, preview) {
  group.completed = true
  if (connection.streaming === group) connection.streaming = null
  if (room === connection && preview) {
    group.row.heard = preview.transcript || group.row.heard
    group.row.supplement = preview.textSupplement || ''
    if (group.row.phase !== 'speaking') {
      group.row.phase = group.interrupted || turn !== connection.turn
        ? 'interrupted' : readyReplies.some((reply) => reply.group === group) ? 'ready' : 'done'
    }
  }
  if (room !== connection || turn !== connection.turn) return
  if (group.clips.length) lastSpoken.value = {
    key: crypto.randomUUID(), clips: group.clips, turn, connection, row: group.row,
  }
  playReady()
}

function queueReply(connection, { turn, row, heard, answer, voiceTurn, audio, jobId, background = false }) {
  if (room !== connection) return
  row.heard = heard || row.heard
  if (!row.parts.length) row.answer = answer
  if (!background && turn !== connection.turn) {
    row.phase = 'interrupted'
    void acknowledgeChatJob(jobId)
    return
  }
  const clip = voiceTurn?.speech ? { ...voiceTurn, speech: voiceTurn.speech.slice(0, 6000) } : null
  if (!audio && !clip) {
    row.phase = 'failed'
    row.error = 'Não consegui gerar o áudio da resposta.'
    playReady()
    return
  }
  row.phase = 'ready'
  readyReplies.push({ key: jobId || crypto.randomUUID(), audio, clip, jobId, background, turn, connection, row })
  playReady()
}

function playReady() {
  if (!room || capturing.value || speaking.value || !readyReplies.length) return
  const currentChunk = readyReplies.findIndex((reply) => reply.group && reply.turn === room.turn)
  if ((processing.value || room.streaming) && currentChunk < 0) return
  const delay = nextPlaybackAt - performance.now()
  if (delay > 0) {
    clearTimeout(playbackTimer)
    playbackTimer = setTimeout(playReady, delay)
    return
  }
  const next = currentChunk < 0 ? readyReplies.findIndex((reply) => !reply.background) : currentChunk
  const [reply] = readyReplies.splice(next < 0 ? 0 : next, 1)
  play(reply)
}

function play(reply, clipIndex = 0) {
  stopPlayback?.()
  if (reply.row) {
    reply.row.phase = 'speaking'
    reply.row.error = ''
    reply.row.readingPart = reply.partIndex ?? (reply.clips ? clipIndex : null)
  }
  if (!reply.group) lastSpoken.value = reply
  let dispose
  let finished = false
  function release() {
    if (finished) return false
    finished = true
    dispose?.()
    playingReply = stopPlayback = null
    speaking.value = false
    return true
  }
  function unavailable() {
    if (!release()) return
    if (reply.row) {
      reply.row.phase = 'failed'
      reply.row.readingPart = null
      reply.row.error = 'Não consegui tocar esse trecho.'
    }
    playbackFailed(reply)
    playReady()
  }
  playingReply = reply
  stopPlayback = release
  speaking.value = true
  function ended() {
    if (!release()) return
    if (reply.clips && clipIndex + 1 < reply.clips.length) {
      play(reply, clipIndex + 1)
      return
    }
    if (reply.row) {
      reply.row.readingPart = null
      reply.row.phase = reply.group && !reply.group.completed
        ? 'generating' : readyReplies.some((item) => item.row === reply.row) ? 'ready' : 'done'
    }
    pendingReplies.value = pendingReplies.value.filter((item) => item.key !== reply.key)
    if (room && reply.connection === room
      && (!reply.group || (reply.group.completed && !readyReplies.some((item) => item.group === reply.group))))
      room.heardThrough = Math.max(room.heardThrough, reply.turn)
    void acknowledgeChatJob(reply.jobId)
    nextPlaybackAt = performance.now() + (reply.group ? 100 : 420)
    playReady()
  }
  const prepared = reply.prepared
  delete reply.prepared
  try {
    const clip = reply.clips?.[clipIndex] || reply.clip
    dispose = clip
      ? playStreamedSpeech(clip, microphone?.audioContext, { onEnd: ended, onError: unavailable, prepared })
      : playArchivedAudio(reply.audio, ended, unavailable)
  } catch {
    prepared?.controller.abort()
    unavailable()
  }
}

function playArchivedAudio(audio, ended, unavailable) {
  const bytes = Uint8Array.from(atob(audio.data), (character) => character.charCodeAt(0))
  const url = URL.createObjectURL(new Blob([bytes], { type: audio.mimeType }))
  const player = new Audio(url)
  player.addEventListener('ended', ended, { once: true })
  player.addEventListener('error', unavailable, { once: true })
  void player.play().catch(unavailable)
  return () => {
    player.pause()
    player.removeAttribute('src')
    player.load()
    URL.revokeObjectURL(url)
  }
}

function playbackFailed(reply) {
  rememberReply(reply)
  error.value = 'O dispositivo não conseguiu tocar a resposta. Você pode lê-la ou tentar ouvir novamente.'
  showText.value = true
}

function replay() {
  error.value = ''
  if (lastSpoken.value) play(lastSpoken.value)
}

function resumePending() {
  error.value = ''
  if (pendingReplies.value.length) play(pendingReplies.value[0])
}

function onVisibilityChange() {
  if (document.hidden && (room || speaking.value)) end()
}

function safeMarkdown(text) { return DOMPurify.sanitize(marked.parse(text || '', { async: false })) }

onMounted(() => document.addEventListener('visibilitychange', onVisibilityChange))
onBeforeUnmount(() => {
  document.removeEventListener('visibilitychange', onVisibilityChange)
  end()
})
</script>

<template>
  <section class="voice-room" aria-label="Conversa por voz com Ayla">
    <RouterLink :to="chatLink" class="voice-back"><Icon name="left" :size="17" /> Chat</RouterLink>
    <div class="voice-stage" :class="{ 'is-speaking': speaking, 'is-listening': capturing }" :style="{ '--mic-level': level }">
      <div class="voice-portrait"><img src="/ayla-chat.png" width="256" height="225" alt="" /></div>
      <h1 aria-live="polite">{{ status }}</h1>
      <p v-if="speaking && active">
        {{ voiceInterruptions ? 'Pode me interromper falando ou pelo botão.' : 'Para interromper, use o botão abaixo.' }}
      </p>
      <p v-else-if="!active && !starting && !speaking">Fale naturalmente. Você pode interromper a resposta pelo botão.</p>
      <p v-else-if="muted">Ative o microfone para voltar a falar.</p>
    </div>

    <div class="voice-actions">
      <button v-if="!active && !starting && !speaking" type="button" class="button primary" @click="start">
        <Icon name="mic" /> Iniciar conversa
      </button>
      <template v-else>
        <button v-if="active" type="button" class="button secondary" :aria-pressed="muted" @click="toggleMute">
          <Icon :name="muted ? 'mic-off' : 'mic'" /> {{ muted ? 'Ativar microfone' : 'Silenciar' }}
        </button>
        <button v-if="capturing" type="button" class="button secondary" @click="microphone?.finish()">
          <Icon name="send" /> Enviar fala
        </button>
        <button v-else-if="speaking" type="button" class="button secondary" @click="interrupt">
          <Icon name="stop" /> Interromper
        </button>
        <button v-if="active || starting" type="button" class="button danger" @click="end"><Icon name="close" /> Encerrar</button>
      </template>
    </div>
    <label v-if="active" class="voice-interruption-option">
      <input v-model="voiceInterruptions" type="checkbox" />
      Interromper falando (recomendado usar fones)
    </label>
    <p class="voice-feedback" role="status" aria-atomic="true">{{ error || (background ? 'Pode continuar falando enquanto cuido do seu pedido.' : '') }}</p>

    <div v-if="turns.length" class="voice-transcript">
      <div class="voice-transcript-controls">
        <button type="button" class="button secondary" :aria-expanded="showText" aria-controls="voice-transcript" @click="showText = !showText">
          {{ showText ? 'Ocultar conversa' : 'Ler conversa' }}
        </button>
        <button v-if="pendingReplies.length" type="button" class="button secondary" :disabled="capturing || speaking || !!processing" @click="resumePending">
          <Icon name="volume" :size="17" /> Retomar resposta ({{ pendingReplies.length }})
        </button>
        <button v-if="lastSpoken" type="button" class="button secondary" :disabled="capturing || speaking || !!processing" @click="replay">
          <Icon name="volume" :size="17" /> Ouvir de novo
        </button>
      </div>
      <div id="voice-transcript" v-show="showText">
        <article v-for="turn in turns" :key="turn.id" class="voice-text-turn">
          <p v-if="turn.heard"><strong>Você</strong> {{ turn.heard }}</p>
          <p v-if="turnStatus[turn.phase] || turn.error" class="voice-turn-status">
            {{ turn.error || turnStatus[turn.phase] }}
          </p>
          <template v-if="turn.answer || turn.parts.length">
            <strong>Ayla</strong>
            <div v-if="turn.parts.length" class="message-content">
              <span v-for="(part, index) in turn.parts" :key="index"
                :class="{ 'is-reading': turn.readingPart === index }">{{ part }}{{ ' ' }}</span>
            </div>
            <div v-else class="message-content" :class="{ 'is-reading': turn.phase === 'speaking' }"
              v-html="safeMarkdown(turn.answer)" />
            <div v-if="turn.supplement" class="message-content" v-html="safeMarkdown(turn.supplement)" />
          </template>
        </article>
      </div>
    </div>
  </section>
</template>

<style scoped>
.voice-room { width: min(100%, 48rem); margin: auto; text-align: center; }
.voice-back { display: inline-flex; align-items: center; gap: .25rem; color: var(--muted); float: left; }
.voice-stage { clear: both; padding: clamp(1.8rem, 7vw, 4rem) 0 1.1rem; }
.voice-portrait { display: grid; place-items: center; width: clamp(9rem, 42vw, 13.5rem); aspect-ratio: 1; margin: 0 auto 1.5rem; border: 1px solid var(--accent); border-radius: 50%; background: radial-gradient(circle at 50% 55%, var(--accent-bg), var(--panel) 72%); box-shadow: 0 0 0 .4rem var(--accent-bg); }
.voice-portrait img { display: block; width: 75%; height: auto; }
.is-listening .voice-portrait { transform: scale(calc(1 + var(--mic-level) * .1)); }
.is-speaking .voice-portrait { animation: ayla-voice-pulse 1.5s ease-in-out infinite alternate; }
@keyframes ayla-voice-pulse { to { box-shadow: 0 0 0 .7rem var(--accent-bg), 0 0 2rem var(--accent-bg); } }
.voice-stage h1 { margin: 0 0 .55rem; font-family: 'Manrope Variable', sans-serif; font-size: clamp(1.4rem, 6vw, 2.15rem); }
.voice-stage p, .voice-feedback { color: var(--muted); }
.voice-actions, .voice-transcript-controls { display: flex; justify-content: center; flex-wrap: wrap; gap: .5rem; }
.voice-actions .button, .voice-transcript-controls .button { min-height: 44px; }
.voice-interruption-option { display: inline-flex; align-items: center; gap: .4rem; margin-top: .8rem; color: var(--muted); }
.voice-feedback { min-height: 1.3em; margin: .85rem 0; }
.voice-transcript { margin: 1.2rem auto; }
.voice-text-turn { margin-top: .65rem; padding: .85rem 1rem; text-align: left; overflow-wrap: anywhere; border: 1px solid var(--line); border-radius: .85rem; background: var(--panel); }
.voice-text-turn > p { margin: 0 0 .65rem; color: var(--muted); }
.voice-text-turn strong { display: block; margin-bottom: .15rem; }
.voice-turn-status { font-size: .9rem; }
.is-reading { background: var(--accent-bg); border-radius: .2rem; }
.voice-text-turn :deep(a) { color: var(--accent-strong); text-decoration: underline; }
@media (prefers-reduced-motion: reduce) {
  .is-speaking .voice-portrait { animation: none; }
  .is-listening .voice-portrait { transform: none; }
}
</style>
