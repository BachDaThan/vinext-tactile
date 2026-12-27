# HardwareProfiler — Phân Loại Màn Hình & Mô Hình Vật Lý

## 1. Tự Động Nhận Diện Phần Cứng (API 26–36)

`HardwareProfiler.kt` thu thập:
- Phiên bản Android SDK (`26` Android 8.0 đến `36` Android 16).
- Độ phân giải vật lý (`WindowMetrics` trên Android 11+, `Display.getRealMetrics` trên Android 8–10).
- Tần số quét (`refreshHz`, clamp `[30, 240]`).
- Chiều cao `status_bar_height` & `navigation_bar_height` cho vùng thoát hiểm bất khả xâm phạm.
- Nhiệt độ pin (`EXTRA_TEMPERATURE`), dòng sạc/xả (`BATTERY_PROPERTY_CURRENT_NOW`), trạng thái sạc.
- Số điểm chạm thực tế qua bài test **`MultiTouchProbeActivity`** (ưu tiên kết quả đo trực tiếp hơn cờ `FEATURE_TOUCHSCREEN_MULTITOUCH_*`).

## 2. Hai Hồ Sơ Cấu Hình Chuẩn

| Thông số | Màn linh kiện (`<= 5` điểm chạm) | Màn zin (`10` điểm chạm / `120Hz`) |
|---|---|---|
| `fifo_capacity_b` | `320 B` | `1,024 B` |
| `dead_band_px` | `2.6 px` | `1.5 px` |
| `min_cutoff_hz` | `1.15 Hz` | `1.80 Hz` |
| `beta` | `0.012` | `0.020` |
| `prediction_ms` | `11.0 ms` | `6.5 ms` (`8.5 ms` nếu `<115Hz`) |
| `palm_major_px` | `82 px` | `96 px` |
| Chế độ đề xuất | **Cứu nguy & Quản trị FIFO** (bật full 7 kỹ thuật + nút xả tụ nổi) | **Pro-Gaming & Chống chạm nhầm** (ưu tiên độ trễ thấp, khử rung & chống mồ hôi) |

## 3. Mô Hình Digital Twin (Tầng 1 — `native/tests/test_digital_twin.c`)

Ba hồ sơ mô phỏng vật lý chạy trực tiếp trên CPU trong `< 1s`:

1. **`twin-5pt` (Màn linh kiện 5 điểm, FIFO 320 B, pin 40.5°C):** Kiểm chứng `real_blocked < 1%` và loại bỏ gói trùng lặp SPI `> 90%`.
2. **`twin-crack` (Màn nứt kính phát xung ảo 100 Hz):** Kiểm chứng `ghost_100hz_rejected > 80%` đồng thời bảo toàn thao tác vuốt thật ở khu vực khác (`real_blocked < 1%`).
3. **`twin-120hz` (Màn zin 120 Hz dính nước/mồ hôi):** Kiểm chứng chặn tiếp xúc lớn (lòng bàn tay/giọt nước) `100%` với `real_blocked < 1%`.

## 4. Cảm Biến Chống AFK (`vt_afk_guard.c`)

- Điều kiện vào trạng thái AFK: Điện thoại nằm phẳng trên bàn (`|az| > 8.6 m/s²`, `|ax|,|ay| < 2.2 m/s²`, phương sai gia tốc `< 0.06`, gyro `< 0.05 rad/s`) hoặc cảm biến tiệm cận bị che liên tục `>= 3s`.
- Hành động giữ game: Bật `FLAG_KEEP_SCREEN_ON`, giữ `PARTIAL_WAKE_LOCK` (timeout an toàn `30` phút) và `WifiLock` (`WIFI_MODE_FULL_LOW_LATENCY` trên Android 10+).
- Khi người dùng cầm máy lên (`gyro > 0.35 rad/s` hoặc `accel_var > 0.35`): Thoát AFK và kích hoạt ngay 1 nhịp xả tụ vi mô `150ms` (cooldown `10s` tránh xả lặp liên tục).
