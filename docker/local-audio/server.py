import asyncio
import base64
import binascii
import io
import json
import os
import re
import subprocess
import uuid
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

import edge_tts

DEFAULT_VOICE = "pt-BR-FranciscaNeural"
EDGE_VOICES = {DEFAULT_VOICE, "pt-BR-ThalitaMultilingualNeural", "pt-BR-AntonioNeural"}
LFM_VOICES = {
    f"{gender}-{locale}"
    for gender in ("female", "male")
    for locale in ("portuguese", "american-english", "french")
}
FORMATS = {"ogg": "audio/ogg", "wav": "audio/wav", "pcm": "application/octet-stream"}
SAMPLE_RATE = 24000
CHUCKLE = Path(__file__).with_name("ayla-chuckle.mp3")
OLLAMA_URL = os.environ.get("AYLA_AUDIO_OLLAMA_URL", "http://ollama:11434").rstrip("/")
MODEL = os.environ.get("AYLA_LOCAL_AUDIO_MODEL", "lfm3-audio")
if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.:-]*", MODEL) or "cloud" in MODEL.lower():
    raise ValueError("Configure a local Ollama audio model")


def ffmpeg(input_data, *args):
    return subprocess.run(
        ["ffmpeg", "-nostdin", "-v", "error", "-threads", "1", *args, "pipe:1"],
        input=input_data, capture_output=True, check=True, timeout=35,
    ).stdout


def wav_file(pcm, rate):
    output = io.BytesIO()
    with wave.open(output, "wb") as wav:
        wav.setparams((1, 2, rate, 0, "NONE", "not compressed"))
        wav.writeframes(pcm)
    return output.getvalue()


def ollama(path, payload, content_type):
    request = Request(OLLAMA_URL + path, data=payload, headers={"Content-Type": content_type}, method="POST")
    # LFM3-Audio can need over a minute on its first load; subsequent calls
    # stay warm and return promptly.
    with urlopen(request, timeout=180) as response:
        return response.read()


def transcribe(body):
    language = body.get("language", "pt")
    if language not in ("pt", "en", "fr"):
        raise ValueError("unsupported transcription language")
    data = base64.b64decode(body["data"], validate=True)
    if len(data) > 6 * 1024 * 1024:
        raise ValueError("audio too large")
    try:
        pcm = ffmpeg(data, "-i", "pipe:0", "-vn", "-ac", "1", "-ar", "16000", "-f", "s16le")
    except subprocess.CalledProcessError as error:
        raise ValueError("invalid audio input") from error
    if not any(pcm):
        return "text/plain; charset=utf-8", b""
    boundary = uuid.uuid4().hex
    parts = []
    for name, value in {"model": MODEL, "language": language, "response_format": "text"}.items():
        parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"\r\n\r\n{value}\r\n'.encode())
    parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="audio.wav"\r\n'
                 'Content-Type: audio/wav\r\n\r\n'.encode() + wav_file(pcm, 16000))
    parts.append(f'\r\n--{boundary}--\r\n'.encode())
    text = ollama("/v1/audio/transcriptions", b"".join(parts), "multipart/form-data; boundary=" + boundary)
    return "text/plain; charset=utf-8", text


async def synthesize_edge(text, voice, speed, pitch):
    speech = edge_tts.Communicate(
        text, voice=voice, rate=f"{round((speed - 1.0) * 100):+d}%", pitch=f"{pitch:+d}Hz",
    )
    audio = bytearray()
    async with asyncio.timeout(90):
        async for chunk in speech.stream():
            if chunk["type"] == "audio":
                audio.extend(chunk["data"])
                if len(audio) > 6 * 1024 * 1024:
                    raise RuntimeError("Edge TTS audio too large")
    if not audio:
        raise RuntimeError("Edge TTS returned empty audio")
    return audio


