# Kiến trúc v2.3.1 — Tactile gốc + VPN Gate độc lập

## Entry và luồng dữ liệu

```text
Application.onCreate ── TactileConfig (không native/service)
  │
  ├─ MainActivity ── initializeTactile() idempotent
  │    ├─ DashboardFragment ── master/preset/game list/telemetry/OTA UI
  │    ├─ TuningFragment ── features + explicit permission/settings controls
  │    │    └─ MultiTouchProbeActivity ── observed pointers → saved profile
  │    └─ master=true → private TactileOverlayService
  │         ├─ C11/JNI + bundled v220 rules + thermal/ADPF/Auto-Eco
  │         ├─ optional overlay + AFK sensors/locks
  │         └─ signature IPC → optional GuardPlugin
  │
  └─ VpnLauncherActivity (có static app-icon shortcut mở thẳng)
       ├─ TargetStore JSON / scoped App & browser picker / SAF backup
       ├─ pinned target shortcut ───────────┐
       └─ Kiểm tra & Mở ───────────────────┤
                                          ▼
                                    VpnGateActivity
                                          │
                       local facts + exact VPN Network + sequential IP evidence
                                          │
                       RAM generation + TTL60s + explicit confirm + final recheck
                                          ▼
                                   Android destination Intent
```

Tactile không gọi/bắt buộc Gate. Gate không gọi startup/service/IPC/quyền đặc biệt của Tactile. Navigation từ Main sang VPN không đổi tab Tactile đã chọn; nút về Tactile là thao tác rõ ràng của người dùng. Hai bộ preferences độc lập; nâng cấp giữ lựa chọn master cũ, cài mới master=false.

Nếu người dùng đã bật Tactile trước đó, mở Gate không tự dừng service đó. Ngược lại, một lựa chọn master=true đã lưu **không** làm direct VPN entry tự khởi động Tactile.

## Tactile runtime

- Khôi phục từ baseline v2.2.0 `d373437`; native/JNI/DSL/assets không viết lại.
- `initializeTactile()` đồng bộ, chỉ chạy một lần/process khi đi vào Tactile. Quick Settings click khởi tạo để thực hiện manual flush; chỉ mở tile/listening không khởi tạo native. Emergency receiver bỏ qua khi Tactile chưa khởi tạo hoặc master tắt.
- Master bật qua Tactile entry → foreground service `specialUse`; master tắt/STOP → `stopService`, không start service chỉ để gửi STOP. Disabled service entry không tạo overlay/sensor/timer/native.
- Service dùng native features và `ThermalProtectionController`: HeatGuard theo panel, dự báo ADPF, poll hữu hạn theo trạng thái, Auto-Eco dừng ripple/VSync; screen-off dừng AFK/overlay và giảm nhịp kiểm tra, **không tuyên bố zero CPU**.
- AFK đổi live được reconcile khi sync/poll. Stop unregister sensor, nhả Wake/Wi-Fi locks và bỏ giữ sáng; acquisition thất bại không giữ lại lock đầu tiên. Teardown bỏ callbacks, views, receiver và foreground notification.
- Overlay kiểm quyền trước add, bắt lỗi revoke giữa check/add/update; reconcile quyền ở các poll tiếp theo và khi trở lại Main. Không sửa preference chỉ vì quyền bị thu hồi.
- Safe-Null dùng broadcast signature-protected đến Plugin cùng chứng thư. Gửi broadcast không chứng minh OS đã nhận gesture; visual pulse/rollback không chứng minh xả tụ vật lý hay sửa màn hình.
- Core không đọc/chặn input của app khác. Native filters xử lý các mẫu được adapter truyền vào; overlay NOT_TOUCHABLE không phải hook input toàn hệ thống.

## Lifecycle và IO Tactile

Dashboard bỏ telemetry callbacks khi pause/destroy view; đóng app picker và hủy OTA waiter khi stop. Manual pulse dùng application context và weak Fragment callback, chỉ cập nhật view còn STARTED.

`ReleaseHttpClient` chỉ phục vụ OTA do người dùng yêu cầu, không phải Gate client. Reader tách khỏi UI, giữ URL/bytes và một slot process-wide; waiter có timeout20s và hủy được ngay. HTTPS/host/port/redirect/bytes có giới hạn; mọi connection disconnect trong finally. Read/connect timeout3/2.5s. DNS của OS có thể không đáp ứng hủy: slot vẫn bị giữ tới khi reader cleanup xong, không giữ Activity và không sinh worker thay thế chồng chéo. Không có poller/alarm/boot receiver tự cập nhật.

