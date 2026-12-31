# Lịch sử v2.3.0 — VPN Pre-flight Gate & Shortcut Launcher

> **Phạm vi lịch sử, không phải kiến trúc hiện tại.** Việc thay Tactile bằng standalone launcher đã bị người dùng bác bỏ; v2.3.1 khôi phục toàn bộ Tactile và giữ Gate làm subsystem bổ sung. Những đoạn “retired/removed/Core-only/197/8” dưới đây ghi lại phạm vi và kết quả v2.3.0 tại thời điểm đó, **không** cho phép xóa kiểm thử gốc hoặc nghiệm thu bản tích hợp. Xem [v2.3.1 integration record](TACTILE_GATE_INTEGRATION.md).

## Mốc phát hành v2.3.0 đã hoàn tất, giữ nguyên

- Tag/source: `cd79f730e69b6b3a339fd111d9f7a9f686f58074`, package `com.vinext.tactile`, vc7/v2.3.0.
- [Release công khai](https://github.com/BachDaThan/vinext-tactile/releases/tag/v2.3.0), APK Core duy nhất2,014,099B; GitHub-reported SHA256 `2fd078ec2c196153cb2628d7a2404d16ff10d07e58189915221be11e4fac4faa` (không phải phép hash download độc lập trong sandbox).
- [Run52872104098, attempt2](https://github.com/BachDaThan/vinext-tactile/actions/runs/52872104098/attempts/2) SUCCESS cùng source: unit197/197, KVM31/35 mỗi API8/8 + card replay39.2°C, audit APK và production signing bằng identity hiện hữu. Attempt1 từng fail Maven429 và API35 focus; một lần retry failed jobs giữ nguyên source đã qua. Không khẳng định retry là sửa nguyên nhân focus.
- Chấp thuận publish một lần đó đã hoàn tất; **không** cho phép merge/publish v2.3.1. Không sửa/xóa/retarget/reupload tag hoặc APK v2.3.0.

Các phần còn lại là timeline trước các mốc cuối trên; các câu “chưa merge/publish”, “chưa all-green” chỉ áp dụng mốc được nêu tương ứng.


## Quyết định trước triển khai

Nền tảng kiểm tra: AGP8.9.1/Kotlin2.1.0, JDK17, SDK36, min26; không thêm thư viện network/JSON vào APK runtime. JSON-java chỉ là test dependency cho HTTP/JVM tests, không phải Android stub. Nhánh phiên làm việc giữ nguyên; không merge/publish hay xoay khóa. Plugin cũ chỉ còn module legacy opt-in, không thuộc dependency/build/CI của Core.

| Phương án | Ascetics: CPU/RAM | Expansionists: nhiệt/pin | Wardens: an toàn/treo | Synthesists / quyết định |
|---|---|---|---|---|
| Foreground service + polling thường trực | CPU/thread nền, quyền dư | Tiếp tục phụ thuộc chính sách One UI | Không cần cho pre-flight, dễ để state cũ | Loại; Core không khai báo service/receiver nền |
| Fan-out tất cả API song song | Nhiều kết nối/heap | Tăng request/pin, lộ IP cho nhiều bên | Dễ chọn kết quả thuận lợi và che proxy=true | Loại |
| Chuỗi fallback tuần tự chỉ khi lỗi/429 + state machine fail-closed | Một kết nối, body/request/deadline hữu hạn | Chỉ chạy khi Activity hiển thị, hủy khi dừng | Không biến UNKNOWN thành PASS; không rơi về mạng không VPN | Chọn; snapshot network gắn với kết quả và kiểm lại trước launch |
| WebView/browser URL check hoặc tự viết VPN/A11y | Thêm runtime/permission và bề mặt tấn công | Không phục vụ yêu cầu | Không thể kiểm soát định tuyến app khác bằng launcher | Loại; Intent Android chuẩn, không VPN service/A11y |

## Hợp đồng bảo mật và UX

- Đúng5 hàng: VPN; quốc gia; proxy; múi giờ; GPS. VPN phải là active Network có TRANSPORT_VPN; HTTP mở qua chính Network đó. Hủy/không có VPN không gửi IP checks trên mạng nền khác.
- Allowlist cấu hình trong code: US/CA/JP/SG/GB và27 nước EU; VN luôn từ chối. Đây là danh sách người dùng yêu cầu, không phải xác nhận chính sách hiện hành của Meta/dịch vụ đích.
- Chuỗi theo thứ tự: api.ipapi.is → ip-api.com (HTTP) → ipwho.is → Cloudflare trace → tối đa3 URL HTTPS tự nhập. HTTP429/lỗi/status fail/malformed thì fallback; kết quả hợp lệ nhưng VN/unsupported/proxy=true là bằng chứng từ chối, không tiếp tục tìm PASS.
- Proxy chỉ nhận boolean JSON thật. Tầng3/4 luôn UNKNOWN. Ngoại lệ có xác nhận rõ chỉ bỏ GPS/UNKNOWN proxy; proxy=true vẫn khóa. VPN/quốc gia/timezone/network lỗi không được bỏ qua.
- Timezone chặn cả Asia/Saigon, Asia/Ho_Chi_Minh và mọi offset hiện tại UTC+7. GPS gồm provider GPS + network; lỗi đọc là UNKNOWN, không coi là tắt.
- Global usesCleartextTraffic=false; Network Security Config (ưu tiên trên API26+) chỉ mở ngoại lệ HTTP cho ip-api.com; UI cảnh báo API này không có tính xác thực/bảo mật TLS. Custom API và web target chỉ HTTPS, không user-info/fragment/scheme nội bộ hoặc host local/numeric cho API.
- Chỉ kiểm point-in-time; kết quả hết hạn sau60s, mất hiệu lực khi Activity dừng/network đổi. Recheck VPN/network/timezone/GPS ngay khi bấm Mở. Không tuyên bố kiểm DNS/IPv6 leak, danh tính, mức độ ẩn danh hay bảo đảm app khác dùng cùng route.
- Dữ liệu App/Web và API chỉ lưu JSON SharedPreferences; backup JSON tối đa256KiB,200 mục,3 API, validate toàn bộ trước thay thế nguyên tử. Tệp backup có thể chứa URL nhạy cảm/khóa API, không mã hóa; có cảnh báo. Không gửi target/tên/package/timezone/GPS cho API IP.
- ShortcutManager API26+ chỉ trỏ tới VpnGateActivity và snapshot target; extras luôn được validate lại. Không có extra để tự đánh dấu gate PASS. Browser đã chọn không tồn tại sẽ báo lỗi thay vì tự mở trình duyệt khác.
- Dialog khóa outside/Back nhưng luôn có nút Thoát; HOME/force-stop vẫn do hệ điều hành quản lý. Không dùng quyền khóa màn hình/Accessibility để giữ người dùng.

## Legacy và kiểm chứng

Code native/DSL/asset cũ giữ để regression độc lập, không tự nạp/init khi mở Core. UI/background services/IPC Plugin và permission không liên quan bị gỡ khỏi source Core; kiểm tra service/hot-loop của sản phẩm cũ được thay bằng tests standalone/gate chứ không coi là tính năng còn hoạt động. Test thermal math/HardwareProfiler và native safety còn giữ.

CI mới build/audit Core một mình; không cài hay bật Plugin/A11y, không yêu cầu foreground service. Release chỉ manual opt-in trên main (`publish_release=true`), giữ certificate có sẵn và chỉ phát hành Core; module Plugin legacy không xuất bản theo pipeline này. XML gate đòi đúng inventory từng lớp, không chỉ tổng số; fail/error/skipped/thiếu/thừa case đều khóa.

## Triển khai hiện có

- `gate/`: target/URL validation, SharedPreferences JSON transaction, policy, in-memory generation/TTL session, môi trường thiết bị, sequential HTTP engine, checked-Network adapter, one-shot scan task, SAF backup và shortcut/destination builder.
- `MainActivity` + RecyclerView: thẻ pin/nhiệt, App picker qua launcher intents, Web + browser picker, xóa/ghim/mở, custom API, JSON import/export. Dialogs và UI jobs được đóng/hủy khi stop. SAF có giới hạn 256KiB, timeout15s, CancellationSignal/PFD cleanup, một IO task và application context; không giữ URI grant lâu dài.
- `VpnGateActivity`: Material3 DayNight dialog; Back/outside khóa; năm hàng + actual destination; tự quét, settings/refresh, ngoại lệ reset theo màn hình, confirm fail-closed, Exit/launch rõ ràng.
- Network/SAF worker có scope riêng với UI waiter: OS DNS/DocumentsProvider không phản hồi hủy có thể kết thúc muộn nhưng không giữ Activity chờ. Hủy đánh dấu ngay; socket/descriptor cleanup không chặn main thread. Slot chỉ nhả sau khi cả worker lẫn cleanup kết thúc, ngăn tích lũy thread khi liên tục retry/recreate. Callback/ticket cũ không thể publish approval.
- Standard Application, không startup hooks. Gỡ service/tile/emergency receiver/IPC/Shizuku/remote updater, dashboard/tuning/probe và resources không còn dùng. Manifest merger loại startup/receiver/service phụ thuộc; **compiled APK còn phải được audit thực sự**.
- Core 7/2.3.0, default `:app`; Plugin archived vẫn6/2.2.0. Không sửa native C11/DSL/assets, không đổi khóa production.

## Migration test minh bạch

Bản v2.2 có103 unit executions. Đường service/IPC bị gỡ nên nghỉ hưu3 test service V220 ×4 SDK =12 và2 test ZeroShizuku ×4 =8. Các assertion toán/ADPF/current/cooldown/Canvas độc lập còn giữ; test notification/shizuku/dashboard được migrate sang hợp đồng không-background và hardware card, không tuyên bố runtime cũ vẫn chạy.

Inventory mới: **103−12−8 +96 gate Robolectric +8 session +10 HTTP =197**. Trong đó179 Robolectric executions và18 plain-JVM tests. `StandaloneVpnGateRobolectricTest`:24 methods × API26/30/31/35 =96. `check_android_results.py` kiểm source inventory và JUnit XML từng lớp; XML fixtures của6 parser tests không tính là Android evidence.

Instrumentation cũ có5 methods:2 đường service/touch/notification bị nghỉ hưu cùng tính năng;3 native budget/storm/watchdog/chord/capsule/ADPF methods giữ assertion. Thêm5 standalone OS/UI/preferences/Back/recreation cases (bao gồm ParcelFileDescriptor/file bytes thật cho SAF: roundtrip, quá dung lượng, UTF-8 hỏng) → **8/API**, matrix31/35; thêm replay1 test hardware card với BatteryManager39.2°C, không giả đó là warning-service test. Host touch/service replay v2.2 đã gỡ khỏi pipeline, không dùng kết quả22 touches lịch sử làm nghiệm thu cổng mới.

## Kết quả đã thực chạy trong sandbox

| Kiểm tra | Trạng thái và phạm vi |
|---|---|
| `make validate` | PASS source contracts/XML/JNI/resources/inventory; **không phải Android build** |
| `make test` | PASS retained GCC C11/C++/native/VM/assets/Node3962 checks;40 Python parser/inventory regressions (14+6+20); zero-allocation/engine2536B/BS1–11 còn giữ |
| Session + HTTP | **18/18 PASS** bằng Kotlin2.1/JVM17, compile với `-no-jdk` + public API36 classpath; loopback fixture dùng `ServerSocket`, không `jdk.httpserver`: HTTP socket loopback thật, 429/malformed/redirect/oversize/deadline/cancel/negative-stop, generation/network/TTL/override |
| Kotlin helper compile | **22 production files (11core +11gate, trừ TargetLauncher) PASS** với Kotlin2.1 + public API36 jar; không compile Activity/Adapter/TargetLauncher/R/resources/R8/JNI-APK |
| Kotlin syntax | **49 Kotlin/Gradle files PARSE PASS** bằng compiler PSI; chỉ syntax, không resolve AndroidX/R/resources |
| Workflow/shell | YAML parse, job graph/Core-only/manual-release guard, shell syntax và `git diff --check` PASS cục bộ; không phải GitHub Actions run |
| `make check` | Source/native/parser phases PASS, sau đó **exit2/BLOCKED** do `java` không có trong PATH và thiếu full Android toolchain; không tính bước Android là PASS |
| Android build và release APK audit | **PASS**, gần nhất run52864761835/commit e10787f: debug APK + minified release APK, compiled manifest/NSC/signature/4ABI/16KiB/assets; không phải tất cả tests PASS |
| Robolectric/KVM | Run52864761835/commit e10787f: **197/197 unit PASS**,0fail/skip; **KVM31 8/8 +39.2°C replay PASS**; KVM35 7PASS/1FAIL/0skip, focus timeout trước OS Back. Chưa all-green; full toolchain không có cục bộ |
| API IP công khai / điện thoại M51 | **CHƯA KIỂM** live interoperability, routing/split-tunnel, actual launcher pin, SAF provider/OEM/lifecycle trên thiết bị thật |

Tooling cô lập trong `.cache` chỉ phục vụ kiểm tra hạn chế: JRE17, Kotlin2.1; JUnit dựng từ upstream tagr4.13.2 (Version.java in `4.13.2-SNAPSHOT`), JSON-java tag20240303, genuine Hamcrest. Không đưa tooling/binary/log jar vào Git, không dựng Android mocks/stubs để giả APK pass. Các HTTP server là test fixtures qua socket thật, không phải gọi IP endpoints live.

Không dùng CI xanh v2.2 để chứng nhận v2.3. Lượt triển khai cục bộ trước đó không commit/push, dispatch/rerun Actions, mở PR, merge hay publish. Người dùng sau đó đã cho phép commit/push và tạo **PR nháp** để CI chạy tự động. Phiên Arena cố định nhánh `arena/bda1193c-vinext-tactile`, nên dùng chính nhánh này thay vì tạo nhánh khác. Việc mở PR không chứng nhận Android PASS; phải đọc kết quả của đúng commit mới.

CI đính kèm `Core-v2.3.0-debug-<commit>` trong Artifacts nếu tạo được `app-debug.apk` (giữ14 ngày), kể cả khi bước unit test sau build thất bại. Đây chỉ là APK debug để kiểm tra, không phải artifact đã qua toàn bộ kiểm thử và không phải production release; đọc kết quả Tier1/2/3 trước khi đánh giá. APK release audit dùng khóa CI tạm không được upload/phát hành. Không merge PR hay kích hoạt job publish trong yêu cầu này.

## Lỗi CI đầu tiên và sửa hạ tầng test

Run [52779281017](https://github.com/BachDaThan/vinext-tactile/actions/runs/52779281017), PR#6/commit`1acdbf0`:

- Tier1 PASS; Core debug/release thực sự build được. Release audit PASS: vc7/v2.3.0, size2,014,099B, compiled manifest/NSC, chữ ký CI tạm,4ABI/16KiB/assets. Artifact debug có thật; không phải production release.
- `compileDebugUnitTestKotlin` không thấy `com.sun.net.httpserver`. Plain kotlinc/JDK trước đó thấy module này nhưng Android Gradle dùng platform classpath khác;197 unit executions thực tế **0**, không tính là PASS.
- KVM31/35 build/install được APK test và đã chạy connected tests, nhưng có `AssertionError`. Console/annotations cũ không ghi tên/stack đủ để xác định assertion nào. Không suy đoán lỗi production hoặc hạ assertion.

Thay HTTP fixture bằng HTTP/1.1 thật trên `java.net.ServerSocket` loopback (gồm Content-Length/chunked/redirect/rate-limit/đóng socket). Giữ nguyên10 HTTP tests và mọi assertion; không thêm network library, không mock HttpURLConnection. Biên dịch lại18 JVM tests với `-no-jdk`/API36 rồi thực chạy trên JRE17 đã PASS, nên không còn dựa vào JDK-only server APIs.

Failure trap KVM nay luôn xuất exact JUnit inventory, tên test và bounded full stack ngay cả khi Gradle thoát lỗi; vẫn giữ exit code gốc. Thêm TestWatcher test-only ghi lỗi vào logcat và parser regression xác nhận failure không biến thành PASS. Tại thời điểm commit`0be47b6` chưa có kết quả KVM xanh; xem các run tiếp theo bên dưới, không dùng bản sửa diagnostics để tự chứng nhận PASS.

## Kết quả sau sửa compiler và hai fixture KVM

Run [52863321504](https://github.com/BachDaThan/vinext-tactile/actions/runs/52863321504), commit`0be47b6`: Tier1 PASS; **197/197 unit executions PASS, hard_failures0/skipped0/inventory đúng**, Core release APK audit PASS. KVM31 và35 mỗi API thực chạy8 tests,6PASS/2FAIL/0skip; independent39.2°C replay chưa được chạy do gate khóa khi tests fail.

JUnit stack nay xác định đúng hai assertion:

1. `unverifiedShortcutStaysLockedEvenWithOverrideAndRealOsBack`, dòng118: chính `UiAutomation.injectInputEvent` trảfalse ở BACK DOWN. Constructor `KeyEvent(action, code)` không thiết lập timestamp/source, nên sự kiện bị OS từ chối trước khi tới Activity. Fixture đổi sang constructor đầy đủ, clock `uptimeMillis`, chung downTime cho cặp DOWN/UP, virtual keyboard và source keyboard. Vẫn assert cả hai lần inject thành công, Activity RESUMED/không finishing và confirm vẫn khóa; không thay bằng gọi callback trực tiếp hay bỏ OS input.
2. `backupImportAndShortcutExtrasUseTheSameValidatedTargetOnDevice`, dòng178: `assertTrue(rejected)` fail vì `json.replace("https://muse.ai", ...)` không khớp JSON Android escape dấu`/`. Fixture nay dùng JSONObject sửa đúng field, xác nhận decoded field thực sự là`intent://bypass`, rồi vẫn đòi import bị từ chối và settings cũ nguyên vẹn. Robolectric case hiện hữu được tăng assertion tương ứng; không giảm inventory.

Đây là sửa dữ liệu test, không đổi policy/production gate để lách assertion. Giữ197 unit và8 instrumentation/API; bằng chứng của commit`e10787f` ở dưới.

## KVM31 đã PASS; lỗi focus API35 đang điều tra

Run [52864761835](https://github.com/BachDaThan/vinext-tactile/actions/runs/52864761835), commit`e10787f`: Tier1 PASS; **197/197 unit PASS** và release APK audit PASS. **KVM31 chạy8/8 PASS + independent39.2°C hardware-card replay PASS**,0fail/skip. Các sửa timestamp/source và JSON đã được thực thi trên Android thật trong emulator API31; không phải chỉ parse/compile.

API35 chạy8 tests,7PASS/1FAIL/0skip. Import validation nay PASS. Assertion còn fail là `Gate window must be resumed and focused before OS Back`; chưa hề gửi Back ở case này, nên không kết luận callback Back/production gate sai. Bản dump host cũ được lấy sau khi `ActivityScenario.use{}` đã đóng Activity, vì vậy thấy launcher Awake/unlocked không chứng minh ai giữ focus tại thời điểm lỗi.

Fixture nay chụp lifecycle, attached/shown/window flags và các dòng focus từ `dumpsys -t 2 window/input/activity` **ngay trong catch trước scenario teardown**, rồi ném lại đúng assertion gốc. Không retry/relaunch, không bấm/tự cấp focus để che lỗi, không kéo dài8s hoặc bỏ điều kiện RESUMED/focus. Cần run mới để có bằng chứng focus-owner đúng thời điểm. API35 replay39.2°C vẫn chưa được thực hiện; không ghi PASS hộ.

## Nghiệm thu Android còn cần thực hiện

1. Full JDK17/Gradle8.11.1/SDK36/NDK27/CMake3.22.1: `make check`; đòi đúng197 unit executions,0fail/error/skip.
2. `bash scripts/check_release_build.sh`: APK Core7/2.3.0 thật; compiled manifest không background/bridge/A11y/broad visibility; NSC chỉip-api.com HTTP; apksigner/zipalign/4ABI/assets đúng. Parser tests không thay thế bước này.
3. KVM31/35:8+1 OS/UI/JNI tests mỗi API, không Plugin/special grants. Không giảm inventory hoặc coi skipped là thành công khi lỗi.
4. Trên thiết bị: Proton/VPN settings; supported/VN/proxy/UNKNOWN/timezoneUTC+7/GPS cases; network switch/rotation/settings return/expiry; selected browser/App bị gỡ; pin/JSON roundtrip/canceled or oversized imports; verify no background services after Home/Exit.
5. Xác minh live schemas/rate limits/HTTP fallback và split-tunnel của App/browser đích. Cổng không thể ép route sau launch; không coi đó là leak/anonymity proof.
