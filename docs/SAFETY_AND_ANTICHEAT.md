# An toàn, quyền và giới hạn — v2.3.1

## Hai cơ chế, hai lựa chọn của người dùng

Tactile gốc được phục hồi: Dashboard/Tuning, probe, native/thermal/Auto-Eco, AFK, foreground service, overlay, tile/emergency và optional GuardPlugin. VPN Gate là kiểm tra trước khi mở App/Web, không phải cổng bắt buộc của Tactile.

Core khai báo quyền cho **toàn APK/UID**: INTERNET/NETWORK_STATE, overlay, foreground/specialUse, thông báo, Wake/Wi-Fi/vibration, Usage Access và battery-exemption request, cùng signature bridge. Gate-only không xin/cần cấp những quyền đặc biệt đó. Application.onCreate chỉ mở preferences; direct VPN launcher/Gate không khởi tạo native hay start/bind Tactile, kể cả master đã lưu=true. Gate không tự tắt Tactile đã được người dùng chạy trước đó.

Cài mới master=false. Bật Tactile trong UI là opt-in; giữ lựa chọn đã lưu khi nâng cấp. Thao tác tắt/STOP không start service mới. Không tự cấp appops/Accessibility/notification/battery exemption hoặc dùng thủ thuật vượt chính sách nền Android.

## Input, Plugin và phần cứng

- Core không có AccessibilityService, không QUERY_ALL_PACKAGES. Package picker chỉ query LAUNCHER/generic HTTPS handlers và optional helper packages rõ ràng.
- GuardPlugin chỉ tùy chọn cho Tactile, không bao giờ là điều kiện chạy Gate. Companion phải cùng certificate với Core; cả receiver lệnh và emergency receiver bảo vệ bằng permission `signature`. Không có INTERNET, native `.so`, đọc window content hay bind tùy ý từ Core; service chỉ để Android bind bằng BIND_ACCESSIBILITY_SERVICE.
- Không process hooks/cross-process memory access, không root, không thay luồng xử lý game. Không có bảo đảm “không bao giờ bị anti-cheat phát hiện”; người dùng phải tuân thủ chính sách App/game.
- Overlay NOT_TOUCHABLE không thu touch của app khác, nhưng Android/đích vẫn có thể chặn touch khi bị che. Ripple và tối đa một pulse dùng chung giới hạn độ mờ tổng; API31+ đọc public InputManager limit, không vượt chính sách touch hay bảo vệ của đích. Native filters chỉ xử lý các mẫu adapter thực sự cung cấp. Gesture Safe-Null được gửi không chứng minh Android đã thực thi hoặc đã sửa hàng đợi input.
- Flash đen/trắng là visual pulse được yêu cầu khoảng33ms, không phải đo/calibration điện dung hoặc chứng minh xả tụ/sửa touchscreen. Có thể gây khó chịu cho người nhạy sáng; automatic thermal/ranked paths không dùng flash33ms.
- HeatGuard/Auto-Eco/ADPF dùng thresholds/prediction trong phần mềm. Nhiệt/current toàn máy không quy riêng cho app, không bảo đảm làm mát hay tăng tuổi thọ pin. M51/FIFO320B là profile/scenario, không phải quan trắc thiết bị mới.
- Optional Shizuku baseline dùng reflection và rollback fallback; không thêm SDK/remote privilege service. Không cam kết gọi được hidden display API trên OEM hoặc rằng trả về thành công là electrical discharge.

## Thu hồi quyền và vòng đời Tactile

Overlay add/update/remove được xử lý khi quyền thay đổi; sync/poll reconcile nhưng không xóa lựa chọn đã lưu. AFK live-disable/screen-off/teardown dừng sensor và nhả locks; lỗi acquisition không để sót lock đã lấy trước đó. Không giữ Activity trong pulse WindowManager view.

Dashboard đóng dialog/hủy timer và OTA waiter khi view dừng. Callback pulse yếu chỉ cập nhật view còn STARTED. OTA user-triggered có HTTPS/host/redirect/body/time bounds và disconnect; reader độc lập không giữ UI. DNS OS có thể không hủy ngay, nên chỉ giữ một slot chứ không tạo worker thay thế chồng chéo. Không silent background updater, không tự cài APK hoặc thay trust anchor từ server.