Metadata chỉ báo có/không chứng thư, không báo “verified” vì thấy tên asset. Remote capsule dùng trust anchor bundled, native verifier và atomic swap cũ; lỗi tải/xác minh giữ module đang chạy. Không tự thay APK. Optional Shizuku reflection/fallback từ baseline được giữ, không thêm SDK/privilege bridge; không chứng nhận hardware pulse trên OEM.

## Gate lifecycle/network

- On resume: reset override/result, xác thực target, đọc local facts, scan chỉ nếu active Network của Core có VPN transport.
- `Network.openConnection(url)` dùng đúng Network snapshot; không bind process, không ordinary-network fallback. Callback registration lỗi → khóa.
- Chuỗi ipapi.is → ip-api.com HTTP → ipwho.is → Cloudflare trace →≤3 HTTPS custom APIs. Chỉ lỗi HTTP/429/đọc/timeout/malformed mới chuyển tầng; valid negative và country-only UNKNOWN đều dừng, không tìm PASS thuận lợi hơn.
- `GateSession`: ticket/generation RAM, exact network handle, TTL60s theo elapsedRealtime. Không serialize approval/override; View state restoration cho hai control này tắt.
- Pause/stop/network identity/transport loss: invalidate, hủy waiter/deadline/expiry, cleanup connection, unregister callback khi stop. Reader không giữ Activity; slot giới hạn một IP worker tới khi worker và cleanup kết thúc.
- UI deadline20s; connect/read2.5/3s; body≤64KiB, không redirect/cache. DNS có thể kết thúc muộn nhưng ticket cũ không publish kết quả.
- Trước launch kiểm lại VPN/Network/timezone/providers/TTL và window focus. Back/outside không bypass; Exit đóng affinity. Gate dùng opaque Material DayNight host + card, tránh phụ thuộc floating task/underlay để nhận input; thay đổi này chưa phải chứng minh nguyên nhân focus của run cũ đã hết.
- VPN Network ổn định vẫn có thể đổi exit IP mà không phát event; TTL không phát hiện được mọi routing race. Không enforcement sau launch.

## Storage/Intent/quyền

`TargetStore`: schema1, ≤256KiB, ≤200 targets, ID duy nhất, ≤3 APIs; xác thực toàn bộ trước một preference commit. Gate IO/SAF và package scanning chạy off-main; card phần cứng là snapshot local khi resume, không polling.

Chỉ Web/API HTTPS, không credentials/fragment/arbitrary Intent URI/components/flags; app package không được là Core. Browser được chọn biến mất → báo lỗi, không fallback ngầm. Pinned shortcut chứa snapshot target, không approval; shortcut tĩnh mở VPN launcher trực tiếp, không đi qua Main Tactile.

SAF backup plaintext có cảnh báo; UTF-8 nghiêm ngặt, bytes/timeout15s/cleanup slot. Auto backup/device-transfer loại trừ. Không gửi tên/URL/package target hoặc config Tactile cho IP APIs.

Quyền manifest theo toàn UID. Core giữ đúng service/receiver của Tactile; no Core AccessibilityService, no QUERY_ALL_PACKAGES, no startup providers. GuardPlugin: system-bound AccessibilityService, receiver signature-only, no INTERNET/native/window-content, optional install; CI vẫn build/audit companion để tránh bỏ quên sản phẩm gốc.

## Kiểm chứng

Nguồn/inventory/parser fixtures ≠ Android execution. Dự kiến unit277 =251 Robolectric +26 plain JVM; instrumentation10/API chia5 VPN không grants/Plugin và5 Tactile chủ động bật đầy đủ, cùng hai replay39.2°C và host OS input. Compiled manifest/NSC/static shortcuts/signature/size/ABI/assets/alignment được audit trên APK thật trong CI, không suy ra từ XML source.

Xem [integration record](TACTILE_GATE_INTEGRATION.md) cho kết quả thực chạy và phần còn BLOCKED. Không dùng run xanh cũ hoặc benchmark host để chứng nhận Android/M51 của code tích hợp.
