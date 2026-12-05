import { api } from './api'

const SAMPLE_RATE = 24000
const FRAME_BYTES = 5760
let chuckleBytes

export function preloadChuckle() {
  // "small chuckle.wav" by Reitanna, CC0. https://freesound.org/people/Reitanna/sounds/234950/
  chuckleBytes ||= fetch('/ayla-chuckle.mp3').then((response) => {
    if (!response.ok) return null
    return response.arrayBuffer()
  }).catch(() => null)
  return chuckleBytes
}

export function requestSpeech(clip) {
  const controller = new AbortController()
  const stream = api('/me/agent/voice/speech-stream', {
    method: 'POST', body: { text: clip.speech, emotion: clip.emotion },
    signal: controller.signal, stream: true,
  })
  void stream.catch(() => {})
  return { controller, stream }
}

/** Plays raw PCM as it arrives. Only the near-term playback buffer is kept in memory. */
export function playStreamedSpeech(clip, sharedContext, { onEnd, onError, prepared }) {
  const AudioContext = window.AudioContext || window.webkitAudioContext
  const context = sharedContext || new AudioContext()
  const { controller, stream } = prepared || requestSpeech(clip)
  const sources = new Set()
  let reader, next = 0, ended = false, stopped = false

  function close() {
    if (stopped) return
    stopped = true
    controller.abort()
    void reader?.cancel().catch(() => {})
    for (const source of sources) source.stop()
    sources.clear()
    if (!sharedContext && context.state !== 'closed') void context.close().catch(() => {})
  }

  function schedule(buffer) {
    const source = context.createBufferSource()
    source.buffer = buffer
    source.connect(context.destination)
    next = Math.max(next, context.currentTime + 0.035)
    source.start(next)
    next += buffer.duration
    sources.add(source)
    source.onended = () => {
      source.disconnect()
      sources.delete(source)
      if (ended && !sources.size && !stopped) onEnd()
    }
  }

  async function readSpeech() {
    const ready = context.resume()
    void ready.catch(() => {})
    const audio = await stream
    controller.signal.throwIfAborted()
    if (!audio) throw new Error('A Ayla não enviou áudio.')
    reader = audio.getReader()
    await ready
    const staging = new Uint8Array(FRAME_BYTES)
    let used = 0
    let hasAudio = false

    async function emit() {
      const length = Math.floor(used / 2)
      if (!length) return
      if (!hasAudio && clip.chuckle) {
        const laugh = await preloadChuckle()
        if (laugh) {
          try {
            const effect = await context.decodeAudioData(laugh.slice(0))
            if (!stopped) schedule(effect)
          } catch {
            // Speech can still play if the optional sound effect is unavailable.
          }
        }
      }
      while (!stopped && next - context.currentTime > 0.75)
        await new Promise((resolve) => setTimeout(resolve, 40))
      if (stopped) return
      const buffer = context.createBuffer(1, length, SAMPLE_RATE)
      const samples = buffer.getChannelData(0)
      const pcm = new DataView(staging.buffer)
      for (let i = 0; i < length; i++) samples[i] = pcm.getInt16(i * 2, true) / 32768
      schedule(buffer)
      hasAudio = true
      used = 0
    }

    while (!stopped) {
      const { done, value } = await reader.read()
      if (done) break
      for (let offset = 0; offset < value.length && !stopped;) {
        const size = Math.min(staging.length - used, value.length - offset)
        staging.set(value.subarray(offset, offset + size), used)
        offset += size
        used += size
        if (used === staging.length) await emit()
      }
    }
    if (stopped) return
    await emit()
    if (!hasAudio) throw new Error('A Ayla não enviou áudio.')
    ended = true
    if (!sources.size && !stopped) onEnd()
  }

  void readSpeech().catch(() => { if (!stopped) onError() })
  return close
}
