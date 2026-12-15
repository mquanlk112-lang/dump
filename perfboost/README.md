# PerfBoost

App Android tối ưu hiệu năng / tăng tần số quét bằng **Root (Magisk/KernelSU)** hoặc **Shizuku** (không cần root). Giao diện theo phong cách One UI (Samsung): nền sáng/tối theo hệ thống, card bo tròn, ít màu, accent xanh.

## Tính năng

- **Tần số quét (Hz):** đặt `peak_refresh_rate` / `min_refresh_rate` theo các mode màn hình hỗ trợ (60/90/120/144Hz...) hoặc trả về Auto.
- **Animation 0.5x:** giảm `window_animation_scale`, `transition_animation_scale`, `animator_duration_scale`.
- **CPU performance:** đưa toàn bộ nhân CPU về governor `performance` và khoá `scaling_min_freq` ở mức max (cần Root).
- **GPU performance:** đưa GPU về governor `performance` — hỗ trợ Adreno (`/sys/class/kgsl/kgsl-3d0/devfreq/governor`) và MediaTek (`/sys/kernel/gpu/gpu_governor`) (cần Root).
- **Dọn nền:** `am kill-all`, xả cache RAM `drop_caches` (drop_caches cần Root).
- **Boost ngay / Khôi phục:** một nút áp dụng hoặc hoàn tác toàn bộ cấu hình.
- **Nhận diện root backend:** tự phát hiện Magisk, KernelSU, KernelSU-Next, SukiSU Ultra, APatch hoặc **temp root** (chỉ sống đến lần reboot), kèm phiên bản, kernel, manager đang cài (bấm **Mở** để nhảy sang app manager) và nút **Kiểm tra lại**.
- **Temp root:** card riêng cảnh báo root tạm thời + nút "Temp root là gì?" giải thích (Help Root / GhostLock / fastboot boot + KernelSU/SukiSU manager).
- **Cấp quyền Root:** nút gọi `su -c id` để bật hộp thoại superuser của manager (khi su/temp root đã có), và tự dò tool temp root đã cài (Help Root, GhostLock, DirtyFrag...) để mở nhanh.
- **Theme dạng file (RRO):** chọn file `.apk` overlay hoặc `.zip` chứa nhiều overlay APK → cài bằng `pm install -S` qua Shizuku, bật bằng `cmd overlay enable --user 0`; danh sách overlay người dùng có switch bật/tắt, nút **Gỡ đã cài**. Chạy trên ColorOS/OPPO (Android 11+), không cần root.
- **Theme Xiaomi/HyperOS (.mtz / backup Theme Manager):** đọc file `.mtz` hoặc bản sao lưu `.bak`/`.zip` của `com.android.thememanager` → lấy tên/tác giả/mô tả + ảnh preview, **hình nền** (đặt trực tiếp hoặc qua trình đặt hình nền của máy), **font** (module root nếu có root, không thì lưu `.ttf`) và **icon pack** (xuất `.zip`). Không cần root hay Shizuku cho phần đọc file.
- **Hình nền động (miwallpaper):** dựng lại hiệu ứng của theme Xiaomi bằng `WallpaperService` của app — ảnh day/night cross-fade theo giờ (06:00–18:00 là ngày, có hiệu ứng mờ dần 1.5s khi đổi), dock kính mờ ở đáy (blur vùng ảnh phía sau + tint trắng 20% + viền sáng, đúng tỉ lệ 1040×274 / radius 100 / cách đáy 90 trên khung 1080×2400), parallax nhẹ khi vuốt trang. Đặt bằng `ACTION_CHANGE_LIVE_WALLPAPER` → ColorOS hiện màn hình xem trước, bấm Áp dụng.
- **Nhật ký:** log kết quả từng lệnh ngay trong app.

## Temp root là gì?

Root chỉ có hiệu lực trong phiên boot hiện tại, reboot là mất. Hai cách phổ biến:

- **Exploit (Help Root, GhostLock, DirtyFrag...)**: nạp KernelSU/SukiSU vào kernel trong RAM, không cần mở bootloader; manager KernelSU / KernelSU-Next / SukiSU Ultra / APatch nhận root và cấp quyền cho app.
- **`fastboot boot`** file `init_boot`/`boot` đã vá KernelSU (không flash vào máy).

PerfBoost không tự khai thác root — nó dùng `su` có sẵn (bền hay tạm đều được), hiển thị trạng thái "Tạm thời" khi không thấy dấu vết manager bền, và nhắc bạn chạy lại công cụ temp root sau khi reboot rồi bấm **Boost lại**.

## Theme dạng file (RRO)

Giống ý tưởng của *Zipper for HyperOS/MIUI* nhưng dùng chuẩn Android RRO nên chạy được trên OPPO/ColorOS:

- File `.apk` là một RRO overlay (có `<overlay android:targetPackage="..."/>` trong manifest) hoặc file `.zip` chứa nhiều overlay `.apk`.
- App đẩy APK qua stdin vào `pm install -r -t -S <size>` (chạy bằng Shizuku uid shell), rồi bật bằng `cmd overlay enable --user 0 <package>`.
- Danh sách overlay cài bởi người dùng hiện trong card **Theme (RRO)**, bật/tắt bằng switch; **Gỡ đã cài** gọi `pm uninstall` cho các package đã cài qua app.
- File `.mtz` của MIUI/HyperOS **không** cài làm overlay được — định dạng đó do Theme Manager của Xiaomi xử lý, ColorOS không đọc.

