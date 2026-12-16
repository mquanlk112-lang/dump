# PerfBoost

App Android tối ưu hiệu năng / tăng tần số quét bằng **Root (Magisk/KernelSU)** hoặc **Shizuku** (không cần root). Giao diện theo phong cách One UI (Samsung): nền sáng/tối theo hệ thống, card bo tròn, ít màu, accent xanh. Từ 2.0.0 có thêm **Theme iOS 17** cho ColorOS: hình nền gradient (tĩnh + động), theme `.theme` với khóa màn hình kiểu iOS 17, icon squircle, font Inter và màn hình xem trước đầy đủ.

## 2.2.3 — Sửa tận gốc hộp thoại "unofficial source" của Theme Store

Bản 2.2.2 vẫn không sửa được máy đang có **Theme Store CN cài ngoài trong `/data/app`** vì hai lớp bảo vệ của ColorOS: `pm uninstall` bị `OplusForbidUninstallAppManager` chặn (gói nằm trong `uninstall_hide` và có chữ ký Oplus/HeyTap), còn `pm clear` gói hệ thống `com.oplus.themestore` bị `OplusClearDataProtectManager` chặn với uid shell. Vì vậy log cũ báo "đã reset xong" trong khi app lỗi vẫn còn nguyên.

Nguyên nhân thật của hộp thoại: APK v17.24.0 sideload chỉ có `base.apk`, **thiếu các split động cài lúc tải từ store** (`dynamicthemecard_AgentInit`, `dynamicthemedetail_AgentInit`). Lớp `StartupInstallSourceGate` coi gói base-only là "unofficial source"; xóa data hay cài lại đúng base.apk đó không thể bỏ hộp thoại.

2.2.3 sửa bằng cách khôi phục đúng bản Theme Store đầy đủ nằm sẵn trong ROM:

- **Dò bản factory cùng gói** trong `/my_heytap/del-app/KeKeThemeSpace/KeKeThemeSpace.apk` (và các đường dẫn `del-app`/`app` hợp lý khác), đọc metadata APK để xác nhận đúng `packageName`/`versionCode`.
- **Cài đè bản factory** bằng `pm install -r -d -i com.heytap.market --user 0 <apk>`: đây là cập nhật cùng gói, cùng chữ ký HeyTap nên **không cần gỡ bảo vệ**. Android 13 cấp `INSTALL_ALLOW_DOWNGRADE` cho shell/root nên hạ từ v17.24.0 (1724003) về bản ROM 9.3.5 (90354) hợp lệ.
- **Xác minh sau khi cài**: kiểm tra lại `dumpsys package`/`pm path`, bắt buộc đúng `versionCode` factory và APK nằm trong `/data/app`; nếu lệnh báo `Success` mà phiên bản chưa đổi thì ghi lỗi, không báo thành công.
- **Chỉ xóa dữ liệu gói không phải hệ thống bằng Shizuku**; `com.oplus.themestore` là app hệ thống nên bị chặn `pm clear` với uid shell — log ghi rõ **bỏ qua, cần Root**, không giả là đã xóa toàn bộ. Có Root thì xóa mọi user và dọn `/data/user*`, `/data/data`, profile còn sót.
- **Fallback root**: nếu cài đè thất bại, root gỡ gói cũ rồi cài lại bản factory; nếu vẫn lỗi thì trả kết quả thất bại.
- **Mở lại Theme Store** bằng launcher `ThemeActivity`, xóa `logcat` trước khi mở và kiểm tra lại dấu hiệu `unofficial source` / `OPPO_COMPONENT_SAFE`. Nếu log vẫn còn lỗi, kết quả là thất bại kèm hướng dẫn khởi động lại, không phải "đã reset xong".
- Kết quả trả về có `repaired`, `fullyWiped`, `summary`, `clearedPackages`, `skippedPackages`, `warnings`; UI chỉ in summary cuối log. Trường hợp Shizuku không xóa được app hệ thống sẽ hiện cảnh báo rõ thay vì câu thành công chung.
- Test mới: chọn bản factory đúng gói, kiểm tra downgrade/version/path sau cài, quyết định clear theo quyền, nhận diện `Success`/`Failure`, mở Theme Store, và summary không được bắt đầu bằng `✓` khi còn lỗi.

