# syntax=docker/dockerfile:1

# ===== Giai đoạn build: cài dependencies và build client + server =====
FROM node:22-bookworm-slim AS build
WORKDIR /app
RUN npm install -g pnpm@12.22.0
COPY package.json pnpm-lock.yaml pnpm-workspace.yaml ./
COPY client/package.json client/
COPY server/package.json server/
RUN pnpm install --frozen-lockfile
COPY . .
RUN pnpm build

# ===== Giai đoạn build Whisper cục bộ (chạy miễn phí, không cần API key) =====
FROM node:22-bookworm-slim AS whisper-build
RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates curl cmake build-essential git \
 && git clone --depth 1 --branch v1.9.6 https://github.com/ggml-org/whisper.cpp.git /src/whisper.cpp \
 && cmake -S /src/whisper.cpp -B /src/whisper.cpp/build \
      -DCMAKE_BUILD_TYPE=Release \
      -DBUILD_SHARED_LIBS=OFF \
      -DWHISPER_BUILD_TESTS=OFF \
      -DWHISPER_BUILD_SERVER=OFF \
 && cmake --build /src/whisper.cpp/build -j"$(nproc)" --target whisper-cli \
 && mkdir -p /out \
 && cp /src/whisper.cpp/build/bin/whisper-cli /out/whisper-cli \
 && curl -fL --retry 3 -o /out/ggml-tiny-q5_1.bin \
      https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny-q5_1.bin \
 && rm -rf /var/lib/apt/lists/*

# ===== Giai đoạn chạy: Node + ffmpeg + yt-dlp + Edge-TTS + Whisper cục bộ =====
FROM node:22-bookworm-slim AS runtime
WORKDIR /app

ENV NODE_ENV=production \
    PORT=3000 \
    DATA_DIR=/app/data \
    YTDLP_JS_RUNTIME=node \
    WHISPER_CLI_PATH=/app/whisper/whisper-cli \
    WHISPER_MODEL_PATH=/app/whisper/ggml-tiny-q5_1.bin

RUN apt-get update \
 && apt-get install -y --no-install-recommends ffmpeg python3 python3-pip ca-certificates libgomp1 \
 && pip3 install --no-cache-dir --break-system-packages yt-dlp yt-dlp-ejs edge-tts \
 && rm -rf /var/lib/apt/lists/*

COPY --from=whisper-build /out /app/whisper
COPY --from=build /app/package.json ./package.json
COPY --from=build /app/pnpm-workspace.yaml ./pnpm-workspace.yaml
COPY --from=build /app/pnpm-lock.yaml ./pnpm-lock.yaml
COPY --from=build /app/node_modules ./node_modules
COPY --from=build /app/client/package.json ./client/package.json
COPY --from=build /app/client/dist ./client/dist
COPY --from=build /app/server/package.json ./server/package.json
COPY --from=build /app/server/node_modules ./server/node_modules
COPY --from=build /app/server/dist ./server/dist

RUN mkdir -p /app/data/cache

VOLUME ["/app/data"]
EXPOSE 3000

CMD ["node", "server/dist/index.js"]
