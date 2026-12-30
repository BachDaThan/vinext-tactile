# ViNext VPN Gate v2.3.0

<p align="center"><img src="logo.svg" width="112" alt="ViNext" /></p>

**Standalone VPN Pre-flight Gate & Shortcut Launcher** · Android 8+ / API 26+ · MIT

Core: `com.vinext.tactile` · `versionName = 2.3.0`, `versionCode = 7`.

> **Verification:** [run52864761835 / e10787f](https://github.com/BachDaThan/vinext-tactile/actions/runs/52864761835) passed Tier1, **197/197 unit executions**, the real release APK audit and **KVM API31: 8/8 + independent 39.2°C replay**, with no test skips. API35 ran8 tests,7passed/1failed while waiting for Gate window focus, before OS Back input; its39.2°C replay was not reached. The run is **not all-green**. See [PR#6](https://github.com/BachDaThan/vinext-tactile/pull/6) for the latest checks and [the verification record](docs/VPN_GATE_UPGRADE.md) for limitations. No physical M51 result is claimed.

## Cách dùng

1. Mở Core: xem thẻ nhiệt độ/pin từ `HardwareProfiler` và quản lý danh sách App/Web.
2. **+ Thêm mục mới** → URL Web (tên, HTTPS URL, trình duyệt mặc định hoặc gói đã cài) hoặc App có màn hình khởi chạy.
3. **Ghim lối tắt ra màn hình chính** → xác nhận trên launcher hỗ trợ API26+. Hoặc chọn **Kiểm tra & Mở** ngay trong Core.
4. Lối tắt luôn mở `VpnGateActivity`. Bật VPN, chỉnh múi giờ/vị trí bằng các nút cài đặt, rồi **Quét lại** nếu cần.
5. Chỉ **Xác nhận & Mở ngay** khi cổng cho phép. Back/chạm ngoài không đóng cổng; **Chưa xong / Thoát** đóng task bằng `finishAffinity()`.

Không cần GuardPlugin, Trợ năng, Usage Access, overlay, quyền vị trí, thông báo, miễn tối ưu pin hoặc Shizuku. Core không khai báo service/receiver/provider nền, không quét thường trực, không tự bật VPN. Nếu còn GuardPlugin v2.2.0 trên máy, hãy tự tắt quyền Trợ năng và gỡ nếu không còn dùng; Core mới không điều khiển/gọi companion cũ.

## Đúng năm tiêu chí

| Tiêu chí | Điều kiện mặc định |
|---|---|
| VPN | **Mạng đang hoạt động của Core** có `TRANSPORT_VPN`; request IP đi qua chính `Network` đó |
| Quốc gia IP | US, CA, JP, SG, GB hoặc một trong 27 nước EU; không bao giờ VN |
| Proxy | API trả boolean `false`; thiếu trường hoặc dữ liệu chỉ quốc gia là **UNKNOWN**, không phải sạch |
| Múi giờ | Không `Asia/Saigon` / `Asia/Ho_Chi_Minh` và offset hiện tại không UTC+07:00 |
| GPS/định vị mạng | Cả GPS provider và network provider đều tắt; không đọc tọa độ |

Fallback tuần tự **chỉ khi lỗi HTTP/429, lỗi đọc hoặc dữ liệu không hợp lệ**:

1. `https://api.ipapi.is` — `location.country_code`, boolean `is_proxy`.
2. `http://ip-api.com/json/?fields=status,country,countryCode,proxy,hosting` — `status=success`, `countryCode`, boolean `proxy`.
3. `https://ipwho.is/` — `success=true`, `country_code`, proxy UNKNOWN.
4. `https://cloudflare.com/cdn-cgi/trace` — dòng `loc=XX`, proxy UNKNOWN.
5. Tối đa ba API HTTPS do người dùng thêm, theo thứ tự cấu hình.

**Một kết quả hợp lệ nhưng bất lợi dừng chuỗi**: không tìm nhà cung cấp khác để biến VN hoặc `proxy=true` thành PASS. Ngoại lệ nhỏ **Bỏ qua cảnh báo GPS/Proxy** chỉ bỏ qua GPS/không đọc được provider và proxy UNKNOWN; không bỏ qua VPN, quốc gia, múi giờ, lỗi IP hay proxy đã phát hiện. Ngoại lệ không được lưu hay truyền trong shortcut.

Kết quả có hạn **60 giây**, mất hiệu lực khi rời màn hình hoặc đổi/mất mạng VPN. Request có deadline UI 20 giây, timeouts và giới hạn body; local facts/Network/TTL được kiểm lại ngay trước khi mở đích. Không có request IP khi Core chưa thấy VPN.

> **Giới hạn:** đây không phải VPN/firewall và không chứng nhận ẩn danh hay “IP sạch”. IP APIs có thể sai/giới hạn lưu lượng. Fallback ip-api.com dùng **HTTP không xác thực TLS**, có thể bị sửa dữ liệu trên đường truyền; ngoại lệ cleartext chỉ dành cho domain này. Split tunneling hoặc đích đổi mạng sau khi mở nằm ngoài khả năng thực thi của cổng. Danh sách quốc gia là cấu hình người dùng yêu cầu, không phải chính sách hỗ trợ đã xác minh của dịch vụ đích.

## JSON và API tùy chỉnh

Danh sách lưu trong một entry SharedPreferences riêng, JSON schema v1. **Xuất JSON / Nhập JSON** dùng Storage Access Framework; import xác thực toàn bộ trước khi thay thế atomically. Tối đa 256 KiB, 200 mục, ID không trùng, ba custom APIs. Ví dụ:

```json
{
  "version": 1,
  "targets": [
    {
      "id": "muse-web",
      "name": "Muse AI",
      "target_type": "web",
      "target_value": "https://muse.ai",
      "browser_pkg": "com.brave.browser"
    }
  ],
  "custom_apis": []
}
```

Custom API trả JSON `{"country_code":"US","proxy":false}`; `proxy` tùy chọn nhưng phải là boolean nếu muốn tạo bằng chứng sạch/phát hiện. URL Web/API phải là HTTPS đầy đủ, không userinfo/fragment/Intent URI. API từ chối hostname local/IP literal; **không tuyên bố chống DNS rebinding toàn diện**.

Backup không mã hóa và có thể chứa URL/API token: UI cảnh báo trước khi xuất. Auto backup/device-transfer bị tắt. Lối tắt ghim giữ **snapshot đích đã xác thực**: xóa/nhập lại danh sách không thu hồi lối tắt cũ; xóa lối tắt trên launcher rồi ghim lại khi đổi đích. Nếu trình duyệt đã chọn không còn khả dụng, cổng báo lỗi, không âm thầm đổi sang trình duyệt khác.

## Build / kiểm thử

Native/portable: GCC/C++17, Make, Python3, Node. Android đầy đủ: **JDK17 (có javac)**, **Gradle8.11.1**, SDK36/build-tools36.0.0, NDK27.0.12077973, CMake3.22.1 và `ANDROID_HOME`.

```sh
make validate && make test        # source contracts + retained native/VM + parser tests
make check                        # ở trên + standalone Core debug build + unit tests
make test-kvm                     # emulator API31+ đã boot, hardware KVM/adb/SDK
```

Thiếu toolchain → báo BLOCKED/exit khác 0; không chuyển thành test PASS. Gradle mặc định chỉ có `:app`; module Plugin v2.2.0 chỉ opt-in bằng `-PincludeLegacyPlugin=true`, không thuộc build/test/release mặc định.

### CI và phạm vi từng tầng

- Tier1: source contracts, C11 zero-allocation/engine≤8192 B, BS1–11/watchdog/chord, v220 Wasm/asset parity, parser regressions.
- Tier2: build Core, **197 unit executions**: 179 Robolectric executions đa SDK (96 của cổng mới + 83 giữ lại/migrate), 8 session + 10 HTTP socket tests. Audit APK release thật bằng identity CI tạm, kiểm compiled manifest/NSC, chữ ký, 4 ABI/16 KiB alignment và assets.
- Tier3: API31/35 hardware KVM, **8 tests/API** (5 standalone + 3 native độc lập), thêm một replay thẻ pin 39,2°C từ OS. Không cài/cấp Trợ năng cho Plugin, không cấp Usage/overlay/notification.
- Thiếu lớp/case, số lượng lệch, fail/error hoặc **skipped đều chặn**. XML fixtures của parser không phải Android evidence.
- Khi build tạo được APK debug, CI lưu artifact `Core-v2.3.0-debug-<commit>` trong 14 ngày để tải kiểm tra. Artifact có thể tồn tại dù unit test thất bại: đây không phải chứng nhận PASS hoặc bản phát hành production.
- Release đổi sang **manual opt-in**, `workflow_dispatch` trên `main` với `publish_release=true`, sau toàn bộ checks. Chỉ APK Core v2.3.0; dùng khóa PKCS12 hiện hữu, không tự sinh/đổi khóa production. Push/PR mặc định không publish.

## Native/thermal legacy

C11/VM và các helper toán/đo pin được giữ làm regression độc lập, **không được launcher tự kích hoạt**. Overlay service, emergency receiver, tile, bridge, auto-discharge và updater mạng v2.2 đã gỡ khỏi Core. Các test cho execution path bị gỡ được nghỉ hưu công khai, không đổi tên thành “pass” của tính năng cũ. [Audit v2.2.0](docs/OMEGA_V2_2_0_AUDIT.md) là lịch sử, không phải trạng thái sản phẩm mới.

- [Thiết kế, đối chiếu phương án và nghiệm thu v2.3](docs/VPN_GATE_UPGRADE.md)
- [Kiến trúc hiện tại](docs/ARCHITECTURE.md)
- [Quyền, dữ liệu và giới hạn an toàn](docs/SAFETY_AND_ANTICHEAT.md)
- [HardwareProfiler](docs/HARDWARE_PROFILER.md)