## 2.2.2 — Sửa Theme Store sâu như mới xóa sạch máy

Bản 2.2.1 mới chỉ gỡ bản cập nhật của đúng một gói Theme Store và xóa dữ liệu user hiện tại; máy có **Theme Store CN cài ngoài trong `/data/app`** (khác gói với Theme Store gốc trong ROM) thì vẫn còn nguyên app lỗi. 2.2.2 nâng cấp card **Sửa Theme Store**:

- **Dò tất cả gói Theme Store** (`com.heytap.themestore`, `com.oplus.themestore`, `com.nearme.themestore`, `com.oppo.themestore`, `com.coloros.themestore`) thay vì dừng ở gói đầu tiên.
- **Gỡ hẳn Theme Store cài ngoài trong `/data/app`** khi ROM có Theme Store gốc để quay về (`pm uninstall --user` mọi user nếu có root). Nếu ROM không có bản gốc thì giữ lại APK duy nhất, chỉ xóa dữ liệu.
- **Gỡ bản cập nhật Theme Store hệ thống** bằng `cmd package uninstall-system-updates`; nếu ROM không hỗ trợ hoặc lệnh không đưa được về phân vùng ROM thì fallback `pm uninstall --user` + `pm install-existing`, rồi `pm enable`.
- **Xóa dữ liệu + cache ở mọi user Android** (`pm list users` → `pm clear --user <u>` hai lượt cho user hiện tại), xóa `Android/data`, `Android/media` của app trên bộ nhớ dùng chung; khi có root xóa sạch thư mục còn sót trong `/data/user/<u>`, `/data/user_de/<u>`, `/data/media/<u>/Android/...`, `/data/data` và profile.
- **Reset appops** (`appops reset`) rồi cấp lại `MANAGE_EXTERNAL_STORAGE` để đọc file trong Download; mở lại Theme Store gốc và kiểm tra `logcat` còn hộp thoại *unofficial source* / `OPPO_COMPONENT_SAFE` không.
- Không đụng ảnh, tin nhắn, ứng dụng khác hay file `.theme` trong `Download/PerfBoost`; không tự xóa APK khi không có bản ROM thay thế.
- Test: thêm test chọn gói cần gỡ (`plan`), đọc danh sách user, nhận diện gói cài ngoài và installer.

## 2.2.1 — sửa lỗi theme áp được mỗi hình nền

Nguyên nhân thật (soi Theme Store + file `.theme` sinh ra): (1) nhánh copy lockstyle trong Theme Store chỉ chạy khi file nằm ở thư mục nội bộ (`theme_bak/customized_theme`, `media/themeInner`…) — file đưa từ `/sdcard/Download/PerfBoost` bị bỏ qua khóa màn hình âm thầm; (2) bản đã cài thiếu luôn module `icons`; (3) MAML tự sinh dùng `<Text format=>` (ColorOS chỉ nhận `text=` cho `<Text>`, `format=` chỉ dành cho `<DateTime>`); (4) `IsGlobalTheme` bị ép cứng `1` kể cả với theme một phần.

