# Kiến Trúc Hệ Thống — ViNext Tactile (Prime Timeline)

Tài liệu này mô tả thiết kế dung hợp của `ViNext Tactile` sau khi sáp nhập 4 hướng thiết kế song song (`Worldline 1–4`) và phản biện giữa 4 phe phái (`Ascetics`, `Expansionists`, `Wardens`, `Synthesists`).

## 1. Bảng Đối Chiếu Thuật Toán Theo Module

| Module | Phương án A (Tối giản) | Phương án B (Mở rộng) | Phương án C (Phòng thủ) | Lựa chọn Prime Timeline |
|---|---|---|---|---|
| **Khử rung & Dự đoán** | EMA cố định (rất nhẹ nhưng trễ pha khi vẩy chiêu) | Kalman 2D mở rộng (mượt nhưng tốn ma trận & `sqrt/div`) | Dead-band tĩnh cứng (dễ gãy khi kéo chậm) | **1€ Filter + Dead-Band thích ứng + Extrapolation tuyến tính có chặn biên** (kết hợp Jetpack `MotionEventPredictor`) |
| **Quản trị bão chạm & FIFO** | Cooldown ms cố định (chặn nhầm combo nhanh) | Queue FIFO động (dùng `malloc`, vi phạm zero-alloc) | Hard cap 10 tap/s (lag game FPS/MOBA) | **LIF Time-Surface (`tau = 15ms`) + Ring Buffer tĩnh `32` phần tử + ngưỡng bảo toàn `UP/CANCEL`** |
| **Dự báo nhiệt IC màn hình** | Ngưỡng pin tĩnh `>= 40°C` (phản ứng trễ) | Mô hình 3D FEM (quá nặng cho CPU điện thoại) | Bỏ qua nhiệt độ khi sạc | **PINO 1D Heat PDE `16` nút (CFL `r = 0.42`) có Joule heating từ `CURRENT_NOW`** |
| **Vùng nhiễu điểm chạm ảo** | Bỏ qua vùng mép cố định (chặn nhầm nút kỹ năng) | K-Means/CNN nổi (tốn RAM & cần tập huấn luyện) | Blacklist vĩnh viễn (không hồi phục khi lau khô màn) | **DBSCAN tĩnh lưới `8×8` có suy giảm theo thời gian + 1.58-bit ternary gain** |
| **Xả tụ màn hình** | Khóa màn hình hệ thống (rớt mạng game, hiện màn khóa) | Yêu cầu Root trực tiếp (vi phạm Anti-Cheat/UX) | Không hỗ trợ xả tụ | **Nút nổi 1 chạm + State Rollback mềm + Tùy chọn Shizuku UID 2000 Binder (không khóa máy)** |

## 2. Ngân Sách Bộ Nhớ Tĩnh (`<= 8 KB` L1 Cache)

Cấu trúc `vt_engine_t` được kiểm tra cứng bằng `_Static_assert(sizeof(vt_engine_t) <= 8192)`:

- Kích thước đo thực tế trên `x86_64` (`gcc -std=c11 -O3`): **`2,064 bytes`** (~25.2% ngân sách).
- `0` lời gọi `malloc`, `calloc`, `realloc`, `free`, `aligned_alloc`, `mmap`.
- Biên dịch C++ JNI với `-fno-exceptions -fno-rtti -DANDROID_STL=none` và căn chỉnh trang nhớ **`16 KB`** (`-Wl,-z,max-page-size=16384`).

## 3. Luồng Dữ Liệu

```text
MotionEvent / Sensor / BatteryManager
        │
        ▼
NativeTactileEngine.kt  (tái sử dụng FloatArray[8] — 0 GC trên đường nóng)
        │  JNI single gate (jni_bridge.cpp)
        ▼
vt_engine_process_touch()  [C11 · 2,064 B · ~108 ns/event]
   ├─ 0. SCREEN_OFF Zero-Drain early return
   ├─ 1. Emergency Chord Bypass (VolUp + VolDown 1.5s)
   ├─ 2. NaN / Inf / Bogus Action sanitization
   ├─ 3. Inviolable Escape Zone (Status Bar & Nav Bar)
   ├─ 4. PINO 1D Heat PDE tick
   ├─ 5. Watchdog 200ms Fail-Open check
   ├─ 6. Palm / Wet / Raindrop rejection (bảo toàn UP/CANCEL)
   ├─ 7. LIF Time-Surface + FIFO Governor + DBSCAN hotspot check
   ├─ 8. Snapshot Rollback tự động khi bão lỗi >= 12 gói liên tiếp
   └─ 9. 1€ Adaptive Filter + Zero-Lag Velocity Extrapolation
```

## 4. Hợp Nhất 4 Phe Phái (Red Queen Distillation)

- **The Ascetics (Tối giản):** Ép lõi C11 xuống `2,064 B`, loại bỏ hoàn toàn STL và cấp phát động.
- **The Expansionists (Bành trướng):** Bổ sung PINO 1D PDE, DBSCAN `8×8`, lượng tử 1.58-bit và dự đoán vận tốc.
- **The Wardens (Pháo đài):** Áp đặt Watchdog `200ms`, bảo toàn `UP/CANCEL`, kiểm chứng PKCS12 JDK 17 (`verify_keystore.java`), và bộ test đối kháng NaN/Inf/reversed-timestamp.
- **The Synthesists (Cộng sinh):** Hợp nhất thành giao diện Material 3 DayNight 2 tab rõ ràng, cấu hình tự động theo phần cứng thực.
