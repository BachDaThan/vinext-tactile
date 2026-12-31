# ViNext Tactile v2.3.1 — Tactile + VPN Gate

<p align="center"><img src="logo.svg" width="112" alt="ViNext" /></p>

**Tactile là ứng dụng chính; VPN Gate & Lối tắt App/Web là tính năng bổ sung độc lập.**
Android 8+ / minSdk26, compile/target36 · MIT.

Core `com.vinext.tactile` và companion tùy chọn `com.vinext.tactile.plugin`: **2.3.1 / versionCode8**.

> **Chưa phát hành v2.3.1.** Bản tích hợp đang được kiểm chứng; kết quả v2.2/v2.3 cũ không chứng nhận code này. Tag/APK [v2.3.0 đã phát hành](https://github.com/BachDaThan/vinext-tactile/releases/tag/v2.3.0) được giữ nguyên, không phải APK khôi phục Tactile. Xem [trạng thái và ba vòng rà soát](docs/TACTILE_GATE_INTEGRATION.md).

## Hai đường sử dụng, không buộc đi qua nhau

| Tactile gốc | VPN Gate & Lối tắt App/Web |
|---|---|
| Mở biểu tượng app → Dashboard/Lá chắn, Tinh chỉnh | Mục **VPN** trong thanh điều hướng, hoặc nhấn giữ biểu tượng → lối tắt VPN mở trực tiếp |
| Giữ probe đa điểm, hồ sơ panel, HeatGuard/ADPF/Auto-Eco, cảnh báo nhiệt, xả/rollback, AFK, overlay, Quick Settings tile và emergency/watchdog | Quản lý App/Web, chọn trình duyệt, ghim lối tắt, custom API, nhập/xuất JSON và năm kiểm tra trước khi mở đích |
| Cài mới: Lá chắn **tắt**, người dùng chủ động bật. Nâng cấp: giữ lựa chọn đã lưu | Vào thẳng VPN không khởi tạo native Tactile, không start/bind foreground service hoặc hỏi quyền Tactile, kể cả khi đã lưu master=true |
| Overlay/Usage Access/thông báo/miễn tối ưu pin được mở bằng thao tác rõ ràng trong UI Tactile; GuardPlugin tùy chọn | Không cần các quyền đó, không cần Plugin, Trợ năng hoặc Shizuku |

Manifest/quyền Android thuộc **toàn APK/UID**, không riêng từng màn hình. Vì phục hồi Tactile, Core có khai báo lại quyền/service cần thiết; điều này **không có nghĩa Gate tự kích hoạt chúng**. Gate cũng không tắt Tactile mà người dùng đã chủ động chạy trước đó.

GuardPlugin phải cùng chữ ký với Core để nhận lệnh signature IPC. Core không tự bind AccessibilityService, không QUERY_ALL_PACKAGES; companion không INTERNET, không native `.so`, không đọc nội dung cửa sổ. Các cơ chế này không biến app thành bộ lọc input toàn hệ thống, không can thiệp tiến trình game và không bảo đảm sửa lỗi phần cứng/làm mát thiết bị.

## Dùng VPN Gate

1. **+ Thêm mục mới** → URL HTTPS (tên + trình duyệt mặc định/gói đã cài) hoặc App có launcher.
2. Chọn **Kiểm tra & Mở**, hoặc ghim lối tắt rồi xác nhận trên launcher hỗ trợ API26+.
3. Mọi lối tắt đích đều vào `VpnGateActivity`; bật VPN/chỉnh cài đặt rồi **Quét lại**.
4. Chỉ nút **Xác nhận & Mở ngay** mới mở đích. Back/chạm ngoài không vượt cổng; **Chưa xong / Thoát** đóng task. Home/force-stop vẫn do Android quản lý.

| Đúng năm tiêu chí | Điều kiện mặc định |
|---|---|
| VPN | Active Network của Core có `TRANSPORT_VPN`; request IP dùng **chính Network đó** |
| Quốc gia IP | US/CA/JP/SG/GB + EU27; không bao giờ VN |
| Proxy | Boolean JSON `false`; thiếu/không phải boolean hoặc chỉ có quốc gia là **UNKNOWN**, không phải sạch |
| Múi giờ | Không `Asia/Saigon` / `Asia/Ho_Chi_Minh`, offset hiện tại không UTC+07:00 |
| GPS/định vị mạng | Cả GPS provider và network provider đều tắt; không đọc tọa độ |

Fallback tuần tự chỉ khi lỗi HTTP/429, timeout/đọc hoặc dữ liệu không hợp lệ:

1. `https://api.ipapi.is`
2. `http://ip-api.com/json/?fields=status,country,countryCode,proxy,hosting`
3. `https://ipwho.is/`
4. `https://cloudflare.com/cdn-cgi/trace`
5. Tối đa ba API HTTPS do người dùng thêm.

Kết quả hợp lệ nhưng bất lợi **dừng chuỗi**, không tìm nhà cung cấp khác để kiếm PASS. Ngoại lệ hiện màn hình chỉ bỏ GPS/không đọc được provider và proxy UNKNOWN; **không** bỏ known proxy=true, thiếu VPN, sai quốc gia/múi giờ hay lỗi IP. Không lưu approval/override vào shortcut, JSON hay preferences.

Approval RAM có TTL **60 giây**, mất hiệu lực khi pause/stop hoặc đổi/mất VPN Network. Có deadline UI20s, connect/read2.5/3s và body≤64KiB. Kiểm lại Network/local facts/TTL ngay trước launch; không fallback sang mạng thường khi VPN lỗi.

> Gate **không phải VPN/firewall**, không bảo đảm App/browser đích thuộc split tunnel hoặc tiếp tục dùng cùng route sau khi mở. Geo-IP/proxy có thể sai. ip-api.com là **HTTP không xác thực**, có thể bị sửa trên đường truyền; cleartext chỉ mở cho đúng hostname này. Không chứng nhận “IP sạch”, ẩn danh hay đủ điều kiện dùng dịch vụ bên thứ ba.

## Dữ liệu và backup

- `TargetStore`: JSON schema1 trong SharedPreferences riêng, không ghi đè config Tactile. Toàn bộ input được xác thực trước một lần commit; ≤256KiB, ≤200 mục, ID duy nhất, ≤3 custom APIs.
- Web/API chỉ HTTPS, không userinfo/fragment/Intent URI. API từ chối hostname local/IP literal; **không tuyên bố chống DNS rebinding toàn diện**.
- Custom JSON: `{"country_code":"US","proxy":false}`. Proxy không phải boolean vẫn UNKNOWN.
- SAF nhập/xuất có giới hạn bytes, UTF-8 nghiêm ngặt, timeout15s và cleanup. Backup **không mã hóa**, có thể chứa URL/API token; có cảnh báo trước khi xuất. Auto backup/device-transfer bị tắt.
- Shortcut giữ snapshot đích. Xóa/import danh sách không thu hồi shortcut đã ghim; xóa trên launcher rồi ghim lại. Browser đã chọn bị gỡ → báo lỗi, không âm thầm đổi browser.

## Build / kiểm thử

Portable: GCC/C++17, Make, Python3, Node. Android đầy đủ: **JDK17, Gradle8.11.1, SDK36/build-tools36, NDK27.0.12077973, CMake3.22.1**.

```sh
make validate && make test       # source contracts + C11/VM/assets + parser tests
make check                       # trên + Core/Plugin debug build + exact unit inventory
make test-kvm                    # emulator API31+ đã boot, hardware KVM/adb/SDK
bash scripts/check_release_build.sh  # hai release APK, khóa CI tạm; KHÔNG publish
```

Thiếu công cụ hoặc thiếu/fail/skipped/thừa execution → lỗi, không tính PASS. Cả `:app` và `:plugin` luôn thuộc Gradle build; **cài Plugin vẫn tùy chọn**.

- **Tier1:** zero-allocation, engine≤8192B, BS1–11, watchdog200ms/chord1.5s, v220 Wasm/assets, XML/parser/contracts.
- **Tier2:** **277 execution dự kiến** =251 Robolectric +26 plain JVM. Giữ lại kiểm thử sản phẩm Tactile và Gate, bổ sung isolation/lifecycle/quyền/metadata; chưa chạy toàn bộ chỉ vì source đếm đủ.
- **Tier3/API31,35:** pha1 gồm5 VPN tests không Plugin/quyền đặc biệt + replay thẻ pin39.2°C; pha2 gồm5 Tactile tests với quyền/Plugin chủ động + replay cảnh báo39.2°C và OS-input/same-PID/foreground checks. Hai báo cáo XML riêng rồi kiểm tổng10/API; không dùng quyền pha2 để chứng minh Gate độc lập.
- Audit APK thật: compiled manifest/NSC/static shortcut, signature/Core↔Plugin, bốn ABI/16KiB alignment, asset parity; Plugin<300000B/no native/no INTERNET/window-content=false.
- Artifact `Core-v2.3.1-debug-<commit>` chỉ là debug build, không chứng nhận mọi test PASS và không phải production release.
- Publish chỉ **manual opt-in trên tested main**, sau mọi gate, bằng PKCS12 hiện hữu; tag mới v2.3.1 chưa tồn tại, không overwrite asset/tag. Không tự tạo/đổi khóa production. PR/push mặc định không publish.

## Tài liệu

- [Tích hợp v2.3.1, so sánh phương án, ba vòng rà soát và kết quả thực tế](docs/TACTILE_GATE_INTEGRATION.md)
- [Kiến trúc](docs/ARCHITECTURE.md) · [Quyền/an toàn](docs/SAFETY_AND_ANTICHEAT.md) · [HardwareProfiler](docs/HARDWARE_PROFILER.md)
- [Lịch sử v2.3.0](docs/VPN_GATE_UPGRADE.md) · [Audit lịch sử v2.2.0](docs/OMEGA_V2_2_0_AUDIT.md)
