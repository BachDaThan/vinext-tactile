# HardwareProfiler — hai consumer độc lập (v2.3.1)

## Tactile

Main/Dashboard/Tuning và probe đa điểm gốc được phục hồi từ v2.2.0. `HardwareProfiler.scan()` đọc battery/display/feature flags và override pointer count đã lưu để đề xuất profile, không đo điện dung vật lý.

- Profile ≤5 điểm: FIFO **ước tính**320B, HeatGuard preheat35.8°C/engage36.2°C/release<35°C.
- Profile OEM: FIFO **ước tính**1024B, preheat37°C/engage38.5°C/release<36.5°C.
- Feature flags không chứng minh giới hạn pointer vật lý. Probe chỉ lưu sau ít nhất một touch quan sát được; peak phụ thuộc số ngón người dùng đã thử. Không gọi đó là tự động xác minh panel replacement/OEM.
- Save probe khởi tạo lại engine và áp dụng lại master/features, không tự bật lựa chọn đã tắt.
- Tactile đã bật dùng service/controller/ADPF/Auto-Eco/cảnh báo nhiệt theo baseline. Native/JNI/DSL/assets không đổi; phần này không bị Gate thay thế hoặc chặn.

## VPN launcher

`VpnLauncherActivity.onResume()` chỉ lấy snapshot local: phần trăm pin từ sticky BATTERY_CHANGED, nhiệt độ pin, current µA→mA, charging, kích thước/tần số màn hình và SDK. Không đăng ký subscription hoặc timer/poller.

`ViNextTactileApp.onCreate` không scan/init native. Direct VPN entry gọi HardwareProfiler nhưng chỉ dùng hằng profile/helper local, không `initializeTactile`, service, overlay, AFK hoặc permission prompt. Saved master=true không làm card kích hoạt Tactile. Nếu người dùng đã chạy Tactile trước đó, card không tự tắt nó.

Battery current là toàn thiết bị, không quy drain cho một app. Unsupported values được reader bound/fallback; không bảo đảm mọi OEM có sensor/ADPF tương ứng hoặc đo đúng tuyệt đối.

## Kiểm chứng tách biệt

KVM API31/35 được định nghĩa thành hai pha:

1. **VPN không grants/Plugin:** kiểm card36.4°C + replay39.2°C từ BatteryManager thật trong emulator; assert không Tactile init/service.
2. **Tactile được bật:** giữ năm instrumented tests gốc, warning-service replay39.2°C, native touch/watchdog/chord/ADPF và host OS-input/foreground/same-PID checks.

`adb emu sensor` không phải BatteryManager; host inject riêng qua `dumpsys battery`. Đây là dữ liệu OS test fixture, không phải phép đo Galaxy M51 thật. Các pha tích hợp chưa chạy chỉ vì script/inventory đã được cập nhật; xem [integration record](TACTILE_GATE_INTEGRATION.md).

Không có kết quả vật lý M51/One UI12/replacement5-point, cải thiện pin/nhiệt, repair touchscreen hoặc giới hạn FIFO mới được suy diễn từ profile hay benchmark host.
