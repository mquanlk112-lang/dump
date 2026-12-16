# Lồng tiếng YouTube → Tiếng Việt

Web app lồng tiếng video YouTube (kể cả video dài hơn 1 giờ) sang tiếng Việt:

- **Nguồn lời nói** ưu tiên phụ đề thủ công → phụ đề tự động (json3) → nếu không có thì tải audio, chuẩn hoá mono 16kHz, cắt khối ~10 phút (< 25MB) và nhận dạng bằng **Groq Whisper**.
- **Dịch** từng lô 30–50 đoạn bằng **Gemini**, giữ id, có ngữ cảnh tiêu đề/mô tả và các đoạn trước; bản dịch được viết gọn để vừa thời lượng đọc.
- **Giọng đọc** bằng **Edge-TTS** (`vi-VN-HoaiMyNeural` / `vi-VN-NamMinhNeural`), tăng tốc nhẹ nếu đoạn quá dài và không chồng tiếng.
- **Video dài** được chia khối timeline ~5 phút: khối đầu phát được ngay khi xong, các khối sau xử lý tiếp ở nền; tua tới khối chưa xong sẽ được ưu tiên; có retry/backoff khi bị giới hạn tốc độ.
- **Trình phát** nhúng YouTube IFrame API, đồng bộ play/pause/tua/tốc độ với tiếng lồng, tự sửa lệch tiếng, tải trước khối kế tiếp, chỉnh âm lượng video gốc (mặc định 15%), chế độ iOS dùng điều khiển gốc của YouTube.
- **Tải về** MP3 lồng tiếng đầy đủ và phụ đề SRT khi mọi khối đã xong.
- **Phương án dự phòng**: tải file audio/video lên khi link YouTube bị chặn/riêng tư.
- **Cache** theo video + giọng/tốc độ, có thể khôi phục sau khi khởi động lại và tự xoá sau `CACHE_TTL_DAYS` ngày. Không dùng database.
- **App Android bong bóng nổi** (`apk/`): khi xem YouTube trên điện thoại, bong bóng tự nhận video đang phát qua MediaSession, gọi server dịch và đọc tiếng Việt khớp timeline, tạm tắt tiếng gốc khi đang đọc. Không phải WebView wrapper.

## Công nghệ

| Phần | Công nghệ |
| --- | --- |
| Frontend | React + TypeScript + Vite |
| Backend | Node.js + Express + TypeScript |
| Quản lý gói | pnpm workspace (`client`, `server`) |
| Âm thanh | `yt-dlp`, `ffmpeg`, `ffprobe` |
| STT | Groq Whisper API |
| Dịch | Google Gemini API |
| Giọng đọc | Python `edge-tts` CLI |

## Yêu cầu

- Node.js ≥ 20 và `pnpm` (dự án ghim `pnpm@12.22.0`).
- `ffmpeg`, `ffprobe` trong `PATH`.
- `yt-dlp` bản mới (khuyến nghị cài kèm `yt-dlp-ejs` và có Node.js để giải cipher YouTube; đặt `YTDLP_JS_RUNTIME=node`).
- Python `edge-tts`: `pip install edge-tts` (hoặc `pipx install edge-tts`).
- API key: `GROQ_API_KEY`, `GEMINI_API_KEY` — **chỉ nằm ở server**, không bao giờ gửi ra client.

## Chạy local

```bash
cd youtube-dub
pnpm install
cp .env.example .env      # điền GROQ_API_KEY và GEMINI_API_KEY
pnpm build                # build client (client/dist) và server (server/dist)
pnpm start                # http://localhost:3000
```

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
| `GROQ_API_KEY` | — | API key Groq cho nhận dạng audio |
| `GEMINI_API_KEY` | — | API key Gemini cho dịch |
| `GROQ_WHISPER_MODEL` | `whisper-large-v3-turbo` | Model STT của Groq |
| `GEMINI_MODEL` | `gemini-2.5-flash` | Model dịch của Gemini |
| `REQUEST_CONCURRENCY` | `3` | Số request đồng thời tới Gemini / Groq / Edge-TTS |
| `RETRY_MAX` | `5` | Số lần retry tối đa (backoff luỹ thừa, có tôn trọng `Retry-After`) |
| `RETRY_BASE_MS` | `1200` | Thời gian chờ cơ sở giữa các lần retry |
| `CHUNK_SECONDS` | `300` | Độ dài mỗi khối timeline (giây) |
| `STT_CHUNK_SECONDS` | `600` | Độ dài mỗi khối audio gửi Whisper (tối đa 900) |
| `CACHE_TTL_DAYS` | `7` | Tự xoá cache cũ sau N ngày |
| `DATA_DIR` | `./data` | Thư mục dữ liệu (cache nằm ở `DATA_DIR/cache`) |
| `YTDLP_PATH` | `yt-dlp` | Đường dẫn `yt-dlp` |
| `YTDLP_JS_RUNTIME` | `node` | JS runtime cho yt-dlp (để trống nếu bản yt-dlp cũ) |
| `FFMPEG_PATH` | `ffmpeg` | Đường dẫn `ffmpeg` |
| `FFPROBE_PATH` | `ffprobe` | Đường dẫn `ffprobe` |
| `EDGE_TTS_PATH` | `edge-tts` | Đường dẫn CLI `edge-tts` |
| `COOKIES_PATH` | — | Tuỳ chọn: file `cookies.txt` cho video giới hạn đăng nhập |
| `MAX_UPLOAD_MB` | `2048` | Giới hạn dung lượng file tải lên |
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

