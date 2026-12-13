# CoolTune

App Android (cần **root**: Magisk / KernelSU) để chạy mát máy:

- Cap tần số tối đa CPU (từng cụm `policy*`) theo % của max phần cứng
- Cap tần số tối đa GPU (Adreno `kgsl` hoặc devfreq Mali/khác)
- Khoá tần số quét 60/90/120 Hz (`peak_refresh_rate` / `min_refresh_rate`)
- Preset Mát / Cân bằng / Khôi phục, tuỳ chọn tự áp lại khi bật máy
- Sau khi ghi sẽ **đọc lại** để báo node nào bị kernel khoá hoặc thermal đè

Không cần thư viện ngoài, thuần Kotlin + View code.

## Build bằng GitHub Actions

1. Tạo repo mới, đẩy toàn bộ thư mục này lên (nhớ cả thư mục `.github`).
2. Vào tab **Actions** → **Build APK** → **Run workflow** (hoặc cứ push lên `main` là tự chạy).
3. Chạy xong, kéo xuống mục **Artifacts** tải `CoolTune-debug-apk`, giải nén ra `app-debug.apk`, cài vào máy.
4. Mở app, cấp root khi Magisk/KernelSU hỏi.

## Build local

Mở thư mục bằng Android Studio (JDK 17), hoặc cài Gradle 8.9 rồi `gradle assembleDebug`.

## Lưu ý

- Chưa kiểm tra trên máy thật: kernel nhiều hãng khoá node cpufreq/gpu hoặc thermal tự ghi đè, app sẽ báo ⚠ khi vậy.
- Hz: một số hãng (Samsung, Xiaomi...) dùng setting riêng nên `peak_refresh_rate` có thể không ăn.
- Nút **Khôi phục** đưa CPU/GPU về max phần cứng và xoá setting Hz.
- Không đụng tới thermal của hãng, đừng tắt nó đi.
