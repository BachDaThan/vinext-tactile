# Hardware Profiler & hồ sơ thiết bị v2.2.0

`HardwareProfiler.kt` dùng `DisplayManager`/window metrics, tương thích Application/Service context API 26–36. `ThermalTelemetry` đọc pin, dòng điện theo chuẩn µA và xử lý giá trị không hỗ trợ.

| Thông số | Màn ≤5 điểm | OEM 10 điểm / 120Hz |
|---|---|---|
| FIFO ước lượng | 320 B | 1024 B |
| Dead-band mặc định | 2,6 px | 1,5 px |
| Beta / tau | 0,012 / 15ms | 0,020 / 15ms |
| Preheat | **35,8°C** | **37,0°C** |
| HeatGuard engage | **36,2°C** | **38,5°C** |
| HeatGuard release | **<35,0°C** | **<36,5°C** |
| Auto Safe-Null | 1ms, cooldown 18s, không flash | Cùng chính sách |
| ADPF API30+ | >=0,75 đón đầu, forecast 30s | Cùng chính sách |
| Auto-Eco | >450mA khi không sạc/ngoài game | Cùng chính sách |

Số điểm từ Android feature flags chỉ là suy luận. Multi-Touch Probe cho phép lưu số điểm quan sát được; không thể chứng minh đó là giới hạn vật lý bằng một lần đặt thiếu ngón tay. Service áp lại cấu hình native khi số điểm đã lưu thay đổi.

Galaxy M51 Android 12, pin 7.000mAh, màn thay thế 5 điểm/FIFO 320 B là cấu hình và số liệu người yêu cầu cung cấp. Không có phép đo nhiệt vật lý trên M51 trong sandbox; capacity 7.000mAh không được biến thành lời hứa thời gian làm nguội/tuổi thọ pin. Dòng điện đo là tổng dòng thiết bị, không khẳng định một ứng dụng nền cụ thể gây hao pin.

Hiệu ứng tia sáng không phải điều kiện để bộ lọc C11 chạy trên các sự kiện được đưa vào nó. Auto-Eco gỡ view, hủy callback VSync và giữ nguyên preference để khôi phục sau đó. Overlay không chạm không thể tự quan sát/chặn touch của game khác.