def synthesize_lfm(text, voice, speed, pitch):
    pcm = bytearray()
    while text:
        split = len(text) if len(text) <= 4000 else text.rfind(" ", 0, 4000)
        if split < 1:
            split = 4000
        part, text = text[:split], text[split:].lstrip()
        pcm.extend(ollama("/v1/audio/speech", json.dumps({
            "model": MODEL, "voice": voice, "input": part, "response_format": "pcm",
        }).encode(), "application/json"))
    if not pcm or len(pcm) % 2:
        raise RuntimeError("Ollama returned empty or invalid speech PCM")
    rate = round(SAMPLE_RATE * (180 + pitch) / 180)
    tempo = speed * SAMPLE_RATE / rate
    filters = f"asetrate={rate},aresample={SAMPLE_RATE},atempo={tempo ** 0.5},atempo={tempo ** 0.5}"
    return ffmpeg(pcm, "-f", "s16le", "-ar", str(SAMPLE_RATE), "-ac", "1",
                  "-i", "pipe:0", "-af", filters, "-f", "s16le")


def speak(body):
    text = body.get("text")
    if not isinstance(text, str) or not text.strip():
        raise ValueError("speech text is required")
    text = text.strip()[:6000]
    voice = str(body.get("voice", DEFAULT_VOICE)).strip()
    if voice not in EDGE_VOICES and voice not in LFM_VOICES:
        raise ValueError("unsupported voice")
    output = str(body.get("format", "wav")).lower()
    try:
        speed = float(body.get("speed", 1.0))
    except (TypeError, ValueError):
        speed = 1.0
    try:
        pitch = int(body.get("pitchHz", 0))
    except (TypeError, ValueError):
        pitch = 0
    speed = max(0.75, min(1.50, speed))
    pitch = max(-50, min(50, pitch))
    if output not in FORMATS:
        output = "wav"
    if voice in EDGE_VOICES:
        mp3 = asyncio.run(synthesize_edge(text, voice, speed, pitch))
        pcm = ffmpeg(mp3, "-i", "pipe:0", "-ac", "1", "-ar", str(SAMPLE_RATE), "-f", "s16le")
    else:
        pcm = synthesize_lfm(text, voice, speed, pitch)
    if body.get("chuckle") is True:
        laugh = ffmpeg(CHUCKLE.read_bytes(), "-i", "pipe:0", "-ac", "1", "-ar", str(SAMPLE_RATE),
                       "-af", "volume=0.65", "-f", "s16le")
        pcm = laugh + bytes(SAMPLE_RATE * 2 * 80 // 1000) + pcm
    if output == "ogg":
        return FORMATS[output], ffmpeg(pcm, "-f", "s16le", "-ar", str(SAMPLE_RATE), "-ac", "1",
                                     "-i", "pipe:0", "-ar", "48000", "-c:a", "libopus", "-application", "voip", "-f", "ogg")
    return FORMATS[output], wav_file(pcm, SAMPLE_RATE) if output == "wav" else pcm


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        if self.path not in {"/transcribe", "/speak"}:
            self.send_error(404)
            return
        try:
            length = int(self.headers.get("Content-Length", 0))
            if not 0 < length <= 9 * 1024 * 1024:
                raise ValueError("invalid body size")
            self.connection.settimeout(10)
            body = json.loads(self.rfile.read(length))
            content_type, data = transcribe(body) if self.path == "/transcribe" else speak(body)
        except (ValueError, KeyError, TypeError, AttributeError, binascii.Error) as error:
            self.log_error("Invalid local audio input: %s", type(error).__name__)
            self.send_error(422, "Invalid local audio input")
            return
        except HTTPError as error:
            status = 503 if error.code in {404, 429, 503} else 502
            error.close()
            self.send_error(status, "Local Ollama audio request failed")
            return
        except Exception as error:
            self.log_error("Local audio processing failed: %s", type(error).__name__)
            self.send_error(502, "Local audio processing failed")
            return
        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


with ThreadingHTTPServer(("0.0.0.0", 8091), Handler) as server:
    server.serve_forever()
