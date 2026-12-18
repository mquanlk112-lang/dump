# Video quảng cáo Lồng tiếng video

Video dọc 1080×1920 cho TikTok / Reels / Shorts, dài đúng 40 giây.

- Thành phẩm: [`loctieng-quangcao-1080x1920.mp4`](./loctieng-quangcao-1080x1920.mp4)
- Thông số: H.264 High / yuv420p, 30 fps, 1200 frame; AAC-LC 192 kbps, 48 kHz, stereo; `+faststart`.
- Giọng đọc: Edge-TTS `vi-VN-HoaiMyNeural`, 9 câu thoại trong `vo_lines.txt`.
- Nhạc nền và hiệu ứng: tổng hợp thủ công bằng Node (`make_audio.cjs`), trộn với VO và sidechain ducking trong `make_mix.sh`.
- Hình ảnh: dựng hoàn toàn bằng code với `@napi-rs/canvas` + `ffmpeg`, font Be Vietnam Pro và Anton.

## Nội dung

| Thời gian | Cảnh | Nội dung |
| --- | --- | --- |
| 0.00 – 5.85s | `scene1.cjs` | Hook: video nước ngoài khó hiểu |
| 5.85 – 15.75s | `scene2.cjs` | Dán link → tự nhận dạng → dịch → lồng tiếng khớp câu |
| 15.75 – 24.65s | `scene3.cjs` | 7 giọng đọc + video dài xử lý theo khối ~5 phút |
| 24.65 – 31.20s | `scene4.cjs` | App Android với bong bóng nổi, không cần root/Shizuku |
| 31.20 – 40.00s | `scene5.cjs` | Miễn phí 100%, không cần API key, APK 2.4.2, QR tới repo GitHub |

## Dựng lại

Yêu cầu: Node.js, `ffmpeg`/`ffprobe` trong PATH.

```sh
npm ci
node make_audio.cjs     # build/music.wav
sh make_mix.sh          # build/mix.wav từ music.wav + audio/vo_*.mp3
./build_ad.sh           # render 8 đoạn song song, ghép và ghép audio
```

`render.cjs` có thể render lẻ một đoạn:

```sh
node render.cjs --out out.mp4 --audio build/mix.wav --start 0 --end 5
```

`preview.cjs` xuất PNG kiểm tra nhanh (`s1`–`s5` hoặc `full`):

```sh
node preview.cjs full 2.9 12.9 20.0 25.0 36.0
```

Thư mục `build/` và `node_modules/` được bỏ qua khi commit.
