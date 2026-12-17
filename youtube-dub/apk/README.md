# APK Android — Bong bóng lồng tiếng YouTube

`youtube-dub.apk` (bản 2.2.0) là ứng dụng Android gốc (không phải WebView) hiển thị **bong bóng nổi** khi bố đang xem YouTube. Bong bóng tự nhận video đang phát, nhờ server `youtube-dub` phát hiện ngôn ngữ → dịch tiếng Việt → đọc bằng giọng AI (7 giọng: HoaiMy, NamMinh, Google và các biến thể cao/trầm), rồi phát audio tiếng Việt khớp theo timeline video và tự hạ âm lượng gốc (duck) khi đang đọc. Chạy được với server **không có API key** (Google Translate miễn phí + Whisper cục bộ).

APK mặc định dùng server chạy ngay trên điện thoại `http://127.0.0.1:3000`; có thể đổi bất cứ lúc nào bằng nút **Đổi máy chủ**. Nếu đang lưu link tunnel công khai (localhost.run, trycloudflare, ngrok…) đã hết hạn nhưng server cục bộ vẫn sống, app tự chuyển về `127.0.0.1:3000` và làm lại tác vụ hiện tại.

## Cài đặt & cấp quyền

1. Chép `youtube-dub.apk` sang điện thoại (hoặc tải từ repo), mở file và cho phép **Cài đặt ứng dụng không rõ nguồn gốc** khi được hỏi. Bản mới dùng cùng debug keystore nên cài đè trực tiếp lên bản cũ được.
2. Chạy server `youtube-dub` (local hoặc deploy — xem `../README.md`). **Không bắt buộc API key**: server tự dùng Google Translate miễn phí khi thiếu `GEMINI_API_KEY` và Whisper cục bộ khi thiếu `GROQ_API_KEY` (chạy `bash server/scripts/setup-local-whisper.sh` nếu máy chưa có Whisper cục bộ; trên điện thoại này server đã cài sẵn). Có key thì server tự dùng Groq/Gemini. Không cần root hay Shizuku.
3. Mở app **Lồng tiếng YouTube**, nhập địa chỉ server:
   - Server chạy ngay trên điện thoại (Termux): `http://127.0.0.1:3000`.
   - Server chạy trên PC cùng mạng Wi-Fi: `http://192.168.x.x:3000` (nhớ mở firewall cổng 3000).
   - Server chạy công khai: `https://loctieng.example.com` (khuyến nghị HTTPS).
4. Bật các quyền trong app:
   - **Hiển thị bong bóng trên ứng dụng khác** (Overlay / SYSTEM_ALERT_WINDOW) — bắt buộc.
   - **Truy cập thông báo** — bắt buộc, để đọc MediaSession của YouTube (tên video, thời lượng, vị trí phát). Trong danh sách chọn **Lồng tiếng YouTube** rồi gạt bật.
   - **Thông báo** (Android 13+) — nên bật để thấy thông báo dịch vụ nền; nếu không bật bong bóng vẫn chạy.
5. Chọn giọng **Nữ (HoaiMy)** hoặc **Nam (NamMinh)** và tốc độ đọc (1.0x / 1.1x / 1.25x), rồi bấm **Bật bong bóng lồng tiếng**.
6. Mở YouTube và phát bất kỳ video nào. Bong bóng `VI` sẽ xuất hiện:
   - Màu xanh dương `…`: đang nhận diện video / phân tích / dịch.
   - Màu vàng `%`: đang dịch & đọc giọng AI từng đoạn.
   - Màu xanh lá `VI`: đang phát tiếng Việt khớp video (tiếng gốc tự duck nhỏ lại khi đang đọc).
   - Màu đỏ `!`: có lỗi (tự mở bảng điều khiển để xem chi tiết).
   - Chạm bong bóng để mở bảng: xem tiến độ, **đổi giọng nam/nữ**, **Thử lại**, **Dừng bong bóng**. Kéo bong bóng để di chuyển; vị trí được ghi nhớ.

## Cách hoạt động

- **Nhận diện video**: `DubService` là foreground service (`mediaPlayback`) chạy nền, dùng `NotificationListenerService` + `MediaSessionManager.getActiveSessions()` để đọc metadata và trạng thái phát của YouTube (`com.google.android.youtube`).
- Server có endpoint `POST /api/jobs/resolve` (`{ title, artist, duration }`) chạy `yt-dlp ytsearch8:` và chấm điểm theo tiêu đề/kênh/thời lượng để tìm đúng video. Kết quả được cache trong bộ nhớ 24 giờ.
- Nếu không tự nhận diện được (video riêng tư, tên trùng, YouTube không gửi metadata…):
  - Trong YouTube/TikTok bấm **Chia sẻ → Lồng tiếng video** (nhận link qua `ACTION_SEND` — dùng được với mọi link nền tảng yt-dlp hỗ trợ như TikTok, YouTube, Dailymotion…), hoặc
  - Mở app bấm **Dán link** và dán link video.
