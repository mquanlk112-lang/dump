# PerfBoost

App Android tối ưu hiệu năng / tăng tần số quét bằng **Root (Magisk/KernelSU)** hoặc **Shizuku** (không cần root). Giao diện theo phong cách One UI (Samsung): nền sáng/tối theo hệ thống, card bo tròn, ít màu, accent xanh. Từ 2.0.0 có thêm **Theme iOS 17** cho ColorOS: hình nền gradient (tĩnh + động), theme `.theme` với khóa màn hình kiểu iOS 17, icon squircle, font Inter và màn hình xem trước đầy đủ.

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
- **Theme OPPO (.theme):** đọc theme làm riêng cho ColorOS (OPPO Theme Store / designer): tên, tác giả, mô tả, ảnh xem trước, **hình nền chính + khóa màn hình**, nền khóa `lockstyle`, font, icon pack; **Áp dụng ngay** (Root/Shizuku) gửi file cho `ThemeApplyService` của Theme Store để ColorOS nạp **cả theme** như khi bấm Áp dụng trong store (khóa màn hình, status bar, launcher, system UI); hoặc **Mở Theme Store** để dùng giao diện store.
- **Chuyển theme Xiaomi (.mtz) → OPPO (.theme):** quăng file `.mtz` vào là app tự dựng một `.theme` ColorOS: hình nền chính + khóa (`oppo_default_wallpaper` / `oppo_default_keyguard_wallpaper`), icon pack (`res/drawable-xxhdpi/<pkg>.png`), khóa màn hình (`lockscreen/lockstyle` — giữ MAML gốc nếu đơn giản, không thì dựng bản ColorOS có nền + đồng hồ + kéo lên mở khóa), ảnh xem trước (`picture/`), `themeInfo.xml` đúng `EditorVersion` của máy, UUID mới, `packageInfo` khai báo đủ module. Sau đó bấm **Áp dụng ngay**.
- **Theme Xiaomi/HyperOS (.mtz / backup Theme Manager):** đọc file `.mtz` hoặc bản sao lưu `.bak`/`.zip` của `com.android.thememanager` → lấy tên/tác giả/mô tả + ảnh preview, **hình nền** (đặt trực tiếp hoặc qua trình đặt hình nền của máy), **font** (module root nếu có root, không thì lưu `.ttf`) và **icon pack** (xuất `.zip`). Không cần root hay Shizuku cho phần đọc file.
- **Hình nền động (miwallpaper):** dựng lại hiệu ứng của theme Xiaomi bằng `WallpaperService` của app — ảnh day/night cross-fade theo giờ (06:00–18:00 là ngày, có hiệu ứng mờ dần 1.5s khi đổi), dock kính mờ ở đáy (blur vùng ảnh phía sau + tint trắng 20% + viền sáng, đúng tỉ lệ 1040×274 / radius 100 / cách đáy 90 trên khung 1080×2400), parallax nhẹ khi vuốt trang. Đặt bằng `ACTION_CHANGE_LIVE_WALLPAPER` → ColorOS hiện màn hình xem trước, bấm Áp dụng.
- **Theme iOS 17:** hình nền gradient iOS 17 (tối/sáng) đặt trực tiếp; hình nền động (blob màu trôi + dock kính lỏng, tự sáng ngày / tối đêm); tạo file `.theme` cho ColorOS gồm wallpaper, khóa màn hình kiểu iOS 17 (đồng hồ lớn `HH:mm`, ngày, vuốt lên mở khóa), icon squircle cho toàn bộ app đã cài và ảnh xem trước; font Inter (thay SF Pro) cài bằng module root; màn hình **Xem trước iOS 17** mô phỏng khóa màn hình (vuốt lên, vân tay), màn hình chính (icon app thật trong squircle, dock kính) và trung tâm điều khiển.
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

## Theme OPPO (.theme) và chuyển từ theme Xiaomi (.mtz)

File `.theme` là theme làm riêng cho ColorOS (từ OPPO Theme Store hoặc designer làm bằng OPPO Theme Editor). App nhận file này và:

