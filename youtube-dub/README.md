# Lồng tiếng YouTube → Tiếng Việt

Web app lồng tiếng video YouTube (kể cả video dài hơn 1 giờ) sang tiếng Việt:

- **Không bắt buộc API key**: nếu có `GROQ_API_KEY` / `GEMINI_API_KEY` thì dùng Groq/Gemini; nếu không có thì tự chuyển sang **Whisper cục bộ (whisper.cpp, miễn phí)** và **Google Translate miễn phí**. Không cần root hay Shizuku.
- **Nguồn lời nói** ưu tiên phụ đề thủ công → phụ đề tự động (json3) → nếu không có thì tải audio, chuẩn hoá mono 16kHz, cắt khối ~10 phút (< 25MB) và nhận dạng bằng **Groq Whisper** hoặc **Whisper cục bộ**.
- **Dịch** từng lô 30–50 đoạn bằng **Gemini** (hoặc nhóm nhỏ bằng Google Translate miễn phí), giữ id; với Gemini có ngữ cảnh tiêu đề/mô tả và các đoạn trước; bản dịch được viết gọn để vừa thời lượng đọc.
- **Giọng đọc** bằng **Edge-TTS** (`vi-VN-HoaiMyNeural` / `vi-VN-NamMinhNeural`), tăng tốc nhẹ nếu đoạn quá dài và không chồng tiếng.
- **Video dài** được chia khối timeline ~5 phút: khối đầu phát được ngay khi xong, các khối sau xử lý tiếp ở nền; tua tới khối chưa xong sẽ được ưu tiên; có retry/backoff khi bị giới hạn tốc độ.
- **Trình phát** nhúng YouTube IFrame API, đồng bộ play/pause/tua/tốc độ với tiếng lồng, tự sửa lệch tiếng, tải trước khối kế tiếp, chỉnh âm lượng video gốc (mặc định 15%), chế độ iOS dùng điều khiển gốc của YouTube.
- **Tải về** MP3 lồng tiếng đầy đủ và phụ đề SRT khi mọi khối đã xong.
- **Phương án dự phòng**: tải file audio/video lên khi link video bị chặn/riêng tư.
- **Cache** theo video + giọng/tốc độ, có thể khôi phục sau khi khởi động lại và tự xoá sau `CACHE_TTL_DAYS` ngày. Không dùng database.
- **App Android bong bóng nổi** (`apk/`): khi xem YouTube/TikTok trên điện thoại, bong bóng tự nhận video đang phát qua MediaSession (hoặc qua Chia sẻ → Lồng tiếng video / dán link bất kỳ nền tảng nào yt-dlp hỗ trợ), gọi server dịch và đọc tiếng Việt bằng 1 trong 7 giọng khớp timeline, tự hạ âm lượng gốc (duck) khi đang đọc. Hỗ trợ video không giới hạn thời lượng thực tế (tải lên tối đa 8 GB mặc định). Không phải WebView wrapper.

## Công nghệ

| Phần | Công nghệ |
| --- | --- |
| Frontend | React + TypeScript + Vite |
| Backend | Node.js + Express + TypeScript |
| Quản lý gói | pnpm workspace (`client`, `server`) |
| Âm thanh | `yt-dlp`, `ffmpeg`, `ffprobe` |
| STT | Groq Whisper API hoặc Whisper cục bộ (`whisper.cpp`) |
| Dịch | Google Gemini API hoặc Google Translate miễn phí |
| Giọng đọc | Python `edge-tts` CLI |

## Yêu cầu