- **Phát & đồng bộ**: `DubAudioEngine` phát file MP3 từng khối đã tải về bằng `MediaPlayer` trên luồng media (`USAGE_MEDIA`, `CONTENT_TYPE_SPEECH`). Khi đang đọc, app xin audio focus `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` để YouTube tự hạ âm lượng gốc (duck) mà không sửa trực tiếp âm lượng hệ thống; khi YouTube pause/hết đoạn thì nhả focus. Vòng lặp 40ms ước lượng vị trí video từ `PlaybackState` (`position + elapsed × speed`), tự sửa lệch > 120ms và bám tốc độ phát của YouTube.
- **Tải trước**: audio khối hiện tại + 2 khối kế tiếp được tải về `cacheDir/dub/<jobId>/chunk_N.mp3`; khối đang xem được ưu tiên qua `/priority`; khối lỗi được thử lại tự động.
- Nếu app YouTube đóng hoặc không còn phiên phát, bong bóng tự ẩn sau ~3.5 giây (trừ khi đang lồng tiếng theo link dán/chia sẻ).

## Giới hạn đã biết

- **Không cần API key**: thiếu key server tự dịch bằng Google Translate miễn phí và nhận dạng audio bằng Whisper cục bộ. Chất lượng dịch miễn phí không giữ ngữ cảnh tốt bằng Gemini; Whisper cục bộ chạy CPU nên video dài không có phụ đề sẽ chậm hơn Groq (kết quả được cache theo khối). Nếu server thiếu file Whisper cục bộ và video không có phụ đề, bong bóng hiện `!` kèm hướng dẫn chạy script setup; trạng thái kết nối trong app hiển thị rõ đang dùng chế độ miễn phí hay API key.
- Đồng bộ dựa trên vị trí MediaSession do YouTube cung cấp; app tự ghi mốc thời gian khi quan sát mỗi vị trí mới rồi ngoại suy, không phụ thuộc `getLastPositionUpdateTime()` (có thể không nhất quán ở một số bản YouTube/ROM). Tùy phiên bản YouTube/HyperOS, vị trí có thể cập nhật không đều, khi đó audio tự seek bù (sai lệch thực tế có thể lớn hơn mức lý tưởng 120ms). Trong app có nút **Nghe thử loa** (phát 2 tiếng bíp bằng đúng đường phát `MediaPlayer` của giọng Việt) để phân biệt lỗi loa với lỗi đồng bộ/tải.
- Khi đọc tiếng Việt, YouTube được hệ thống tự hạ âm lượng gốc (duck) chứ không tắt hẳn, nên vẫn có thể nghe nhỏ tiếng gốc lẫn giọng đọc. Cách cũ hạ `STREAM_MUSIC` về 0 bị câm luôn giọng đọc trên máy không bật accessibility volume riêng (do `STREAM_ACCESSIBILITY` bị alias về `STREAM_MUSIC` và app thường không có quyền đổi âm lượng accessibility), nên bản 2.1.1 đã bỏ cách đó.
- Một số video không cho tải/phụ đề sẽ báo lỗi; có thể dùng web app (nút **Mở web**) để tải file lên hoặc tải MP3/SRT.
- Bản APK dùng **debug keystore** (`build/debug.keystore`, không commit) — phù hợp dùng cá nhân. Muốn phát hành rộng rãi hãy tự ký bằng keystore riêng.
- Bản này đã build và kiểm tra chữ ký (`apksigner verify`), nhưng **chưa có thiết bị/emulator để kiểm thử UI thực tế** trong môi trường build; các phần cần kiểm chứng trên máy thật: quyền Truy cập thông báo trên HyperOS, mức duck âm lượng gốc khi xin audio focus, độ ổn định metadata MediaSession của YouTube.
- Không có tính năng tải video YouTube về máy. Web app vẫn dùng được song song qua trình duyệt hoặc nút **Mở web**.

## Build lại từ mã nguồn

Yêu cầu: JDK 17 (`javac`, `keytool`), `zip`, `curl` và các công cụ Android build (trên Termux: `pkg install aapt d8 apksigner zipalign openjdk-17 zip`).

```bash
cd youtube-dub/apk
bash build.sh
```

Script sẽ:
1. Tải `android.jar` (Android 14) vào `build/android.jar` nếu chưa có.
2. Sinh `R.java` bằng `aapt`.
3. Biên dịch toàn bộ `src/com/loctieng/youtube/*.java` bằng `javac` (`-source 8 -target 8`).
4. Chuyển sang DEX bằng `d8 --min-api 24`, đóng gói bằng `aapt`, căn chỉnh `zipalign`.
5. Ký bằng keystore debug (`build/debug.keystore`, tự tạo) với `apksigner` → `apk/youtube-dub.apk`.

Thông tin APK: package `com.loctieng.youtube`, minSdk 24 (Android 7.0), targetSdk 34 (Android 14), quyền `INTERNET`, `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `POST_NOTIFICATIONS`, `MODIFY_AUDIO_SETTINGS`.

## Cấu trúc thư mục

```
apk/
  AndroidManifest.xml
  build.sh
  res/
    drawable/ic_launcher.xml   # icon app
    drawable/ic_bubble.xml     # icon thông báo nền
    values/strings.xml         # tên app
  src/com/loctieng/youtube/
    MainActivity.java          # màn hình cài đặt: server, quyền, giọng, nhận link chia sẻ
    DubService.java            # foreground service: MediaSession, resolve/job, poll, tải khối, UI state
    DubNotificationListener.java # NotificationListenerService để lấy quyền đọc MediaSession
    DubAudioEngine.java        # MediaPlayer + đồng bộ timeline + audio focus duck
    OverlayBubble.java         # cửa sổ nổi: bong bóng + bảng điều khiển
    DubApi.java                # HTTP client gọi server youtube-dub
  youtube-dub.apk              # APK đã build (ký debug)
  build/                       # file tạm + android.jar + keystore (không commit)
```
