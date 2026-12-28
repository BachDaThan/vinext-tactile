# Kiến trúc ViNext Tactile v2.2.0 (ABI 2)

## 1. Ranh giới Split-Substrate

```text
Core com.vinext.tactile                    GuardPlugin com.vinext.tactile.plugin
  Android UI + foreground service            Accessibility gesture/key handling
  C11 engine + Wasm VM                         canRetrieveWindowContent=false
  ADPF + battery telemetry                     không INTERNET, không native .so
  KHÔNG BIND_ACCESSIBILITY_SERVICE             APK release <300000 B (CI gate)
          └──── SUBSTRATE_BRIDGE, protectionLevel=signature ────┘
```

Hai APK phải giữ cùng chứng thư ký. CI chỉ nạp khóa PKCS12 đã được cấu hình, xác minh `storePassword == keyPassword` bằng JDK 17; không thay khóa khi xác thực thất bại. Play Protect là hệ thống bên ngoài: ranh giới manifest được kiểm chứng không phải chứng nhận ứng dụng sẽ luôn được Google chấp thuận.

## 2. Luồng nhiệt/điện Android → JNI → C11

1. `ThermalTelemetry.read`: nhiệt pin từ sticky `ACTION_BATTERY_CHANGED`; `CURRENT_NOW` **luôn theo µA**, đổi sang mA bằng `/1000f`, xử lý sentinel `Int.MIN_VALUE`. Dòng toàn máy không chỉ đích danh được tiến trình tiêu thụ nền.
2. `ThermalHeadroomReader`: API >=30 gọi `PowerManager.getThermalHeadroom(30)`, khoảng gọi >=10s, bắt ngoại lệ/NaN, cache kết quả. Màn tắt không gọi ADPF.
3. `TactileOverlayService`: giải ngữ cảnh và hồ sơ điểm chạm, áp cấu hình cả lần DAILY_READING đầu tiên lẫn khi cài đặt thay đổi. `NativeTactileEngine.updateThermalSafe(..., headroom)` truyền dự báo hợp lệ xuống JNI.
4. `vt_pino_thermal`: mesh cố định 16 nút, proxy nhiệt dựa dòng điện, hệ số Q10/Arrhenius tương đối tính ở đường telemetry. Không có dữ liệu để hiệu chuẩn chính xác nhiệt IC hay thời gian làm nguội M51.
5. `vt_heat_hyst`: cấu hình từ `cfg.max_pointers`, không áp ngưỡng thấp lên OEM 10 điểm. Dự báo ADPF có cờ riêng, không thay đổi ngưỡng nhả của khóa nhiệt thực đo. Hết hạn sau 20s khi engine xử lý sự kiện nếu không còn mẫu mới.
6. `ThermalProtectionController`: cùng chính sách ngưỡng phía Android và fail-safe khi thiếu native; bảo vệ Java không được ghi thành kết quả C/JNI trong Robolectric.

| Hồ sơ | Preheat (hệ số dương ngay tại biên) | Engage | Release |
|---|---|---|---|
| 1..5 điểm | 35,8°C | >=36,2°C | <35,0°C |
| OEM 10 điểm | 37,0°C | >=38,5°C | <36,5°C |

Arrhenius theo yêu cầu là mô hình Q10 `2^((T-25)/10)` (1× ở 25°C, 2× ở 35°C, 4× ở 45°C), không phải phép đo SOH hay dự đoán tuổi thọ tuyệt đối. Từ 39°C, gate giới hạn nhắc ít nhất 180s, notifier yêu cầu một xung 35ms/amplitude 50; notification riêng silent, không thêm rung thứ hai, và phải qua kiểm tra quyền.

## 3. Zero-Shizuku và Auto-Eco

- **Tự động:** cả nhắn tin và `RANKED_GAME` chỉ gửi yêu cầu gesture Tầng 1 ở `(w-1,h/2)`, 0px/1ms, cooldown 18s. Không có đường gọi overlay 33ms từ hàm auto. Một broadcast gửi được không chứng minh Plugin đã được bật hay gesture hoàn tất.
- **Thủ công/AFK:** giữ luồng ba tầng, nhưng bỏ flash khi nhận diện game. Shizuku chỉ được dùng nếu người dùng đã cấp quyền.
- **Auto-Eco:** không sạc/ngoài game và `abs(currentMa)>450` thì gỡ ripple overlay, tắt drawing và hủy `Choreographer.FrameCallback`. Giữ trạng thái tới `<=350mA`; thoát ngay khi sạc/game hoặc dữ liệu không hợp lệ. Không sửa `rippleEnabled` trong preferences.
- Poll bình thường 2,5s; Eco/chưa nóng 10s; preheat/khóa/dự báo vẫn 2,5s; màn tắt 15s. Vì còn telemetry thưa và foreground service, không tuyên bố CPU tổng ứng dụng là 0% khi màn tắt.

## 4. C11 và Wasm

`vt_engine_t` chứa toàn bộ trạng thái chạm/nhiệt, **2536 B** trên GCC x86_64 tại lần đo bàn giao, compile-time assert `<=8192 B`. Verifier và Wasm slots nằm ngoài struct này; giới hạn 8 KB không phải tổng RAM tiến trình.

| Module | Vai trò được giữ |
|---|---|
| 1€ + VSync | Dead-band và dự đoán kẹp tới deadline frame |
| LIF/FIFO | Ring cố định, bảo vệ UP/CANCEL |
| Ghost-Mirror / DBSCAN | Nhận diện nhiễu theo sự kiện engine được cung cấp |
| MeZO | O(1) cập nhật beta/tau khi xả thủ công |
| Safety | Watchdog 200ms, vùng thoát, tổ hợp volume 1,5s |
| AFK | IMU/proximity, pickup request |
| HeatGuard / PINO | Ngưỡng hồ sơ, dự báo ADPF, Q10 telemetry |

Mọi `native/src/*.c` tiếp tục không gọi `malloc/free/mmap`; CI kiểm tra source lẫn undefined symbols ở object production, compile `-std=c11 -O3 -Wall -Wextra -Werror`. Đây không phải phát biểu toàn bộ ART/JNI/Kotlin không cấp phát.

```text
vinext_dsl/*.vn → compile_vn_wasm.py --rules-version 220 → Wasm 403 B
                                      ↓ existing SLH-DSA signer
                    VNM1 48 B + Wasm + VNVC/proof/signature = 17613 B
                                      ↓ byte/signature parity check
                    bundled assets → APK build → APK assets audit → release
```

Wasm 0 imports/0 libc, 3 exports, 9 chú thích `@require/@ensure`. Export xả tụ v220 nhận thêm `max_pts` (4 tham số); helper C và JNI được cập nhật đồng bộ. Chú thích hợp đồng không phải chứng minh hình thức: C VM, Node WebAssembly và các boundary/grid tests kiểm tra hành vi thực thi. VM vẫn có fuel 512, double buffering và reader refcounts; BS-9 sử dụng stop flag atomic C11 thay cho volatile data race.

## 5. Quan sát và kiểm thử

`TactileOverlayService.status` là snapshot bất biến trong tiến trình cho UI/kiểm thử: service running, số polls, profile, nhiệt pin, trạng thái bảo vệ, số **yêu cầu** Safe-Null và lần nhắc pin. Không phải ACK từ Plugin hay cam kết không bị OEM kill.

Bộ báo cáo XML từ chối `failure`, `error`, `skipped`, thiếu suite hoặc không có testcase. Báo cáo sandbox và GitHub Actions được tách ở [OMEGA_V2_2_0_AUDIT.md](OMEGA_V2_2_0_AUDIT.md).
