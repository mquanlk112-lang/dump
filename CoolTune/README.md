# CoolTune

App Android để chạy mát máy. Tự chọn đường chạy lệnh:

| Chế độ | Chỉnh được |
|---|---|
| Root (Magisk / KernelSU) | CPU, GPU, Hz, độ phân giải |
| Shizuku chạy bằng root | CPU, GPU, Hz, độ phân giải |
| Shizuku qua ADB (không root) | Hz, độ phân giải. CPU/GPU thì không, vì quyền shell không ghi được sysfs |

- Cap tần số tối đa CPU (từng cụm `policy*`) theo % của max phần cứng
- Cap tần số tối đa GPU (Adreno `kgsl` hoặc devfreq Mali/khác)
- Khoá tần số quét 60/90/120 Hz (`peak_refresh_rate` / `min_refresh_rate`)
- Hạ độ phân giải 90/80/70% (`wm size` + `wm density` cùng tỉ lệ)
- Preset Mát / Cân bằng / Khôi phục, tuỳ chọn tự áp lại khi bật máy (chỉ ăn khi có root, vì Shizuku không tự chạy sau reboot)
- Sau khi ghi sẽ **đọc lại** để báo mục nào bị kernel khoá hoặc thermal đè
- Có **log**: tên máy, từng lệnh đã chạy, kết quả, từng mục kiểm tra OK/SAI, và Hz thật đọc từ `dumpsys`. Nút **Copy log** để dán gửi khi cần chẩn đoán

## Dùng với Shizuku

1. Cài và bật Shizuku (Wireless debugging hoặc root).
2. Mở CoolTune, bấm **Cấp quyền Shizuku**, đồng ý hộp thoại.
3. Bấm **Làm mới thông số**: dòng "Chế độ" sẽ cho biết đang chạy kiểu nào.

## Build bằng GitHub Actions

Workflow `cooltune-build.yml` build `assembleDebug`, upload artifact và đẩy `CoolTune.apk` lên nhánh `cooltune-apk`.

## Lưu ý

- Kernel nhiều hãng khoá node cpufreq/gpu hoặc thermal tự ghi đè, app sẽ báo ⚠ khi vậy.
- Hz: một số hãng (Samsung, Xiaomi...) dùng setting riêng nên `peak_refresh_rate` có thể không ăn.
- Hạ độ phân giải quá thấp làm giao diện khó dùng: nút **Khôi phục** đưa mọi thứ về gốc.
- Không đụng tới thermal của hãng, đừng tắt nó đi.