Thông báo có permission gate và xử lý lỗi revoke. Từ chối POST_NOTIFICATIONS không tương đương cho phép bỏ yêu cầu foreground notification của Android. Nếu OS từ chối start, app không tự retry để vượt hạn chế; UI không báo service đã chạy chỉ vì master=true.

## Năm kiểm tra Gate không chứng minh điều gì

Gate chỉ mở destination bằng explicit confirm sau kiểm tra local/evidence/Network/TTL, không tạo VPN hoặc kiểm soát process đích.

- Core có VPN không chứng minh App/browser đích nằm trong split-tunnel VPN. Đích có thể dùng route/proxy riêng hoặc đổi mạng sau launch; không enforcement sau launch.
- Geo-IP/proxy API có thể sai, stale, rate-limit hoặc nói dối. `proxy=false` chỉ là response của provider, không chứng nhận “IP sạch”/ẩn danh.
- ip-api.com fallback là **HTTP không xác thực TLS**, có thể bị đọc/sửa trên đường truyền. Chỉ đúng hostname đó có cleartext exception; không tắt TLS validation cho endpoints khác.
- Allowlist US/CA/JP/SG/GB+EU27 là cấu hình yêu cầu, không phải xác nhận eligibility của Meta/dịch vụ khác. VN luôn bị chặn.
- VPN handle ổn định có thể đổi exit IP mà không phát network callback; TTL60s/final local recheck không loại hết routing race.
- Đọc trạng thái GPS/network provider không đọc tọa độ, nhưng cũng không chứng minh đích không có phương thức suy ra vị trí khác.

Không có IP evidence, thiếu VPN, sai quốc gia/timezone hoặc **proxy=true** luôn khóa, kể cả override. Valid negative dừng fallback. Proxy thiếu/không boolean/country-only là UNKNOWN; chỉ lựa chọn hiện màn hình mới có thể bỏ GPS/unreadable provider và UNKNOWN proxy. Không lưu/restore approval hoặc override từ extras, Bundle, preferences hay JSON.

## Dữ liệu

- TargetStore và TactileConfig độc lập, không migration phá dữ liệu nhau. Backup Gate không xuất config/quyền Tactile.
- IP providers thấy egress IP và request metadata, không nhận danh sách/tên/URL/package target, timezone hoặc GPS state. Diagnostics dùng label/status cố định, không echo response body hoặc custom URL/token.
- Gate worker có exact VPN Network, bounded body/deadline/slot và generation; response muộn không bật nút mở. Không ordinary-network fallback.
- JSON backup là **plaintext**, có thể chứa API secrets; export SAF có cảnh báo, auto backup/device-transfer tắt. Import UTF-8 nghiêm ngặt, bounded và atomic.
- HTTPS API hostname checks từ chối local/literal nhưng không là DNS-rebinding/private-address firewall. Chỉ cấu hình endpoint tin cậy.
- Shortcut giữ snapshot. Xóa/import entry không thu hồi shortcut cũ; xóa riêng trên launcher. Browser đã chọn không dùng được → lỗi thay vì đổi ngầm.

## Bằng chứng và release

Source contracts, parser fixtures, JVM sockets, Robolectric, emulator và thiết bị thật là các mức bằng chứng khác nhau. Không missing/skipped/unrun nào được tính PASS. CI chia riêng no-grant VPN và enabled Tactile; quyền pha Tactile không chứng minh Gate độc lập.

Publish chỉ manual opt-in trên tested main sau mọi gate và audit **hai** APK, cùng PKCS12 production hiện hữu. Audit identity CI tạm không được phát hành. Không tự tạo/xoay khóa production. Dùng tag mới v2.3.1 chưa tồn tại, overwrite=false; v2.3.0 tag/APK giữ nguyên. Không có quyền merge/publish chỉ vì code/build local đã xong.

Xem [integration record](TACTILE_GATE_INTEGRATION.md) cho trạng thái thực tế. Chưa có chứng nhận M51 vật lý, One UI survival, routing/anonymity, live IP providers hoặc remote DocumentsProvider cho bản tích hợp.