- **Giao file từ thư mục nội bộ của Theme Store** (`<custom>/theme_bak/customized_theme/`, `/data/theme_bak/customized_theme/`, `<product>/media/themeInner/`…) để nhánh lockstyle chạy; không ghi được thì mới fallback `/sdcard` và (khi có root) chép thẳng `lockstyle`/`icons` vào `/data/theme`.
- **Icon pack đầy đủ hơn:** luôn ưu tiên `res/drawable-xxhdpi/<pkg>.png` tĩnh (ảnh fancy không còn giành chỗ của icon thật), alias package MIUI → ColorOS (`com.android.deskclock` → `com.coloros.alarmclock`, `com.miui.gallery` → `com.coloros.gallery3d`, …), và dựng lại icon động dưới tên OPPO `ic_launcher_clock` / `ic_launcher_calender` (`fancy_icons/` + entry `allApps.xml` đặt trước).
- **MAML đúng chuẩn native:** `<Text text=>`, Unlocker rút gọn như lockstyle gốc của máy (`-#unlocker.move_y`), bỏ `fontFamily` MIUI khi port.
- **`IsGlobalTheme` theo module:** giữ nguyên giá trị của gói gốc; thiếu thì suy ra — có module app/hệ thống (`com.*`) mới là `1`, theme chỉ gồm wallpaper/khóa/icon là `0`.

## 2.2.0 — Theme Store về bản ROM, Shizuku bị chặn quyền, hết CDATA trong tên theme

- **Sửa Theme Store (bản 2.1.2) giờ xác minh rõ ràng hơn:** đọc `dumpsys package` để in `versionName`/`versionCode` và cho biết app đang chạy *bản cài đè trong `/data/app`* hay *bản gốc trên phân vùng ROM*; sau khi gỡ cập nhật thì kiểm tra lại `pm path`, bật lại bằng `pm install-existing` nếu ROM gỡ luôn app, xoá dữ liệu 2 lần, cấp `MANAGE_EXTERNAL_STORAGE`, rồi mở thử và đọc `logcat` xem còn hộp thoại *"unofficial source"* hay không.
- **`Áp dụng ngay` khi chỉ có Shizuku:** ColorOS chặn `am startservice` vào `ThemeApplyService` bằng quyền signature `oppo.permission.OPPO_COMPONENT_SAFE` (shell uid 2000 không có). App thử lại bằng root nếu có; nếu không thì tự chuyển sang mở file `.theme` **đã vá `themeInfo.xml`** bằng Theme Store (`ACTION_VIEW` qua FileProvider) để mày bấm Nhập/Áp dụng — không cần root, không mất bản vá.
- **Hết tên theme kiểu `<![CDATA[Aguskurniawan]]>`:** bỏ CDATA (`<![CDATA[..]]>` và `<![[CDATA[..]]>`) khi đọc `description.xml` của `.mtz`, sửa regex `<author>` để không ăn nhầm `<authors>`.
- Test: 21 unit test (thêm `ThemeStoreRepairTest` cho nhận diện bản cài đè / bản gốc và làm sạch CDATA).

## 2.1.2 — sửa / khôi phục Theme Store Global

- Thêm mục **Sửa Theme Store** dùng Root hoặc Shizuku.
- Tự dò đúng gói Theme Store OPPO/ColorOS đã cài.
- Nếu gói đó là ứng dụng hệ thống có bản cập nhật, gọi Package Manager để gỡ riêng bản cập nhật và quay về APK nằm trong ROM; sau đó xóa dữ liệu/cache của Theme Store ở user hiện tại.
- Nếu gói không phải ứng dụng hệ thống, chỉ xóa dữ liệu/cache của gói đó; không tự gỡ APK hoặc cài một bản không rõ nguồn.
- Có hộp xác nhận cảnh báo đăng xuất và xóa theme đã tải. Không đụng đến dữ liệu ứng dụng khác.
- Ghi log riêng cho trường hợp rollback không được xác nhận, không giả báo thành công.

## 2.1.1 — sửa luồng chuyển MTZ và áp dụng theme

- Nhận diện thành phần `icons` / `lockscreen` không phân biệt chữ hoa-thường, kể cả dạng thư mục hoặc file ZIP lồng.
- Chuyển icon MIUI theo cả hai kiểu `res/drawable-xxhdpi/<package>.png` và `fancy_icons/<package>/h.png`, tạo `allApps.xml` map package cho launcher ColorOS.
- Khi vá `themeInfo.xml`, danh sách `packageInfo` được dựng từ module thực sự có trong ZIP; bỏ khai báo module cũ không có dữ liệu, vẫn giữ module preview `picture` hợp lệ.
- Không xóa theme OPPO đã nhập trước đó khi nhập theme mới; giới hạn danh sách lưu gần nhất ở 20 theme.
- Khâu áp dụng kiểm tra exit code của `am startservice` và luôn khôi phục trạng thái `cached_apps_freezer` kể cả khi lệnh lỗi hoặc bị ngắt.
- CI chạy `testDebugUnitTest` trước khi build APK debug/release.