- Đọc `themeInfo.xml` (hoặc `description.xml`): tên (`Summary`), tác giả, mô tả, phiên bản, `UUID`/`PackageName`, danh sách thành phần (`packageInfo`), độ phân giải hỗ trợ.
- Lấy ảnh xem trước trong `picture/res/drawable-xxhdpi-*` — chọn đúng thư mục độ phân giải gần với màn hình máy.
- Tách `wallpaper` (zip con): `oppo_default_wallpaper` (màn hình chính) và `oppo_default_keyguard_wallpaper` (màn hình khóa), chọn thư mục độ phân giải gần nhất.
- Tách nền khóa màn hình từ `lockscreen/lockstyle` → `advance/bg_<tỉ lệ>.jpg` (2400×1080 → `bg_20x9.jpg`), nhận biết `advance/manifest.xml` (khóa màn hình OPPO).
- Tách font (`fonts`) → module root hoặc lưu `.ttf`; icon pack (`icons`) → xuất `.zip`.
- **Áp dụng ngay (Root/Shizuku)**: chép `.theme` vào thư mục của Theme Store, cấp `MANAGE_EXTERNAL_STORAGE`, tạm tắt `cached_apps_freezer`, rồi gửi `am startservice -n <store>/ThemeApplyService --es THEME_PATH <path>` — đúng chuỗi lệnh Theme Store dùng khi bấm **Áp dụng**; chờ `applied_default_theme_package_name` đổi sang UUID của theme (theme lớn mất 1–3 phút) rồi khôi phục cài đặt. Nhờ đó ColorOS nạp **cả** khóa màn hình (`lockstyle`), status bar, launcher, system UI. Có root thì còn đánh thức tiến trình store bị freezer nhốt (`cgroup.freeze = 0`).
- **Mở Theme Store**: gửi file `.theme` sang Theme Store của OPPO (`com.heytap.themestore`, action `com.oplus.themestore.action.PREVIEW_THEME` / `oppo.intent.action.OPPO_PREVIEW_THEME` của `ThemeDetailActivity`) để hiện trang xem trước rồi bấm **Dùng thử / Áp dụng**. Nếu máy không gọi được Theme Store, app lưu file vào `Download/PerfBoost/` và hướng dẫn mở bằng File Manager → chọn Theme Store.
- Theme chỉ có widget (`theme-widget/`) vẫn nhập được — dùng **Mở Theme Store** để cài widget pack.

### Chuyển theme Xiaomi `.mtz` sang `.theme` OPPO

Chọn file `.mtz` như bình thường: app vẫn tách phần dùng trực tiếp (hình nền, font, icon) như trước, **và** tự dựng thêm một theme OPPO để áp dụng bằng engine ColorOS:

| Thành phần MIUI | Thành phần OPPO được tạo |
|---|---|
| `wallpaper/default_wallpaper.*` | `wallpaper` → `res/drawable-xxhdpi-<W>x<H>/oppo_default_wallpaper.*` |
| `wallpaper/default_lock_wallpaper.*` | `wallpaper` → `res/drawable-xxhdpi-<W>x<H>/oppo_default_keyguard_wallpaper.*` |
| `icons` (zip, `res/drawable-xxhdpi/<pkg>.png`) | `icons` (giữ nguyên tên package, bỏ file rác) |
| `lockscreen` (`advance/manifest.xml` MAML) | `lockscreen/lockstyle`: giữ nguyên MAML nếu chỉ dùng lệnh ColorOS hiểu; nếu là MAML động của MIUI (`BinderCommand`, `ExternalCommands`, `config.xml`, version 2) thì dựng bản ColorOS: nền khóa theme + đồng hồ + kéo lên mở khóa, kèm `advance/<tỉ lệ>/manifest.xml` cho mọi tỉ lệ màn hình |
| `preview/*` | `picture/res/drawable-xxhdpi-<W>x<H>/preview_lock|launcher|menu|set|msg|dial.png` + `thumbnail.png` (JPEG được mã hoá lại thành PNG) |
| `description.xml` | `themeInfo.xml`: `EditorVersion` = `ro.oplus.theme.version` của máy, UUID/PackageName mới, `packageInfo` khai báo đúng module có trong gói, `resolutionInfo` theo màn hình |

Không chuyển được (engine MIUI, không có tên resource tương ứng trên ColorOS): `com.android.systemui`, `com.miui.home`, `com.android.settings/contacts/mms`, `framework-miui-res`, widget `clock_*`, `aod`. App ghi rõ những phần bị bỏ qua trong log. Font vẫn dùng nút **Áp dụng font** ở card Theme Xiaomi (module root) — theme OPPO không khai báo module `fonts` vì định dạng font của ColorOS khác MIUI.

Lưu ý: cùng một UUID thì Theme Store coi là "đã áp dụng" và bỏ qua, nên mỗi lần chuyển app sinh UUID mới — muốn áp lại chỉ cần chuyển lại file.

## Theme iOS 17 (2.0.0)

Card **iOS 17** trong app gồm 6 phần, mỗi phần áp dụng được thật trên ColorOS trừ phần xem trước:

