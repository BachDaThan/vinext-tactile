# An toàn và giới hạn nền tảng v2.2.0

## Ranh giới ứng dụng

- Không root, không đọc/ghi bộ nhớ tiến trình khác, không sửa game, không syscall/hook bị cấm bởi kiểm tra tĩnh của repo.
- Core không khai báo `BIND_ACCESSIBILITY_SERVICE`. GuardPlugin giữ `canRetrieveWindowContent=false`, không INTERNET, không native `.so`; CI kiểm tra APK release dưới 300.000 B.
- `SUBSTRATE_BRIDGE` bắt buộc `protectionLevel=signature`; hai APK phải giữ cùng chứng thư. PKCS12 JDK17 yêu cầu mật khẩu store và key giống nhau. Cấu hình sai làm build/release thất bại, không tự xoay khóa.
- Các ranh giới trên không phải chứng nhận Google Play Protect hay bảo đảm mọi hệ anti-cheat chấp nhận. Người dùng vẫn phải tuân thủ quy định của game/nền tảng.

## Fail-open trong engine

- Watchdog chặn liên tục 200ms mở đường đi qua; phím Vol+/Vol− giữ 1,5s là lối thoát của Plugin/native.
- Vùng status/navigation luôn đi qua không chỉnh sửa. UP/CANCEL không bị bộ lọc palm/LIF giữ lại.
- SCREEN_OFF dừng touch path/ripple/VSync và IMU AFK; service vẫn có telemetry thưa 15s, không tuyên bố CPU toàn ứng dụng tuyệt đối bằng 0.
- ADPF lỗi/NaN không được xem như nhiệt cao; dự báo hết hạn không giữ khóa nhiệt giả. HeatGuard chỉ nhả dưới ngưỡng tương ứng hồ sơ.

## Hiển thị và cảnh báo

Tự xả nhiệt chỉ Tầng 1 Safe-Null 1ms, cooldown 18s; không có overlay đảo cực 33ms trong đường auto kể cả nhắn tin. Xả thủ công/AFK vẫn bảo toàn các tầng cũ, với chặn flash khi nhận diện game. Không thể đảm bảo một gesture tại cạnh màn hình hoàn toàn vô tác động cho mọi ứng dụng: Android có thể hủy các gesture đang diễn ra.

Từ 39°C chỉ yêu cầu một xung rung nhẹ, nhắc cách nhau ít nhất 3 phút; notification riêng silent và tôn trọng quyền. Q10/Arrhenius là ước lượng tương đối, không thay thế hệ bảo vệ pin/nhiệt do Android/OEM quản lý. Gợi ý 32–34°C là mục tiêu nghỉ nguội, không phải nhiệt độ mà phần mềm có thể bảo đảm đạt được.

## OTA và assets

Dùng định dạng VNM1/VNVC và triển khai SLH-DSA sẵn có, không thay thuật toán mật mã. Kiểm thử chức năng kiểm payload/signature hợp lệ và từ chối dữ liệu đã sửa; không tuyên bố đã có chứng nhận độc lập cho triển khai. Module v220 có 0 imports và fuel guard 512.

Assets được ký và commit cùng public key; seed tạo bộ assets không được lưu trong repository hay báo cáo. Pipeline kiểm byte DSL biên dịch lại và xác minh chữ ký trước build, rồi so assets trong APK với capsule phát hành. Khóa ký Android production phải do người bảo trì lưu trữ/bảo vệ ổn định. Public key hoặc chứng thư tải cùng artifact không tự tạo ra nguồn tin cậy độc lập với kênh phát hành GitHub; không nên xem checksum/public key công bố cùng tệp là sự thay thế cho quản trị khóa tin cậy.

## Phạm vi kiểm chứng

C11 mô phỏng không phải bản sao điện vật lý được hiệu chuẩn. Robolectric mô phỏng Android HAL chứ không chạy lõi C qua ART. KVM chạy Android/JNI/OS input thật nhưng không đo được độ nóng/tụ điện/vibrator vật lý của M51. Service sống trong kịch bản không có nghĩa không bao giờ bị OEM kill. Kết quả chưa chạy hoặc skipped không được tính pass.