**Giới hạn:** MTZ không thể được chuyển thành bản sao 100% của theme Xiaomi trên ColorOS. Bản chuyển đổi chỉ áp dụng các tài nguyên có ánh xạ tương thích (wallpaper, icon package, lockscreen MAML có thể port, preview và metadata). MIUI SystemUI, status bar, launcher, widget, AOD và các tài nguyên phụ thuộc engine MIUI vẫn phải bỏ qua hoặc thiết kế lại riêng cho ColorOS; không được báo là đã chuyển nếu chỉ đóng gói lại.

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

### 2.2.0: Theme Store bị cài đè bản Trung Quốc + Shizuku bị ColorOS chặn

Hai chuyện thực tế trên máy đang dùng, đã xử lý trong 2.2.0:

**1. Theme Store bản CN cài đè lên ROM quốc tế.** Triệu chứng: mở Theme Store hiện hộp thoại *"This app was installed from an unofficial source. Please install it from the app store."* (Exit / Go) và mọi lệnh áp dụng theme bị từ chối. Factory reset hết lỗi vì `/data` bị xoá, bản cài đè trong `/data/app` mất, ColorOS quay về APK trên phân vùng ROM. Card **Sửa Theme Store** làm đúng như vậy nhưng không mất dữ liệu gì khác (`ThemeStoreRepair.kt`):

| Bước | Lệnh | Ý nghĩa |
|---|---|---|
| 1 | `am force-stop <pkg>` | tắt tiến trình đang lỗi |
| 2 | `cmd package uninstall-system-updates <pkg>` | gỡ riêng bản cập nhật trong `/data/app`, quay về APK của ROM |
| 3 | `pm install-existing --user <u> <pkg>` | bật lại bản gốc nếu ROM gỡ luôn app khi rollback |
| 4 | `pm clear --user <u> <pkg>` (2 lần) | xoá data + cache của riêng app, như lần đầu mở máy |
| 5 | `appops set <pkg> MANAGE_EXTERNAL_STORAGE allow` | để Theme Store đọc được file `.theme` trong Download |
| 6 | `monkey -p <pkg> -c LAUNCHER 1` + đọc `logcat` | mở thử và kiểm tra còn hộp thoại "unofficial source" / lỗi quyền không |

Log của bước này in rõ máy/ROM/vùng, `versionName`/`versionCode`, app đang là *bản cài đè trong `/data/app`* hay *bản gốc trên phân vùng ROM*, `pm path` sau khi rollback và có xác nhận hay không — không báo thành công khống. Nếu gói không phải app hệ thống (không có bản gốc trong ROM) thì chỉ xoá dữ liệu, không tự gỡ APK.

**2. `am startservice` bị chặn với Shizuku.** Lỗi thật lấy từ máy:

```
Starting service: Intent { cmp=com.heytap.themestore/com.nearme.themespace.services.ThemeApplyService }
  | Error: Requires permission oppo.permission.OPPO_COMPONENT_SAFE
```

`ThemeApplyService` được export kèm permission mức signature — shell uid 2000 (Shizuku) không có quyền này, chỉ uid 0 (root) mới gọi thẳng được. 2.2.0 vì vậy: thử lại bằng root nếu có; nếu vẫn bị từ chối thì **tự chuyển sang cách Theme Store tự nhập file** (`ACTION_VIEW` file `.theme` đã vá `themeInfo` qua FileProvider) và in hướng dẫn bấm Nhập/Áp dụng trong Theme Store — không cần root.

