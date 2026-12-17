#!/usr/bin/env bash
# Tải model + build whisper-cli cục bộ để nhận dạng audio miễn phí (không cần API key).
# Cần: git, cmake, make, trình biên dịch C++ (clang/g++) và curl.
# Trên Termux: pkg install cmake make clang git curl
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
DATA_RAW="${DATA_DIR:-$ROOT/data}"
case "$DATA_RAW" in
  /*) DATA_PATH="$DATA_RAW" ;;
  *) DATA_PATH="$ROOT/$DATA_RAW" ;;
esac

DEST="${WHISPER_DIR:-$DATA_PATH/whisper}"
SIZE="${WHISPER_MODEL_SIZE:-tiny}"
case "$SIZE" in
  tiny|base|small) ;;
  *)
    echo "[whisper] WHISPER_MODEL_SIZE chỉ hỗ trợ tiny, base hoặc small (mặc định tiny)." >&2
    exit 1
    ;;
esac

MODEL_FILE="ggml-${SIZE}-q5_1.bin"
MODEL_URL="https://huggingface.co/ggerganov/whisper.cpp/resolve/main/${MODEL_FILE}"
WHISPER_TAG="${WHISPER_CPP_TAG:-v1.9.6}"
BIN="$DEST/whisper-cli"

mkdir -p "$DEST"

if [ "${FORCE:-0}" = "1" ] || [ ! -x "$BIN" ]; then
  for tool in git cmake curl; do
    if ! command -v "$tool" >/dev/null 2>&1; then
      echo "[whisper] thiếu $tool. Hãy cài đặt (Termux: pkg install cmake make clang git curl) rồi chạy lại." >&2
      exit 1
    fi
  done

  SRC="$DEST/.whisper.cpp-build"
  rm -rf "$SRC"
  echo "[whisper] tải mã nguồn whisper.cpp $WHISPER_TAG..."
  git clone --depth 1 --branch "$WHISPER_TAG" https://github.com/ggml-org/whisper.cpp.git "$SRC"

  echo "[whisper] build whisper-cli..."
  cmake -S "$SRC" -B "$SRC/build" \
    -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_SHARED_LIBS=OFF \
    -DWHISPER_BUILD_TESTS=OFF \
    -DWHISPER_BUILD_SERVER=OFF >/dev/null
  cmake --build "$SRC/build" -j"$(nproc 2>/dev/null || echo 2)" --target whisper-cli

  cp "$SRC/build/bin/whisper-cli" "$BIN"
  chmod +x "$BIN"
  rm -rf "$SRC"
  echo "[whisper] đã tạo $BIN"
fi

if [ ! -s "$DEST/$MODEL_FILE" ]; then
  echo "[whisper] tải model $MODEL_FILE..."
  curl -fL --retry 3 --retry-delay 2 -o "$DEST/$MODEL_FILE.part" "$MODEL_URL"
  mv "$DEST/$MODEL_FILE.part" "$DEST/$MODEL_FILE"
  echo "[whisper] đã tải model $DEST/$MODEL_FILE"
fi

echo "[whisper] xong. Server sẽ tự dùng Whisper cục bộ khi thiếu GROQ_API_KEY."
echo "  WHISPER_CLI_PATH=$BIN"
echo "  WHISPER_MODEL_PATH=$DEST/$MODEL_FILE"
