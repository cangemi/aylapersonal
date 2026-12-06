import { api, ApiError, query } from './api'

export async function waitForChatJob(initial, { onStatus = () => {}, signal, pollInterval = 1000 } = {}) {
  let job = initial
  while (true) {
    if (signal?.aborted)
      throw new DOMException('Consulta interrompida; pedido continua salvo.', 'AbortError')
    onStatus(job)
    if (job.status === 'COMPLETED')
      return { ...job.result, jobId: job.id, jobStatus: 'COMPLETED', retryable: false }
    if (['FAILED', 'NEEDS_REVIEW', 'CANCELLED'].includes(job.status))
      return {
        response: job.message || 'Não consegui concluir esse pedido.',
        conversationId: job.conversationId,
        jobId: job.id,
        availability: job.availability,
        retryable: job.retryable === true,
        jobStatus: job.status,
      }
    await new Promise((resolve) => setTimeout(resolve, pollInterval))
    if (signal?.aborted)
      throw new DOMException('Consulta interrompida; pedido continua salvo.', 'AbortError')
    try {
      job = await api('/chat/jobs/' + job.id, { signal })
    } catch (error) {
      if (![0, 502, 503, 504].includes(error.status)) throw error
      onStatus({
        ...job,
        message: 'A conexão está indisponível. Seu pedido continua salvo; vou aguardar.',
      })
    }
  }
}
export function submitChatJob(body, { signal, idempotencyKey } = {}) {
  return api('/chat', {
    method: 'POST',
    body,
    signal,
    // Keep the key across transport retries; a new key would create a second job.
    headers: { Prefer: 'respond-async', 'Idempotency-Key': idempotencyKey || crypto.randomUUID() },
  })
}
export async function sendQueuedChat(body, options = {}) {
  const accepted = await submitChatJob(body, options)
  return accepted.response ? accepted : waitForChatJob(accepted, options)
}
/** Tenta responder sem ferramentas antes da fila: resposta direta ou frase de espera. */
export function previewChatTurn(body, { signal, timeoutMs = 12000, deferSpeech = false } = {}) {
  // Voice has its own server deadlines for STT and inference. A preview timeout shorter
  // than STT would discard a recording that is still being transcribed.
  const timeout = !deferSpeech && typeof AbortSignal.timeout === 'function' ? AbortSignal.timeout(timeoutMs) : null
  let abort = signal || timeout
  if (signal && timeout && typeof AbortSignal.any === 'function') abort = AbortSignal.any([signal, timeout])
  return api('/chat/turn-preview' + (deferSpeech ? '?deferSpeech=true' : ''), { method: 'POST', body, signal: abort })
}
export async function previewVoiceStream(body, { signal, onSpeech, onTranscript }) {
  let stream
  try {
    stream = await api('/chat/voice-stream', { method: 'POST', body, signal, stream: true })
  } catch (failure) {
    if (failure.status === 404) return previewChatTurn(body, { signal, deferSpeech: true })
    throw failure
  }
  if (!stream) throw new ApiError('Não consegui abrir o áudio da resposta.', 0)
  const reader = stream.getReader()
  const decoder = new TextDecoder()
  let pending = ''
  try {
    while (true) {
      const { value, done } = await reader.read()
      pending += decoder.decode(value, { stream: !done })
      let boundary
      while ((boundary = pending.indexOf('\n')) >= 0) {
        const line = pending.slice(0, boundary).trim()
        pending = pending.slice(boundary + 1)
        if (!line) continue
        let event
        try {
          event = JSON.parse(line)
        } catch {
          throw new ApiError('A resposta por voz foi interrompida.', 0)
        }
        if (event.error) throw new ApiError(event.error, event.status)
        if (event.preview) return event.preview
        if (typeof event.transcript === 'string') onTranscript?.(event.transcript)
        if (event.speech?.speech) onSpeech(event.speech)
      }
      if (done) throw new ApiError('A resposta por voz foi interrompida.', 0)
    }
  } finally {
    void reader.cancel().catch(() => {})
    reader.releaseLock()
  }
}
export const cancelVoiceJob = (id) => api('/chat/jobs/' + id + '/cancel-voice', { method: 'POST' })
export const cancelChatJob = (id) => api('/chat/jobs/' + id + '/cancel', { method: 'POST' })
export const pendingChatJobs = (conversationId) => api('/chat/jobs?' + query({ conversationId }))
export const retryChatJob = async (id, options = {}) =>
  waitForChatJob(
    await api('/chat/jobs/' + encodeURIComponent(id) + '/retry', {
      method: 'POST',
      signal: options.signal,
    }),
    options,
  )
export const acknowledgeChatJob = (id) =>
  id ? api('/chat/jobs/' + id + '/ack', { method: 'POST' }).catch(() => {}) : Promise.resolve()