**3. Tên/tác giả theme `.mtz` hiện raw XML.** File `description.xml` của MIUI bọc chuỗi trong `<![CDATA[..]]>`, có bản còn hỏng thành `<![[CDATA[..]]>`; regex cũ lại khớp `<authors>` như thẻ `<author>` nên app hiển thị nguyên `<author locale="en_US">…`. `MiuiTheme.clean()` giờ bóc CDATA, bỏ thẻ lồng và giải mã `&amp;`/`&lt;`… trước khi hiển thị.

### 2.1.0 sửa gì để "Áp dụng ngay" chạy thật

Bản 2.0.0 tạo ra `.theme` nhưng ColorOS bỏ qua vì thiếu đúng mấy thứ engine theme kiểm tra. 2.1.0 làm lại toàn bộ đường gửi theme theo chuỗi lệnh đã được kiểm chứng trên ColorOS 16/17:

1. **Sửa `themeInfo.xml` ngay trước khi áp dụng** (`ThemePatch.kt`):
   - `EditorVersion` = `ro.oplus.theme.version` của máy đang chạy (lệch là Theme Store dừng với `ThemeOSVersion is diff`);
   - `IsGlobalTheme = 1`, `AutoGenerate = 0`, `VersionName`/`VersionCode`/`StandardVersion` đủ;
   - `UUID`/`PackageName` **mới mỗi lần áp dụng** (trùng UUID đang dùng thì ColorOS coi là "đã áp dụng" và không làm gì);
   - `<packageInfo>` dựng lại từ **đúng các entry có trong zip** (module `icons`/`lockscreen`/`wallpaper`/`picture`… kèm version `_003` nếu có) — `ThemeApplyService` chỉ giải nén module nào được khai báo, thiếu khai báo là icon bị bỏ qua và còn xoá icon đang dùng;
   - `<resolutionInfo>` thêm độ phân giải máy + `1920*1080`, `960*540` như theme thật.
2. **Gửi theme đúng đường của Theme Store** (`ThemeApply.kt`):
   - tìm `ThemeApplyService` thật trên máy bằng `dumpsys package` (không phụ thuộc package visibility);
   - đẩy file qua `/data/local/tmp` rồi `cp` sang `/sdcard/Download/PerfBoost/<tên>.theme`;
   - `appops set com.heytap.themestore MANAGE_EXTERNAL_STORAGE allow`;
   - tắt `cached_apps_freezer`, bật màn hình, `am force-stop` store rồi `am startservice -n <store>/<service> --es THEME_PATH <path>`;
   - chờ `applied_default_theme_package_name` = UUID mới (tối đa 240s), trong lúc chờ thì **đánh thức `:applyTheme` khỏi freezer của ColorOS** (`/sys/fs/cgroup/apps/uid_<uid>/cgroup.freeze = 0`, cần root);
   - nếu thất bại thì đọc `logcat` lọc đúng mấy tag của Theme Store (`ApplyColorThemeFromOS12`, `ThemeOSVersion`, `uxdesign`…) để biết lý do.
3. **Đặt nốt hình nền khóa**: đường OS12+ của ColorOS chỉ đẩy `oppo_default_wallpaper`, bỏ qua `oppo_default_keyguard_wallpaper`, nên sau khi áp dụng app đặt màn hình khóa bằng `WallpaperManager` (`FLAG_LOCK`) từ đúng ảnh keyguard của theme.
4. **Mở Theme Store**: lưu `.theme` vào `Download/PerfBoost/` rồi gửi `ACTION_VIEW` thẳng sang `com.heytap.themestore` (hoặc hộp thoại chọn app) — Theme Store 16/17 nhập file vào **我的 → 主题**, bấm **Áp dụng**. Đây là đường dùng khi không có Root/Shizuku.

### Chuyển theme Xiaomi `.mtz` sang `.theme` OPPO

Chọn file `.mtz` như bình thường: app vẫn tách phần dùng trực tiếp (hình nền, font, icon) như trước, **và** tự dựng thêm một theme OPPO để áp dụng bằng engine ColorOS:

