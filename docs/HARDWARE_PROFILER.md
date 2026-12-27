# Hardware Profiler & Hồ sơ thiết bị (v2.0.0)

`HardwareProfiler.kt` sử dụng `DisplayManager.getDisplay(Display.DEFAULT_DISPLAY)` (tương thích API 26–36, an toàn với Application/Service context trên API 30+) kết hợp kiểm tra `BATTERY_PROPERTY_CURRENT_NOW` chống tràn `Int.MIN_VALUE`.

## Hai hồ sơ tự động nhận diện

| Thông số | Màn hình linh kiện (`≤ 5` điểm chạm) | Màn hình zin Pro-Gaming (`10` điểm / `120Hz`) |
|---|---|---|
| `dead_band_px` | Rộng hơn để triệt nhiễu tĩnh điện | Nhỏ tối ưu phản xạ vi mô |
| `VSync Extrapolation` | Bật (kẹp theo `Choreographer`) | Bật (theo chu kỳ `8.33ms` @ `120Hz`) |
| `Ghost-Mirror Disentangler` | Bật mặc định | Tùy chọn |
| `MeZO O(1) Tuner` | Bật (`β=0.012`, `τ=15.0ms`) | Bật (`β`, `τ` thích nghi) |
| `HeatGuard Hysteresis` | `38.5°C` bật / `36.5°C` nhả | `38.5°C` bật / `36.5°C` nhả |
| `Floating Discharge Button` | Bật (tự mờ sau 3s) | Tắt mặc định (có Quick Settings Tile) |

Người dùng có thể đo chính xác số điểm chạm phần cứng qua **Multi-Touch Probe** hoặc nhấn **Áp dụng gói đề xuất 1 chạm** trên Bảng điều khiển.
