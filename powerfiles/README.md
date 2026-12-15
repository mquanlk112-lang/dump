# PowerFiles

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
