# Kiểm toán nâng cấp ViNext Tactile v2.2.0

## Quyết định trước khi triển khai (2026-12-28)

Phạm vi: giữ Split-Substrate, MIT, Zero-Shizuku mặc định; không thay thuật toán mật mã. Dữ liệu M51/7.000 mAh/FIFO 320 B là đầu vào do người yêu cầu cung cấp, không phải phép đo điện thoại thực hiện trong sandbox.

### Đối chiếu thuật toán — bốn góc nhìn Red Queen

| Module / phương án | The Ascetics (CPU/RAM) | The Expansionists (nhiệt/pin) | The Wardens (cảm ứng/hiển thị) | The Synthesists / quyết định |
|---|---|---|---|---|
| Nhiệt A: một ngưỡng 38,5°C cho mọi màn | Nhẹ nhất, O(1) | Muộn đối với màn 5 điểm | Không bảo vệ được tình huống 36°C | Loại |
| Nhiệt B: một ngưỡng thấp 36,2°C cho mọi màn | O(1) | Nhạy nhưng dư thừa với OEM | Dễ khóa quá mức, thiếu trễ nhả | Loại |
| Nhiệt C: ngưỡng theo số điểm + ramp + Schmitt latch | O(1), bộ nhớ cố định | 5 điểm: 35,8/36,2/<35,0°C; OEM: 37,0/38,5/<36,5°C | Nhả có trễ, không chặn UP/CANCEL, cooldown 18s | **Chọn C**; ramp có hệ số dương ngay tại mốc bắt đầu |
| Dự báo A: chỉ nhiệt pin tức thời | Không IPC ADPF | Không có dự báo hệ thống | Fallback đơn giản | Giữ làm fallback, không làm phương án duy nhất |
| Dự báo B: gọi ADPF mỗi khung hình / mỗi 2,5s | Tốn IPC, vi phạm nhịp khuyến nghị API | Có thể chỉ nhận NaN do gọi quá nhanh | Dữ liệu dao động làm bảo vệ bất ổn | Loại |
| Dự báo C: getThermalHeadroom(30), cách >=10s + kiểm tra finite + hết hạn | O(1), một cache | >=0,75 báo nguy cơ nhiệt sớm; không giả là độ dốc °C/s | Tách cờ dự báo khỏi khóa nhiệt thực đo; không dùng NaN làm nhiệt cao | **Chọn C**; C11 cũng có thời hạn dự báo |
| Lão hóa A: ngưỡng cố định, không mô hình | Nhẹ nhất | Không diễn tả tác động nhiệt | Cảnh báo có thể spam | Loại |
| Lão hóa B: tích phân điện hóa/ML nhiều tham số | Nặng, cần hiệu chuẩn cell | Không đủ dữ liệu M51 để xác nhận | Tốn tài nguyên nền | Loại |
| Lão hóa C: Q10/Arrhenius tương đối 2^((T-25)/10) ở đường telemetry | O(1), exp2 chỉ ở đường lạnh | Dễ kiểm chứng; không tuyên bố đo SOH/tuổi thọ thực | Một nhịp rung, giới hạn nhắc 3 phút, notification theo quyền | **Chọn C** |
| Drain A: ngưỡng đơn 450mA, bật/tắt ngay | O(1) | Phản ứng nhanh | Nhấp nháy trạng thái gần biên | Loại |
| Drain B: cửa sổ thống kê/EMA dài + tự kill app khác | Thêm trạng thái | Trễ và thiếu quyền Android | Không được tự đóng app người dùng | Loại |
| Drain C: >450mA bật, <=350mA nhả; bỏ qua sạc/game; dòng theo chuẩn µA | O(1), một bit | Gỡ overlay/VSync, poll 10s khi chưa nóng | Giữ nguyên tùy chọn người dùng, phục hồi khi thoát Eco; nóng vẫn poll 2,5s | **Chọn C**; chỉ gợi ý, không kill tiến trình |
| Release A: build APK rồi thay assets | Nhanh nhưng sai thứ tự | Không liên quan | APK và OTA khác nội dung | Loại |
| Release B: tự sinh khóa PKCS12 mới khi cấu hình sai | Có vẻ tiện | Không liên quan | Mất đường nâng cấp và khóa IPC chữ ký | Loại |
| Release C: xác minh assets đã ký, so byte DSL biên dịch lại, build rồi kiểm APK; khóa PKCS12 ổn định, fail-closed | Chi phí nằm ở CI | Không ảnh hưởng hot path | Giữ chuỗi nâng cấp và Core/Plugin cùng chứng thư | **Chọn C**; publish chỉ sau cả 3 tầng thành công, không tính skipped là pass |

## Baseline đã chạy trong sandbox trước khi sửa

`make validate && make test` chạy thành công ngày 2026-12-28 với GCC/Linux x86_64. `sizeof(vt_engine_t)=2512 B`, 200.000 events trung bình 149,7 ns/event, Wasm 100.000 calls trung bình 234,0 ns/call. Đây là số đo sandbox, không phải Android/M51.

JDK, Gradle, Android SDK, adb và KVM emulator không có sẵn lúc khảo sát. Kết quả Android sau nâng cấp sẽ được ghi riêng; không suy diễn từ cấu hình workflow thành kết quả đã chạy.

## Giới hạn của các cơ chế được giữ lại

- Một yêu cầu Safe-Null là một gesture Android qua Plugin, không phải API xả điện tụ vật lý được Android bảo đảm. Không thể xác nhận hiệu quả làm nguội hay khôi phục phần cứng từ C11/Robolectric.
- `getThermalHeadroom(30)` là dự báo tỷ lệ nhiệt chuẩn hóa của Android, không phải phép đo trực tiếp tốc độ tăng nhiệt hoặc bảo đảm còn đúng 30 giây trước throttling.
- Overlay `FLAG_NOT_TOUCHABLE` không thể lọc lại luồng cảm ứng của ứng dụng khác trên Android không root. Bài test C/JNI kiểm chứng thuật toán trên sự kiện được đưa vào engine, không chứng minh can thiệp toàn cục vào game khác.
- Không có kiểm thử hữu hạn nào bảo đảm dịch vụ không bao giờ bị OEM kill. Kiểm thử KVM chỉ kiểm tra sống sót trong khoảng kịch bản chạy.
- C11 Digital Twin là mô phỏng xác định của cấu hình 5 điểm/FIFO 320 B, không phải bản sao điện/điện hóa đã hiệu chuẩn đầy đủ của Galaxy M51.
