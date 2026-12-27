# An Toàn Tuyệt Đối & Tuân Thủ Anti-Cheat

## 1. Cam Kết 0-Root & Sạch Anti-Cheat

`ViNext Tactile` chạy hoàn toàn trong không gian người dùng Android tiêu chuẩn:

- **0 Root / 0 Magisk / 0 Kernel module**
- **0 `ptrace`**, **0 `LD_PRELOAD`**, **0 `process_vm_readv`/`process_vm_writev`**, **0 đọc/ghi bộ nhớ tiến trình game**
- `TactileAccessibilityService` khai báo `android:canRetrieveWindowContent="false"` — tuyệt đối không đọc văn bản hay hình ảnh màn hình.
- Mọi kiểm tra tĩnh trong `Makefile` (`zero-alloc-check`) và `scripts/validate_repo.py` tự động chặn nếu có bất kỳ pattern bị cấm nào xuất hiện trong mã nguồn.

## 2. Cơ Chế Chống Liệt Cảm Ứng (Fail-Open Safety)

1. **Mạch `Watchdog 200ms`:** Nếu bộ lọc chặn liên tục các sự kiện trong `>= 200,000 µs` mà không cho sự kiện nào đi qua, mạch tự động chuyển sang trạng thái **`watchdog_open = 1`**, thực hiện rollback về snapshot sạch gần nhất và trả toàn bộ quyền chạm trực tiếp về Android.
2. **Bảo toàn sự kiện `UP`/`CANCEL`:** `vt_lif_fifo_eval` và bộ lọc lòng bàn tay/mồ hôi **không bao giờ** chặn `ACTION_UP` hoặc `ACTION_CANCEL` để tránh kẹt phím ảo trong game.
3. **Vùng thoát hiểm bất khả xâm phạm:** Thanh trạng thái trên cùng (`status_bar_height`) và thanh điều hướng dưới cùng (`navigation_bar_height`) luôn được trả thẳng (`VT_DECISION_BYPASS_SAFE_ZONE`) trước mọi lớp lọc.
4. **Phím cứng khẩn cấp (`Volume Up + Volume Down` giữ `1.5s`):** `TactileAccessibilityService.onKeyEvent()` theo dõi tổ hợp phím cứng; sau `1500 ms` sẽ bật cờ `emergency_bypass = 1` tắt toàn bộ bộ lọc cho tới khi người dùng bấm **Khôi phục an toàn** trong app. Hàm `onKeyEvent` luôn trả về `false` nên nút âm lượng vật lý vẫn hoạt động bình thường.

## 3. An Toàn Ký Phát Hành APK (JDK 17 PKCS12)

Lỗi phổ biến trên JDK 17+ là `KeytoolException: Get Key failed: Given final block not properly padded` khi `storePassword != keyPassword` trong keystore PKCS12. CI/CD xử lý triệt để:

- Kiểm chứng keystore cũ bằng cả `keytool -list` và `scripts/verify_keystore.java`.
- Nếu thiếu secret hoặc kiểm chứng thất bại, tự động sinh cặp khóa RSA 2048 mới định dạng `PKCS12` với **`KEY_PASSWORD="${KEYSTORE_PASSWORD}"`** (32 ký tự hex 128-bit entropy).
- Tự động đẩy cả 4 biến `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` lên GitHub Repository Secrets (khi có `GH_PAT`).

## 4. Quyền Android Tối Thiểu

| Quyền | Mục đích | Bắt buộc? |
|---|---|---|
| `SYSTEM_ALERT_WINDOW` | Nút xả tụ 1 chạm nổi & tia sáng quỹ đạo chạm | Tùy chọn |
| `BIND_ACCESSIBILITY_SERVICE` | Lắng nghe phím cứng khẩn cấp `Vol+ & Vol-` 1.5s | Khuyến nghị |
| `PACKAGE_USAGE_STATS` | Tự nhận diện game đang chạy tiền cảnh | Tùy chọn |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Ngăn Android kill ngầm khi AFK trong trận | Khuyến nghị |
| Shizuku (`UID 2000`, reflection) | Xả tụ phần cứng tấm nền `150ms–2.5s` không khóa máy | Tùy chọn |