| Nút | Làm gì | Cần quyền |
|---|---|---|
| **Xem trước iOS 17** | Màn hình mô phỏng toàn màn hình: khóa màn hình (ngày + đồng hồ lớn, vuốt lên hoặc chạm vân tay để mở), màn hình chính (icon app đã cài được mask squircle, dock kính lỏng, chấm trang), trung tâm điều khiển (ô bật/tắt, thanh sáng, âm lượng kéo được) | Không |
| **Tạo theme iOS 17 (.theme)** | Dựng file `.theme` cho ColorOS rồi nhập vào danh sách Theme OPPO bên dưới | Không |
| **Hình nền tối / sáng** | Sinh hình nền gradient iOS 17 đúng độ phân giải máy, đặt màn hình chính + khóa (có fallback sang trình đặt hình nền hệ thống) | Không |
| **Hình nền động** | Bật `LiveWallpaperService` ở chế độ iOS 17: 5 blob màu trôi chậm, tự chuyển bản sáng (06:00–18:00) / tối, dock kính lỏng (blur lấy từ chính nền) | Không |
| **Font iOS (Root)** | Cài font Inter (SIL OFL — bản mã nguồn mở gần nhất với SF Pro) làm font hệ thống: module Magisk/KernelSU/APatch thay các file `sans-serif` trong `/system/etc/fonts.xml`, map đúng weight Regular / Medium / SemiBold / Bold | Root |

File `.theme` sinh ra gồm:

- `themeInfo.xml` — `EditorVersion` lấy từ `ro.oplus.theme.version` của máy, UUID mới mỗi lần tạo, `packageInfo` khai báo `wallpaper`, `lockscreen`, `icons`, `picture`.
- `wallpaper` — `oppo_default_wallpaper` + `oppo_default_keyguard_wallpaper` (gradient iOS 17, JPEG).
- `lockscreen/lockstyle` — MAML ColorOS: `<DateTime format="HH:mm" size="230">` (đồng hồ lớn kiểu iOS 17), dòng ngày `EEE, d MMMM`, dòng "Vuốt lên để mở khóa", `<ExternCommand command="unlock">` khi kéo lên; kèm `advance/<tỉ lệ>/manifest.xml` cho mọi tỉ lệ màn hình.
- `icons` — `res/drawable-xxhdpi/<package>.png` cho từng app đang có icon ngoài màn hình chính: app adaptive icon được vẽ nền + foreground vào squircle bán kính 22,37% (tỉ lệ góc iOS), app thường được đặt vào squircle trắng.
- `picture` — `preview_lock`, `preview_launcher`, `thumbnail` vẽ sẵn bằng Canvas (đồng hồ + ngày; lưới icon + dock).

Sau khi tạo, dùng thẻ **Theme OPPO** ngay bên dưới để **Áp dụng ngay** (Root/Shizuku) hoặc **Mở Theme Store** → Dùng thử / Áp dụng.

### Giới hạn thật tế trên ColorOS

- App thường **không thể** thay khóa màn hình, trung tâm điều khiển hay hiệu ứng vân tay của hệ thống — chỉ có engine theme của ColorOS (file `.theme` qua Theme Store) mới đổi được khóa màn hình / icon / hình nền hệ thống, và RRO overlay (đã hỗ trợ ở card Theme) đổi được một phần màu/status bar.
- Ảnh nền, icon, đồng hồ trong theme là **dựng lại theo phong cách iOS 17** (gradient, squircle, bố cục đồng hồ), không chứa asset gốc của Apple; SF Pro là font có bản quyền nên app dùng **Inter** (SIL OFL, có kèm `assets/fonts/OFL-Inter.txt`).
- Một số ROM ColorOS chặn cài `.theme` ngoài Theme Store — khi đó dùng nút "Mở Theme Store" hoặc chỉ dùng hình nền / hình nền động / font.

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
├── Ios17.kt         # theme iOS 17: sinh hình nền, squircle icon, dựng .theme, renderer live wallpaper
├── Ios17PreviewActivity.kt # màn hình xem trước iOS 17 (Compose)
└── MainActivity.kt  # giao diện Jetpack Compose (Material 3, dark)
```

## Lưu ý

- Đây là app tweak hệ thống: đổi governor/khoá xung có thể làm máy nóng hơn hoặc tốn pin hơn. Dùng **Khôi phục** để về mặc định.
- Việc đặt `min_refresh_rate` cao có thể không giữ được trên một số ROM (ROM tự hạ Hz khi không chạm màn hình).
- Không có gì được gửi ra ngoài máy — app chỉ chạy lệnh shell cục bộ.