## Theme Xiaomi/HyperOS

Card **Theme** nhận thêm 2 loại file của Xiaomi và tách phần dùng được trên ColorOS:

- **Bản sao lưu Theme Manager** (`Chủ đề(com.android.thememanager).zip` → bên trong là `.bak`):
  - File `.bak` là `MIUI BACKUP` + `ANDROID BACKUP` (tar, có thể gzip) — app đọc trực tiếp theo kiểu streaming, không giải nén ra bộ nhớ.
  - Metadata theme (`ef/MIUI/theme/.data/meta/theme/*.mrm`, JSON) cho tên, tác giả, mô tả, danh sách component (`subResources`).
  - Component `.mrc` là zip hoặc file thô: `wallpaper` (JPEG), `miwallpaper` (zip có `bg/day_portrait.jpg`), `fonts` (TTF/OTF), `icons` (zip chứa `res/drawable-xxhdpi/*.png`).
- **File `.mtz`**: zip có `description.xml` — lấy `preview*`, `wallpaper/*`, `fonts/*.ttf`, `icons`.
- Áp dụng được trên OPPO (ColorOS):
  - **Hình nền**: đặt **màn hình chính** và **màn hình khóa** riêng từng cái (`WallpaperManager.setBitmap` với `FLAG_SYSTEM` / `FLAG_LOCK`) — ROM nào chặn màn hình khóa thì màn hình chính vẫn được đặt. Nếu `isSetWallpaperAllowed` = false hoặc lệnh trực tiếp lỗi, app chuyển sang mở **trình đặt hình nền của hệ thống** (`ACTION_ATTACH_DATA` + FileProvider) để đặt bằng app hệ thống.
  - **Font**: ColorOS/Android 12+ không cho app đổi font (`FontManagerService` chỉ nhận font do hãng ký, `cmd font update <font> <signature>`, shell không có `UPDATE_FONTS`). App làm đường duy nhất chạy được: đọc `/system/etc/fonts.xml`, lấy các file của family `sans-serif`, tạo **module Magisk/KernelSU/APatch** (`module.prop` + `system/fonts/<file>`) rồi cài bằng `ksud module install` / `magisk --install-module` / `apd module install` khi có root; không có root thì lưu `.ttf` vào `Download/PerfBoost/` kèm giải thích. Module cần root bền (temp root mất khi reboot nên module không chạy).
  - **Icon pack**: xuất `.zip` (PNG theo package trong `fancy_icons/<pkg>/h.png`) vào `Download/PerfBoost/` — ColorOS launcher không nhận icon pack ngoài, chỉ dùng được với launcher bên thứ ba.
- **Hình nền động**: `miwallpaper` là script engine MAML của MIUI (`manifest.xml` với biến, biểu thức, blur group) — không chạy được ngoài HyperOS, nên app vẽ lại phần nhìn thấy được của layout đó (day/night + dock kính mờ) bằng `WallpaperService` thuần Android. Đổi ngày/đêm theo giờ máy (06:00–18:00), không có dữ liệu bình minh/hoàng hôn như binder thời tiết của MIUI.
- Không áp được trên ColorOS: khóa màn hình MAML (`lockstyle`, 35 MB XML + ảnh), `statusbar`, `systemui`, `launcher`, widget `clock_2x4`, `miwallpaper` (hình nền động) — đều là resource của engine MIUI/HyperOS.

## Yêu cầu

- Android 8.0+ (API 26+).
- **Root** (Magisk / KernelSU / APatch) hoặc **Shizuku** đang chạy (bật qua ADB hoặc Wireless debugging).
- Khi dùng Shizuku: mở app → bấm **Cấp quyền** → cho phép trong hộp thoại Shizuku.
- Một số tweak sysfs (CPU/GPU governor, `drop_caches`) cần Root vì Shizuku chạy với uid `shell` không ghi được `/sys`.

## Build

```bash
# Debug APK
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk

# Release APK (ký bằng debug key để cài trực tiếp)
./gradlew assembleRelease      # app/build/outputs/apk/release/app-release.apk
```

Hoặc đẩy lên GitHub, workflow `.github/workflows/perfboost-build.yml` sẽ tự build và đính kèm APK vào **Artifacts** (và tạo Release khi push tag).

## Cấu trúc

```
app/src/main/java/com/mquan/perfboost/
├── Shell.kt         # chạy lệnh qua su (root) hoặc Shizuku (IRemoteProcess)
├── BoostEngine.kt   # các script tweak: Hz, animation, CPU/GPU governor, cleanup
└── MainActivity.kt  # giao diện Jetpack Compose (Material 3, dark)
```

## Lưu ý

- Đây là app tweak hệ thống: đổi governor/khoá xung có thể làm máy nóng hơn hoặc tốn pin hơn. Dùng **Khôi phục** để về mặc định.
- Việc đặt `min_refresh_rate` cao có thể không giữ được trên một số ROM (ROM tự hạ Hz khi không chạm màn hình).
- Không có gì được gửi ra ngoài máy — app chỉ chạy lệnh shell cục bộ.