- Node.js ≥ 20 và `pnpm` (dự án ghim `pnpm@12.22.0`).
- `ffmpeg`, `ffprobe` trong `PATH`.
- `yt-dlp` bản mới (khuyến nghị cài kèm `yt-dlp-ejs` và có Node.js để giải cipher YouTube; đặt `YTDLP_JS_RUNTIME=node`).
- Python `edge-tts`: `pip install edge-tts` (hoặc `pipx install edge-tts`).
- API key **không bắt buộc**: `GROQ_API_KEY`, `GEMINI_API_KEY` — nếu có thì **chỉ nằm ở server**, không bao giờ gửi ra client. Thiếu key, server tự dùng Google Translate miễn phí + Whisper cục bộ.
- Để nhận dạng video không có phụ đề khi không dùng Groq: cần `whisper-cli` + model (script setup bên dưới tự tải/build; cần `git`, `cmake`, trình biên dịch C++).

## Chạy local

```bash
cd youtube-dub
pnpm install
cp .env.example .env      # có thể để trống API key
bash server/scripts/setup-local-whisper.sh   # chỉ cần khi không có GROQ_API_KEY
pnpm build                # build client (client/dist) và server (server/dist)
pnpm start                # http://localhost:3000
```

Không có API key vẫn dùng bình thường: phụ đề có sẵn → Google Translate miễn phí → Edge-TTS; video không có phụ đề → tải audio → Whisper cục bộ → Google Translate → Edge-TTS. Trên điện thoại Android (Termux) script cần cài trước: `pkg install cmake make clang git curl`. Model mặc định là `ggml-tiny-q5_1.bin` (~31MB, nhanh); có thể đặt `WHISPER_MODEL_SIZE=base` để đổi sang bản base (~57MB, chậm hơn nhưng chính xác hơn) hoặc chỉ định `WHISPER_CLI_PATH` / `WHISPER_MODEL_PATH` trong `.env`.

Chế độ phát triển (server tự reload + Vite HMR ở cổng 5173, proxy `/api` sang 3000):

```bash
pnpm dev
```

Kiểm tra kiểu:

```bash
pnpm typecheck
```

## Cấu hình `.env`

| Biến | Mặc định | Mô tả |
| --- | --- | --- |
| `PORT` | `3000` | Cổng HTTP của server |
| `STT_PROVIDER` | `auto` | `auto` (có `GROQ_API_KEY` dùng Groq, không có dùng Whisper cục bộ) · `groq` · `local-whisper` |
| `TRANSLATE_PROVIDER` | `auto` | `auto` (có `GEMINI_API_KEY` dùng Gemini, không có dùng Google Translate miễn phí) · `gemini` · `google-free` |
| `GROQ_API_KEY` | — | Không bắt buộc: API key Groq cho nhận dạng audio |
| `GEMINI_API_KEY` | — | Không bắt buộc: API key Gemini cho dịch |
| `GROQ_WHISPER_MODEL` | `whisper-large-v3-turbo` | Model STT của Groq |
| `GEMINI_MODEL` | `gemini-2.5-flash` | Model dịch của Gemini |
| `WHISPER_CLI_PATH` | `DATA_DIR/whisper/whisper-cli` | Đường dẫn `whisper-cli` cục bộ |
| `WHISPER_MODEL_PATH` | `DATA_DIR/whisper/ggml-tiny-q5_1.bin` | Model GGML cho Whisper cục bộ |
| `WHISPER_THREADS` | CPU−2 (2–6) | Số luồng CPU cho Whisper cục bộ |
| `WHISPER_CONCURRENCY` | `1` | Số tiến trình Whisper cục bộ chạy đồng thời |
| `WHISPER_TIMEOUT_SECONDS` | `1800` | Thời gian tối đa nhận dạng 1 khối audio (giây) |
| `REQUEST_CONCURRENCY` | `3` | Số request đồng thời tới Gemini / Groq / Edge-TTS |
| `RETRY_MAX` | `5` | Số lần retry tối đa (backoff luỹ thừa, có tôn trọng `Retry-After`) |
| `RETRY_BASE_MS` | `1200` | Thời gian chờ cơ sở giữa các lần retry |
| `CHUNK_SECONDS` | `120` | Độ dài mỗi khối timeline (giây); khối nhỏ giúp phát được sớm hơn |
| `STT_CHUNK_SECONDS` | `600` | Độ dài mỗi khối audio gửi Whisper (tối đa 900) |
| `CACHE_TTL_DAYS` | `7` | Tự xoá cache cũ sau N ngày |
| `DATA_DIR` | `./data` | Thư mục dữ liệu (cache nằm ở `DATA_DIR/cache`) |
| `YTDLP_PATH` | `yt-dlp` | Đường dẫn `yt-dlp` |
| `YTDLP_JS_RUNTIME` | `node` | JS runtime cho yt-dlp (để trống nếu bản yt-dlp cũ) |
| `FFMPEG_PATH` | `ffmpeg` | Đường dẫn `ffmpeg` |
| `FFPROBE_PATH` | `ffprobe` | Đường dẫn `ffprobe` |
| `EDGE_TTS_PATH` | `edge-tts` | Đường dẫn CLI `edge-tts` |
| `EDGE_TTS_TIMEOUT_SECONDS` | `35` | Thời gian tối đa cho 1 đoạn `edge-tts` (giây); Edge-TTS được thử lại tối đa 2 lần trước khi chuyển sang Google TTS dự phòng; tự hủy nếu 15 giây không có audio mới |
| `EDGE_TTS_CONCURRENCY` | `5` | Số tiến trình `edge-tts` chạy song song (tăng tốc rõ rệt, giảm xuống 3 nếu mạng yếu/Edge hay ngắt) |
| `TTS_FALLBACK_ENABLED` | `true` | Tự chuyển sang Google TTS miễn phí khi Edge-TTS bị giới hạn/ngắt kết nối |
| `COOKIES_PATH` | — | Tuỳ chọn: file `cookies.txt` cho video giới hạn đăng nhập |
| `MAX_UPLOAD_MB` | `8192` | Giới hạn dung lượng file tải lên (MB) |
| `TRUST_PROXY` | `false` | Đặt `true` khi chạy sau reverse proxy |

