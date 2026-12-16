# APK Android — Lồng tiếng YouTube (WebView wrapper)

`youtube-dub.apk` là ứng dụng Android nhỏ (WebView) bọc giao diện web của `youtube-dub`. APK **không chứa sẵn địa chỉ server** — lần đầu mở app sẽ hỏi địa chỉ server đang chạy (có thể đổi bất cứ lúc nào bằng nút **Đổi máy chủ** trên thanh trên cùng).

## Cài đặt & dùng

1. Chép `youtube-dub.apk` sang điện thoại (hoặc tải từ repo), mở file và cho phép **Cài đặt ứng dụng không rõ nguồn gốc** khi được hỏi.
2. Chạy server `youtube-dub` (local hoặc deploy — xem `../README.md`).
3. Mở app, nhập địa chỉ server:
   - Server chạy trên PC cùng mạng Wi-Fi: `http://192.168.x.x:3000` (nhớ mở firewall cổng 3000).
   - Server chạy công khai: `https://loctieng.example.com` (khuyến nghị HTTPS).
   - Server chạy ngay trên điện thoại bằng Termux: `http://127.0.0.1:3000`.
   - Có thể bỏ `http://`, app tự thêm.
4. Bấm **Lưu** để tải giao diện web. Địa chỉ được lưu lại cho lần mở sau.

## Tính năng của wrapper

- Toàn màn hình WebView: JavaScript, DOM storage, cookie, phát media không cần chạm lần đầu, cho phép HTTP nội bộ (cleartext), giữ màn hình sáng khi đang dùng.
- Chọn file audio/video để tải lên (dùng trình chọn file của Android, `<input type="file">`).
- Tải MP3 lồng tiếng đầy đủ + phụ đề SRT về thư mục **Downloads** của máy (qua DownloadManager; Android 9 trở xuống sẽ hỏi quyền lưu trữ).
- Chế độ iOS trong web vẫn dùng được; nút Back Android quay lại trang trước trong WebView.
- Màn hình lỗi tiếng Việt khi mất mạng / sai địa chỉ / lỗi SSL, có nút **Thử lại** và **Đổi máy chủ**.
- User-Agent được chỉnh nhẹ (bỏ `wv`, `Version/4.0`) để YouTube IFrame ổn định hơn trong WebView.

## Giới hạn đã biết

- Bản này **đã build và kiểm tra chữ ký (apksigner verify OK, aapt dump badging OK)** nhưng **chưa cài thử trên điện thoại thật/emulator** trong môi trường Termux này. Nếu YouTube báo lỗi phát trong WebView (ví dụ video cấm nhúng), hãy thử tải video lên ở mục dự phòng hoặc dùng trình duyệt Chrome.
- APK ký bằng **debug keystore** (`build/debug.keystore`, không commit) — phù hợp dùng cá nhân. Muốn phát hành rộng rãi hãy tự ký bằng keystore riêng.
- App cần server chạy được; bản thân APK không tự chạy server. Server chạy trên điện thoại qua Termux cần được bật trước khi mở app.
- Không có tính năng tải video YouTube về máy; chỉ là lớp vỏ của web app.

## Build lại từ mã nguồn

Yêu cầu: JDK 17 (`javac`, `keytool`), `zip`, `curl` và các công cụ Android build (trên Termux: `pkg install aapt d8 apksigner zipalign openjdk-17 zip`).

```bash
cd youtube-dub/apk
bash build.sh
```

Script sẽ:
1. Tải `android.jar` (Android 14) vào `build/android.jar` nếu chưa có (nguồn: `Sable/android-platforms`).
2. Sinh `R.java` bằng `aapt`.
3. Biên dịch `src/com/loctieng/youtube/MainActivity.java` bằng `javac` (`-source 8 -target 8`).
4. Chuyển sang DEX bằng `d8 --min-api 24`, đóng gói bằng `aapt`, căn chỉnh `zipalign`.
5. Ký bằng keystore debug (`build/debug.keystore`, tự tạo) với `apksigner` (v1/v2/v3) → `apk/youtube-dub.apk`.

Thông tin APK: package `com.loctieng.youtube`, minSdk 24 (Android 7.0), targetSdk 34 (Android 14), dung lượng ~21 KB, quyền `INTERNET` + `WRITE_EXTERNAL_STORAGE` (chỉ Android ≤ 9).

## Cấu trúc thư mục

```
apk/
  AndroidManifest.xml
  build.sh
  res/
    drawable/ic_launcher.xml   # icon vector
    values/strings.xml         # tên app
  src/com/loctieng/youtube/
    MainActivity.java          # toàn bộ logic WebView wrapper
  youtube-dub.apk              # APK đã build (ký debug)
  build/                       # file tạm + android.jar + keystore (không commit)
```