| Thành phần MIUI | Thành phần OPPO được tạo |
|---|---|
| `wallpaper/default_wallpaper.*` | `wallpaper` → `res/drawable-xxhdpi-<W>x<H>/oppo_default_wallpaper.*` |
| `wallpaper/default_lock_wallpaper.*` | `wallpaper` → `res/drawable-xxhdpi-<W>x<H>/oppo_default_keyguard_wallpaper.*` |
| `icons` (zip, `res/drawable-xxhdpi/<pkg>.png`) | `icons`: giữ tên `<pkg>.png` + **`allApps.xml`** map tên file → package (launcher ColorOS đọc bảng này), bỏ file rác |
| `lockscreen` (`advance/manifest.xml` MAML) | `lockscreen/lockstyle`: MAML MIUI và ColorOS cùng họ cú pháp nên **giữ nguyên** nếu chỉ dùng thẻ chung (Var, Image, Text, DateTime, Group, Button, Triggers, animation…): sửa `src` của `<Wallpaper>`, thêm `displayDesktop`, thêm `<Unlocker>` nếu thiếu. Nếu script dùng thành phần MIUI (weather/steps `ContentProviderBinder`, `BinderCommand`, `config.xml`, version 2) thì dựng bản ColorOS: nền khóa của theme + **đồng hồ/ngày lấy đúng vị trí, cỡ, màu, format từ script MIUI** + `<Unlocker>` vuốt lên, kèm `advance/<tỉ lệ>/manifest.xml` cho mọi tỉ lệ |
| `preview/*` | `picture/res/drawable-xxhdpi-<W>x<H>/` + `drawable-xxhdpi/`: `preview_lock`, `preview_menu`, `preview_play`, `preview_third`, `thumbnail` (đúng 4 slot Theme Store hiển thị) |
| `description.xml` | `themeInfo.xml`: `IsGlobalTheme=1`, `EditorVersion` = `ro.oplus.theme.version`, UUID mới, `packageInfo` đủ module, `resolutionInfo` theo màn hình + chuẩn, `AutoGenerate=0` |

Không chuyển được (engine MIUI, không có tên resource tương ứng trên ColorOS): `com.android.systemui`, `com.miui.home`, `com.android.settings/contacts/mms`, `framework-miui-res`, widget `clock_*`, `aod`. App ghi rõ những phần bị bỏ qua trong log. Font vẫn dùng nút **Áp dụng font** ở card Theme Xiaomi (module root) — theme OPPO không khai báo module `fonts` vì định dạng font của ColorOS khác MIUI.

Sau khi chuyển, theme xuất hiện ở card **Theme OPPO** bên dưới: bấm **Áp dụng ngay** (Root/Shizuku) hoặc **Mở Theme Store** → Nhập → 我的 → 主题 → Áp dụng.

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
├── ThemeStoreRepair.kt # khôi phục Theme Store về trạng thái mới xóa sạch máy (gỡ bản cài ngoài/cập nhật + xóa data mọi user)
├── ThemePatch.kt    # sửa themeInfo.xml trước khi áp dụng: EditorVersion, UUID, packageInfo, resolution
├── ThemeApply.kt    # gửi .theme cho ThemeApplyService của Theme Store + chờ ColorOS áp dụng
├── Ios17.kt         # theme iOS 17: sinh hình nền, squircle icon, dựng .theme, renderer live wallpaper
├── Ios17PreviewActivity.kt # màn hình xem trước iOS 17 (Compose)
└── MainActivity.kt  # giao diện Jetpack Compose (Material 3, dark)
```

## Lưu ý

- Đây là app tweak hệ thống: đổi governor/khoá xung có thể làm máy nóng hơn hoặc tốn pin hơn. Dùng **Khôi phục** để về mặc định.
- Việc đặt `min_refresh_rate` cao có thể không giữ được trên một số ROM (ROM tự hạ Hz khi không chạm màn hình).
- Không có gì được gửi ra ngoài máy — app chỉ chạy lệnh shell cục bộ.