Image dùng `node:22-bookworm-slim` và cài sẵn `ffmpeg`, `yt-dlp`, `yt-dlp-ejs`, `edge-tts`. `data/` được mount ra volume để giữ cache và file tải lên.

## Cách hoạt động

### 1. Phân tích video (`server/src/core/analysis.ts`)

1. `yt-dlp -J` lấy metadata (id, tiêu đề, mô tả, thời lượng, danh sách phụ đề).
2. Chọn phụ đề: ưu tiên track thủ công (`en`, `en-orig`, …) → nếu chỉ có phụ đề tự động thì dùng track `*-orig`/gốc. Không dùng phụ đề YouTube đã dịch sẵn. Nếu phát hiện video tiếng Việt thì báo lỗi và dừng.
3. Nếu không có phụ đề dùng được: tải audio bằng `yt-dlp`, chuẩn hoá mono 16kHz bằng `ffmpeg`, cắt khối `STT_CHUNK_SECONDS` (mặc định 600s ≈ 4.8MB/khối ở 64kbps), gửi lần lượt Groq Whisper. Khối đầu tự nhận diện ngôn ngữ, các khối sau truyền lại ngôn ngữ đó; kết quả từng khối được lưu để resume. Nếu ngôn ngữ nhận dạng là `vi` thì báo và dừng.
4. Gộp các cue thành đoạn ~15 giây (có tách cue quá dài), lưu `source.json`.

### 2. Dịch (`server/src/services/translate.ts`)

- Chia đoạn cần dịch thành lô 40 đoạn, gửi Gemini kèm tiêu đề, mô tả, ngôn ngữ gốc, `dur` (thời lượng đọc) của từng đoạn và bản gốc + bản dịch của vài đoạn trước để giữ mạch.
- Yêu cầu JSON có `id`/`text`; kiểm tra thiếu id thì thử dịch lại riêng các đoạn thiếu. Bản dịch lưu dần vào `source.json` (dùng chung cho mọi giọng/tốc độ).
- Có mutex theo video để hai job giọng khác nhau không dịch trùng.

### 3. Lồng tiếng theo khối (`server/src/core/processor.ts`, `services/tts.ts`, `services/audio.ts`)

- Mỗi job = `videoId` + `voiceKey` (`female-r100`, `male-r105`, …). Job chia timeline thành khối `CHUNK_SECONDS` (mặc định 300s); nếu có đoạn phụ đề vắt qua mốc khối thì mốc được dời về đầu đoạn (lệch tối đa ~15s) để không cắt mất tiếng.
- Với từng khối: dịch các đoạn thuộc khối (nếu chưa có) → gọi `edge-tts` cho từng đoạn (cache file `segs/<id>.mp3`, có giới hạn request đồng thời + retry) → `ffmpeg` ghép audio vào đúng mốc thời gian trong khối. Đoạn nào dài hơn khoảng trống tới đoạn kế tiếp sẽ được `atempo` tăng tốc tối đa 1.5x và cắt ở mốc đoạn kế tiếp (không bao giờ chồng tiếng); khối luôn dài đúng bằng thời lượng khối (phần trống là silence) để phát khớp timeline.
- Bộ xử lý chạy nền tuần tự từng khối, lưu trạng thái vào `job.json`. Khối lỗi dừng chuỗi để tránh lỗi dây chuyền; người dùng có thể bấm **Thử lại** (xoá cache khối đó rồi chạy lại từ khối lỗi).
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

- Khởi động lại server: phân tích đang dở được chạy tiếp (tái dùng audio/kết quả STT đã lưu), khối đang xử lý dở được đưa về `pending`, job đang xong dở tiếp tục.
- Cache cũ hơn `CACHE_TTL_DAYS` ngày (không tính file đang được phân tích/xử lý) tự bị xoá khi server chạy và mỗi 6 giờ.
- Xem lại tác vụ đang xem sau khi tải lại trang nhờ `?job=<jobId>`.

## API chính

| Phương thức & đường dẫn | Mô tả |
| --- | --- |
| `GET /api/health` | Tình trạng server + đã cấu hình key chưa |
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

- Thiếu `GROQ_API_KEY` thì chỉ các video **không có phụ đề** mới lỗi ở bước nhận dạng; thiếu `GEMINI_API_KEY` thì không dịch được. Các thông báo lỗi đều bằng tiếng Việt và chỉ rõ biến cần điền.
- Video tiếng Việt (theo metadata, phụ đề hoặc kết quả Whisper) được báo "không cần lồng tiếng" và không tạo bản dịch.
- Giọng đọc dùng dịch vụ Edge-TTS công khai của Microsoft qua CLI `edge-tts`; nếu bị giới hạn, hệ thống tự retry và báo lỗi để thử lại khối.
- Một số video không cho nhúng IFrame (lỗi 101/150) — khi đó hãy tải file lên.
- File tải lên cần định dạng trình duyệt phát được (mp4/webm/mp3/m4a/wav/ogg…). Server vẫn nhận dạng và lồng tiếng được các định dạng khác nếu `ffmpeg` đọc được, nhưng trình phát gốc có thể không phát được hình ảnh.
- Ứng dụng Android bong bóng nổi nằm trong thư mục `apk/` — xem `apk/README.md` (cần quyền hiển thị trên ứng dụng khác + truy cập thông báo; server cần có API key).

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
      services/           # ytdlp, subtitles, audio, stt, translate, tts, limiter
      utils/              # exec, fs, retry, text, errors
  apk/                    # mã nguồn + APK Android bong bóng lồng tiếng (overlay + MediaSession)
  Dockerfile, .dockerignore, .env.example
```