## Docker

```bash
docker build -t youtube-dub .

docker run -d --name youtube-dub \
  -p 3000:3000 \
  --env-file .env \
  -v youtube-dub-data:/app/data \
  youtube-dub
```

Image dùng `node:22-bookworm-slim`, cài sẵn `ffmpeg`, `yt-dlp`, `yt-dlp-ejs`, `edge-tts` và build kèm `whisper-cli` + model `ggml-tiny-q5_1.bin` (đặt sẵn qua `WHISPER_CLI_PATH` / `WHISPER_MODEL_PATH`) nên chạy được ngay cả khi `.env` không có API key. `data/` được mount ra volume để giữ cache và file tải lên.

## Cách hoạt động

### 1. Phân tích video (`server/src/core/analysis.ts`)

1. `yt-dlp -J` lấy metadata (id, tiêu đề, mô tả, thời lượng, danh sách phụ đề).
2. Chọn phụ đề: ưu tiên track thủ công (`en`, `en-orig`, …) → nếu chỉ có phụ đề tự động thì dùng track `*-orig`/gốc. Không dùng phụ đề YouTube đã dịch sẵn. Nếu phát hiện video tiếng Việt thì báo lỗi và dừng.
3. Nếu không có phụ đề dùng được: tải audio bằng `yt-dlp`, chuẩn hoá mono 16kHz bằng `ffmpeg`, cắt khối `STT_CHUNK_SECONDS` (mặc định 600s ≈ 4.8MB/khối ở 64kbps), gửi lần lượt Groq Whisper hoặc chạy `whisper-cli` cục bộ (tuỳ `STT_PROVIDER`/có key hay không). Khối đầu tự nhận diện ngôn ngữ, các khối sau truyền lại ngôn ngữ đó; kết quả từng khối được lưu để resume. Nếu ngôn ngữ nhận dạng là `vi` thì báo và dừng. Whisper cục bộ đọc JSON có timestamp từng câu, không cần mạng/API key và chạy tuần tự 1 tiến trình để đỡ nóng máy.
4. Gộp các cue thành đoạn ~15 giây (có tách cue quá dài), lưu `source.json`.

