FROM python:3.12-slim

WORKDIR /app
RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg && rm -rf /var/lib/apt/lists/*
RUN pip install --no-cache-dir edge-tts==7.4.2
ENV PYTHONDONTWRITEBYTECODE=1
COPY server.py .
COPY --from=voice-assets ayla-chuckle.mp3 .
USER 65534:65534
EXPOSE 8091
CMD ["python", "server.py"]
