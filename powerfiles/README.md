# PowerFiles

> dev tele: **toibivosinh**

Quản lý file + nén/giải nén kiểu ZArchiver, nhưng leo thang quyền qua **Shizuku (uid 2000)** hoặc **Root (uid 0)** để đọc/ghi những chỗ app thường và ZArchiver không vào được.

## 3 tầng quyền

| Tầng | UID | Làm được gì |
|---|---|---|
| App | uid của app | `/sdcard` khi đã bật All files access, bộ nhớ app |
| **Shizuku** | 2000 (shell) | `sh -c` không cần root: đọc/ghi `/sdcard/Android/data`, `/data/local/tmp`, đọc APK trong `/data/app` (qua `pm path`), chạy `pm/am/cmd`, `ls` các thư mục shell được phép, giải nén thẳng vào thư mục chỉ shell ghi được |
| **Root** | 0 (`su`) | tất cả ở trên + `/data/data/<app>`, `/data/system`, `/system`, `chown`, `chmod` mọi file, sao lưu data app, mount… |

Bật Shizuku: cài app Shizuku → khởi động bằng Wireless Debugging hoặc Root → mở PowerFiles → bấm chip quyền góc phải → **Cấp quyền Shizuku**.
Có `su` (Magisk/KernelSU/APatch) thì app tự dùng uid 0 (tắt được bằng công tắc **Ưu tiên Root khi có**).

Màn **Quyền hệ thống** còn có bảng test thật (`/sdcard`, `/sdcard/Android/data`, `/data/local/tmp`, `/data/app`, `/data/data`, `/data/system`, `/system`) — hiện ✔/✘ đúng theo máy, không đoán.

## Xem /data bằng Shizuku — cái gì được, cái gì không

`/data` là `771 system:system` nên shell uid 2000 chỉ có quyền đi qua (`x`), không có `r` → `ls /data` bị từ chối. App không báo lỗi trắng mà dựng **danh sách tổng hợp**:

| Đường dẫn | Cách lấy | Vào được bằng Shizuku? |
|---|---|---|
| `/data` | danh sách con AOSP/OEM, `ls -ld` từng mục | `local`, `local/tmp` ✔; `system`, `misc`… 🔒 |
| `/data/app` | `pm list packages -f` → thư mục `~~hash==` thật | ✔ đọc được APK bên trong |
| `/data/data`, `/data/user/0` | `pm list packages -U` (có uid) → từng app | 🔒 (trừ khi có Root uid 0) |
| `/data/user` | `am get-current-user` | 🔒 |

Mục không đọc được hiện **🔒 kèm "cần Root"**; bấm vào có hộp thoại giải thích uid hiện tại + quyền file + 2 cách mở: cấp `su` cho app, hoặc khởi động lại Shizuku bằng Root (`Start via root`) — khi đó `Shizuku.getUid()` trả 0, app tự nhận là **ROOT (Shizuku) · uid 0** và đọc được `/data/data`.

Màn **Quyền hệ thống** có thêm thẻ **Chẩn đoán**: app uid, Shizuku uid + SELinux context, `su` có/không, `id`, `getenforce`, lỗi thật của `ls /data/data`. Gửi nguyên thẻ này là biết ngay vì sao bị chặn.

Lưu ý: không có cách nào đọc `/data/data` của app khác chỉ với shell uid 2000 — đó là biên SELinux/DAC của Android, không phải app thiếu quyền.

## Tính năng

- **Duyệt file**: đường dẫn đầy đủ, kích thước, quyền octal, chủ (uid → tên), ngày sửa; sắp xếp thư mục trước; nhập đường dẫn trực tiếp (kể cả `/data/local/tmp`, `/data/data/...`).
- **Thao tác**: chép / chuyển (có bộ nhớ tạm + Dán), xoá, đổi tên, tạo thư mục, xem trước text/ảnh, thuộc tính đầy đủ.
- **Quyền file**: `chmod` (kể cả `-R`), `chown chủ:nhóm` khi có root.
- **Nén / giải nén**: `zip`, `tar`, `tar.gz`/`tgz`, `gz`; xem bên trong file nén (kể cả `.apk`, `.mtz`, `.theme`), giải nén tất cả hoặc từng mục, chọn đích tuỳ ý. File nén trong thư mục bảo vệ được stream ra cache để đọc; giải nén vào thư mục bảo vệ được giải nén tạm rồi `cp -a` qua shell.
- **Chống zip-slip**: entry `../` hoặc đường dẫn tuyệt đối bị từ chối, không ghi ra ngoài thư mục đích.
- **Terminal**: chạy lệnh bằng Shizuku hoặc Root, có nút lệnh nhanh (`id`, `ls -la /data/data`, `ls -la /data/local/tmp`, `df -h`).
- **Sao lưu app**: danh sách app đã cài (qua `pm list packages -3`), lưu APK ra `/sdcard/Download/PowerFiles`; sao lưu data (`tar -czf … -C /data/data <pkg>`) cần Root.

## Cấu trúc mã

| File | Việc |
|---|---|
| `Shell.kt` | 3 tầng thực thi: `su` / Shizuku `newProcess` / local; stream stdin/stdout nhị phân (`execToFile`, `execFromFile`, `execBytes`) |
| `Fs.kt` | `ls -lan` parser (quyền, uid, size, symlink), đọc/ghi/xoá/chép/move/chmod/chown qua shell khi app không có quyền |
| `Archive.kt` | zip/tar/tar.gz/gz đọc + ghi, tar ustar/GNU longname/pax, chống zip-slip |
| `AppBackup.kt` | liệt kê app, sao lưu APK/data |
| `MainActivity.kt` | UI Compose: browser, archive viewer, quyền, terminal, sao lưu |

## Test

`./gradlew testDebugUnitTest` — 14 test: zip/tar.gz round-trip, tên dài, .gz đơn, nhận dạng bằng magic, zip-slip/tar-slip bị chặn, parser `ls -lan`, quy đổi quyền octal. Đã thử thêm trên file thật: `OneUI.theme` (OPPO, 97 entry) và `SVF.mtz` (Xiaomi, 78MB) đều list + giải nén đúng.