### 2. Dịch (`server/src/services/translate.ts`)

- Chế độ Gemini: chia đoạn cần dịch thành lô 40 đoạn, gửi kèm tiêu đề, mô tả, ngôn ngữ gốc, `dur` (thời lượng đọc) của từng đoạn và bản gốc + bản dịch của vài đoạn trước để giữ mạch. Yêu cầu JSON có `id`/`text`; kiểm tra thiếu id thì thử dịch lại riêng các đoạn thiếu.
- Chế độ miễn phí (`google-free`, tự bật khi không có `GEMINI_API_KEY`): gọi endpoint dịch công khai của Google Translate theo nhóm nhỏ (tối đa 8 câu / ~2400 ký tự mỗi request, có giới hạn đồng thời + retry/backoff). Chất lượng khá và nhanh nhưng không giữ ngữ cảnh/độ gọn như Gemini.
- Bản dịch lưu dần vào `source.json` (dùng chung cho mọi giọng/tốc độ). Có mutex theo video để hai job giọng khác nhau không dịch trùng.

### 3. Lồng tiếng theo khối (`server/src/core/processor.ts`, `services/tts.ts`, `services/audio.ts`)

- Mỗi job = `videoId` + `voiceKey` (`female-r100`, `male-r105`, …). Job chia timeline thành khối `CHUNK_SECONDS` (mặc định 120s); nếu có đoạn phụ đề vắt qua mốc khối thì mốc được dời về đầu đoạn (lệch tối đa ~15s) để không cắt mất tiếng.
- Với từng khối: dịch các đoạn thuộc khối (nếu chưa có) → gọi `edge-tts` cho từng đoạn (cache file `segs/<id>-<hash>.mp3`, có giới hạn request đồng thời + retry); nếu Edge-TTS bị Microsoft ngắt kết nối/giới hạn thì tự dự phòng bằng **Google TTS miễn phí** (tạm dùng Google TTS vài chục giây rồi thử lại Edge) → `ffmpeg` ghép audio vào đúng mốc thời gian trong khối. File TTS được cắt khoảng lặng thừa ở đầu/cuối trước khi ghép để tốc độ đọc không bị đẩy nhanh oan; TTS tự tăng tốc vừa đủ (tối đa 2x) để đoạn không bị cắt giữa câu; nếu vẫn quá dài thì được `atempo` tối đa 2x, vuốt nhỏ cuối câu và dừng trước đoạn kế tiếp 35ms (không bao giờ chồng tiếng); khối luôn dài đúng bằng thời lượng khối (phần trống là silence) để phát khớp timeline.
- Bộ xử lý chạy nền tuần tự từng khối, lưu trạng thái vào `job.json`. Khối lỗi được đánh dấu để người dùng bấm **Thử lại** (xoá cache khối đó rồi chạy lại); các khối sau vẫn tiếp tục, chỉ tạm dừng nếu 2 khối liên tiếp cùng lỗi.
- Khi người dùng tua tới khối chưa xong, client gọi `/priority` để khối đó được xử lý ngay sau khối đang làm dở.
- Khi tất cả khối xong: `GET /audio` ghép `chunk-*.mp3` thành MP3 đầy đủ (cache `full.mp3`), `GET /subtitles.srt` xuất SRT tiếng Việt.

### 4. Trình phát (`client/src/useDubPlayer.ts`)

- Nhúng YouTube bằng IFrame API (hoặc thẻ `<video>/<audio>` với file tải lên). Timeline lấy từ video gốc; audio lồng tiếng là `<audio>` phát đúng khối, tự seek theo `thời_gian_video - đầu_khối`.
- Vòng lặp `requestAnimationFrame` đọc thời gian + trạng thái phát, tự sửa lệch tiếng (ngưỡng 0.3s), đổi khối, tạm dừng tiếng khi video buffering, tải trước khối kế tiếp.
- Âm lượng video gốc điều khiển bằng `player.setVolume` (mặc định 15%, lưu trong `localStorage`); tốc độ phát đổi cả video lẫn tiếng lồng.
- **Chế độ iOS** (tự bật trên iOS/iPadOS): hiển thị điều khiển gốc của YouTube, tiếng lồng tự đồng bộ theo trạng thái video; âm lượng video gốc khi đó chỉnh bằng nút âm lượng của máy.
- Chọn giọng Nam/Nữ và tốc độ đọc (0.7x–1.5x) trước khi bấm **Dịch**, hoặc chọn giọng/tốc độ khác rồi bấm **Áp dụng giọng mới** cho video hiện tại (kể cả file tải lên, kể cả sau khi tải lại trang) — dùng lại phần nhận dạng + bản dịch đã có, chỉ tạo lại phần giọng đọc.

### 5. Cache

```
data/
  cache/
    <videoId>/
      analysis.json          # tiến trình/trạng thái phân tích
      source.json            # tiêu đề, mô tả, ngôn ngữ, đoạn gốc + bản dịch (dùng chung)
      media.*                # file tải lên (nếu có)
      stt/                   # audio chuẩn hoá + kết quả từng khối Whisper (chỉ khi cần)
      <voiceKey>/            # vd: female-r100
        job.json             # trạng thái các khối
        segs/<segmentId>.mp3 # giọng đọc từng đoạn
        chunks/chunk-NNN.mp3 # audio từng khối đã ghép
        full.mp3             # MP3 đầy đủ (tạo khi tải)
  tmp/                       # file tạm khi upload
```

- Khởi động lại server: phân tích đang dở được chạy tiếp (tái dùng audio/kết quả STT đã lưu), khối đang xử lý dở được đưa về `pending`; khối lỗi cũ do thiếu API key hoặc Edge-TTS bị giới hạn cũng được đưa về `pending` để tự chạy lại bằng chế độ miễn phí; job đang xong dở tiếp tục.
- Cache cũ hơn `CACHE_TTL_DAYS` ngày (không tính file đang được phân tích/xử lý) tự bị xoá khi server chạy và mỗi 6 giờ.
- Xem lại tác vụ đang xem sau khi tải lại trang nhờ `?job=<jobId>`.

## API chính

| Phương thức & đường dẫn | Mô tả |
| --- | --- |
| `GET /api/health` | Tình trạng server: `translateProvider`, `sttProvider`, `translateConfigured`, `sttConfigured`, `localWhisperConfigured`, `groqConfigured`, `geminiConfigured` |
| `POST /api/jobs/resolve` | `{ title, artist, duration }` → tìm link YouTube từ metadata MediaSession (yt-dlp `ytsearch8:` + chấm điểm, cache trong bộ nhớ) |
| `POST /api/jobs` | `{ url, voice, rate }` → tạo job từ link YouTube |
| `POST /api/jobs/upload` | `multipart/form-data`: `file`, `voice`, `rate` → tạo job từ file tải lên |
| `POST /api/jobs/:jobId/voice` | `{ voice, rate }` → tạo/dùng lại job cùng video với giọng/tốc độ mới, tái sử dụng nhận dạng + bản dịch |
| `GET /api/jobs/:jobId` | Trạng thái job, các khối, đoạn gốc + bản dịch |
| `POST /api/jobs/:jobId/priority` | `{ index }` → ưu tiên xử lý khối |
| `POST /api/jobs/:jobId/retry` | `{ index }` → thử lại khối lỗi |
| `GET /api/jobs/:jobId/chunks/:index/audio` | Audio MP3 của một khối |
| `GET /api/jobs/:jobId/audio` | Tải MP3 lồng tiếng đầy đủ (khi xong tất cả khối) |
| `GET /api/jobs/:jobId/subtitles.srt` | Tải phụ đề SRT tiếng Việt |
| `GET /api/jobs/:jobId/source-media` | File media gốc của job tải lên (hỗ trợ Range) |

Mọi lỗi trả về dạng `{ "error": "thông báo tiếng Việt" }`.

## Lưu ý & giới hạn

- Không cần API key: thiếu `GEMINI_API_KEY` → tự dùng Google Translate miễn phí; thiếu `GROQ_API_KEY` → tự dùng Whisper cục bộ (cần đã chạy `server/scripts/setup-local-whisper.sh` hoặc có sẵn file trong `DATA_DIR/whisper`). Nếu cố tình đặt `STT_PROVIDER=groq` / `TRANSLATE_PROVIDER=gemini` mà thiếu key, hoặc thiếu file Whisper cục bộ, lỗi tiếng Việt sẽ chỉ rõ cách sửa.
- Google Translate miễn phí là endpoint công khai không chính thức, có thể bị giới hạn tạm thời nếu gọi quá nhanh; hệ thống tự retry/backoff và báo lỗi tiếng Việt để thử lại khối. Muốn chất lượng dịch tự nhiên/ngữ cảnh tốt hơn thì điền `GEMINI_API_KEY` (server tự chuyển lại Gemini).
- Whisper cục bộ chạy trên CPU nên video dài không có phụ đề sẽ chậm hơn Groq (model tiny nhanh, base chính xác hơn); kết quả từng khối được cache nên khởi động lại không phải nhận dạng lại. Không cần root/Shizuku.
- Video tiếng Việt (theo metadata, phụ đề hoặc kết quả Whisper) được báo "không cần lồng tiếng" và không tạo bản dịch.
- Giọng đọc dùng dịch vụ Edge-TTS công khai của Microsoft qua CLI `edge-tts`; nếu bị giới hạn/ngắt kết nối, hệ thống tự retry rồi dự phòng bằng Google TTS miễn phí để khối không bị kẹt. Google TTS chỉ có một giọng tiếng Việt (nữ), nên khi Edge-TTS tạm lỗi giọng nam có thể tạm nghe giống giọng nữ; Edge-TTS sẽ tự thử lại sau ít giây.
- Một số video không cho nhúng IFrame (lỗi 101/150) — khi đó hãy tải file lên.
- File tải lên cần định dạng trình duyệt phát được (mp4/webm/mp3/m4a/wav/ogg…). Server vẫn nhận dạng và lồng tiếng được các định dạng khác nếu `ffmpeg` đọc được, nhưng trình phát gốc có thể không phát được hình ảnh.
- Ứng dụng Android bong bóng nổi nằm trong thư mục `apk/` — xem `apk/README.md` (cần quyền hiển thị trên ứng dụng khác + truy cập thông báo; server chạy được cả khi không có API key).

## Cấu trúc thư mục

```
youtube-dub/
  client/                 # React + TS + Vite
    src/
      App.tsx             # quản lý job, polling, khôi phục ?job=
      DubbingView.tsx     # trình phát + bố cục
      useDubPlayer.ts     # đồng bộ YouTube/audio, ưu tiên khối, chế độ iOS
      components/         # SearchBar, ChunkList, Transcript, Downloads
      api.ts, types.ts, utils.ts, youtube.ts, styles.css
  server/                 # Express + TS
    src/
      index.ts, config.ts, types.ts, paths.ts
      core/               # store, analysis, processor, cache
      routes/jobs.ts      # API
      services/           # ytdlp, subtitles, audio, stt (Groq/Whisper cục bộ), translate (Gemini/Google free), tts, limiter
      scripts/setup-local-whisper.sh  # tải model + build whisper-cli cục bộ
      utils/              # exec, fs, retry, text, errors
  apk/                    # mã nguồn + APK Android bong bóng lồng tiếng (overlay + MediaSession)
  Dockerfile, .dockerignore, .env.example
```
