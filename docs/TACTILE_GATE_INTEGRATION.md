# v2.3.1 — khôi phục Tactile, bổ sung VPN Gate

> **Trạng thái mới nhất xem mục9–11. Phần1–8 là ảnh chụp bằng chứng local trước CI:** đã khôi phục/tích hợp source; **chưa nghiệm thu Android ở thời điểm lập báo cáo**. Người dùng đã duyệt commit/push, tạo PR mới và **một lượt CI**, chỉ merge khi mọi kiểm tra đạt; không duyệt phát hành. Kết quả CI/merge tiếp theo được ghi tại PR, không suy ra từ bảng local này. Đếm source không phải test PASS.

## 1. Phạm vi và tính liên tục

- Baseline Tactile: `d373437b90a95f6f50acc1cfa43c9fb9320adc09` (v2.2.0).
- Baseline Gate: `cd79f730e69b6b3a339fd111d9f7a9f686f58074` (v2.3.0 đã phát hành).
- Core + GuardPlugin sửa: **2.3.1 / versionCode8**, xây trên baseline `cd79f73`. Toàn bộ công việc giữ trên nhánh Arena `arena/bda1193c-vinext-tactile`.
- Tactile chính: phục hồi Dashboard/Lá chắn, Tinh chỉnh, probe đa điểm, HeatGuard/ADPF/Auto-Eco, cảnh báo nhiệt, discharge/rollback, AFK, overlay/service, tile, emergency/watchdog, OTA UI và companion signature IPC.
- `native/`, JNI/CMake, DSL và bundled assets **byte-identical với baseline d373437** theo Git diff đã chạy; không viết lại thuật toán/chữ ký/native hot path.
- Gate bổ sung: App/Web, chọn browser, scoped picker, pinned shortcuts, SAF JSON, custom APIs và preflight giữ độc lập. Không bắt Tactile đi qua Gate.

**Nguyên nhân sai phạm vi trước đó:** Main/UI/service/test contracts của Tactile đã bị thay bằng standalone launcher thay vì thêm subsystem. Chỉ phục hồi Application eager-init cũ lại sẽ làm direct Gate khởi tạo Tactile; bản tích hợp tách entry và lazy startup để tránh ghép hai đường.

## 2. So sánh kiến trúc trước tích hợp

So sánh định tính theo cấu trúc code, **không phải benchmark RAM/pin/latency điện thoại**.

| Phương án | Tốc độ/gọn nhẹ | An toàn/fail-closed | UI/dữ liệu thống nhất | Chọn |
|---|---|---|---|---|
| Tiếp tục thay Tactile bằng launcher | Ít UI/service hơn nhưng mất sản phẩm gốc | Gate độc lập, sai phạm vi | Mất Dashboard/Tuning và chức năng gốc | Không |
| Buộc Tactile qua Gate hoặc hỏi mọi quyền lúc mở | Thêm network/permission work không cần thiết | Ghép lifecycle/quyền; chặn nhầm Tactile | Hai chức năng phụ thuộc nhau | Không |
| Tactile home + VPN Activity riêng trong cùng APK | Không thêm process, VPN service hoặc network library; Gate không load danh sách icons; APK/UI lớn hơn bản standalone | Gate không gọi Tactile runtime/IPC/permission prompt; giữ exact-network/TTL/final check | Hai tab gốc + mục VPN, shortcut trực tiếp; preferences tách biệt | **Có** |

Không tuyên bố Gate dùng zero RAM/CPU hoặc Tactile screen-off không tiêu thụ gì. Tactile được người dùng bật vẫn có service/polling/sensors theo baseline; Gate không tự dừng nó để tạo con số “không service”.

## 3. Luồng entry, cấu hình và quyền

- `ViNextTactileApp.onCreate` chỉ tạo `TactileConfig`. `initializeTactile()` đồng bộ/idempotent, gọi từ Tactile home/service/probe hoặc explicit Quick Settings click, không từ VPN entry.
- Cài mới master=false; giữ giá trị đã lưu. Main mở Dashboard/Tuning gốc, resume sync runtime **chỉ khi master=true**. Tắt/STOP dùng `stopService`, không tạo service chỉ để gửi STOP.
- `VpnLauncherActivity` là launcher Gate được tách khỏi Main cũ; mục VPN và static app-icon shortcut mở nó. Pinned target vẫn vào `VpnGateActivity` rồi xác thực extras; không có extra cấp approval.
- Nút về Tactile là thao tác chủ động. Direct VPN entry, kể cả saved master=true, không gọi native init/start/bind Tactile hay xin Overlay/Usage/notification/battery exemption/Accessibility.
- Quyền manifest theo **toàn APK/UID**, không theo Activity. Core giữ đúng private specialUse service, system-bound tile và signature-protected emergency receiver; không Core AccessibilityService/QUERY_ALL_PACKAGES/startup providers. Package catalog vẫn scoped LAUNCHER/HTTPS/helper packages.
- GuardPlugin tùy chọn cài cho Tactile, không cần cho Gate. Signature receiver/permission và cùng certificate; không INTERNET/native `.so`/window-content, APK audit đòi<300000B. Hai module luôn được build/audit để không bỏ quên companion, không có nghĩa bắt người dùng cài cả hai.

## 4. Gate invariants giữ nguyên

Đúng năm tiêu chí: VPN active; US/CA/JP/SG/GB+EU27, không VN; proxy boolean false; timezone không VN/current UTC+7; GPS + network provider off. Missing/nonboolean/country-only proxy là UNKNOWN. Override hiện màn hình chỉ cho GPS/unreadable provider và UNKNOWN proxy; không bỏ known proxy=true, thiếu VPN, quốc gia/timezone/IP lỗi.

Exact checked `Network.openConnection`, không ordinary-network fallback. Thứ tự api.ipapi.is → ip-api.com HTTP → ipwho.is → Cloudflare trace →≤3 custom HTTPS APIs. Chỉ HTTP/429/read/timeout/malformed mới fallback; first valid adverse hoặc country-only UNKNOWN dừng. RAM generation + network identity + TTL60s; invalidate pause/stop/network change, final local/Network/TTL/focus recheck.

HTTPS/target/JSON/SAF bounds giữ nguyên: IP body64KiB, connect/read2.5/3s, UI deadline20s; store256KiB/200targets/3APIs, strict UTF-8 và atomic commit; SAF15s/cleanup slot. Gate policy/storage/HTTP source không bị thay bằng stub/mock.

Gate dùng opaque Material DayNight host + card và insets như các màn chính. Back/outside/explicit Exit/focus assertions vẫn giữ. Đây là thay đổi cấu trúc cửa sổ, **chưa phải bằng chứng đã sửa tận gốc focus timeout của run API35 lịch sử**; không tăng8s/bỏ assertion/retry để ghi PASS.

## 5. Ba vòng rà soát hidden-edge đã thực hiện

Đã hoàn tất **rà soát mã nguồn ba vòng**. Cột kiểm thử phân biệt phần thực chạy và Android còn chờ, không chứng nhận mọi tình huống đã hết lỗi.

| Vòng | Phát hiện/đối chiếu và bản sửa | Bằng chứng hiện có / còn chờ |
|---|---|---|
| **1 — Activity/coroutine lifecycle** | Dashboard bỏ timer khi pause/destroy view; dismiss picker/cancel OTA khi stop; callback pulse dùng application context + weak Fragment, chỉ cập nhật view STARTED. OTA reader tách khỏi waiter, giữ URL/bytes, không giữ Activity khi DNS kẹt; một slot tới khi disconnect, deadline20s toàn thao tác UI và từng request. Error/timeout UI cũng kiểm view còn STARTED. VPN jobs/dialog và Gate pause/stop invalidation giữ nguyên. | Source review; Kotlin helper compile; PSI syntax. Thêm navigation/dialog/pulse/isolation tests trong48 integration executions dự kiến. **251 Robolectric còn chưa chạy**; chưa heap-profile Activity/OEM lifecycle. |
| **2 — mất/đổi mạng đột ngột** | Đối chiếu callback/generation/exact Network/TTL/final click recheck; response cũ không cấp approval. Giữ fallback authoritative-negative/UNKNOWN; không tái dùng kết quả Tactile cho Gate. OTA HTTPS host/authority/redirect/body/deadline/disconnect, cancel waiter ngay; DNS có thể kết thúc muộn nhưng slot không nhả sớm để sinh worker chồng. Lỗi capsule giữ module hiện tại/trust anchor bundled. | **8 session +10 real-loopback HTTP +4 release metadata/request-input tests đã chạy PASS**. Không phải live IP/OTA TLS test; exact VPN routing, abrupt Android network switch và provider/OEM interoperability còn chờ device/KVM. |
| **3 — xung đột/thu hồi quyền** | Direct VPN không bootstrap Tactile ngay cả saved master=true; fresh install opt-in. Overlay add/update bắt lỗi revoke, sync/poll dọn views không xóa preference; Ripple + tối đa một pulse chia sẻ budget độ mờ tổng từ public InputManager API31+; không dùng riêng alpha0.7 cho hai lớp (tổng0.91). Pulse single-flight tới khi remove, invalid/unreadable limit không tạo overlay thấy được. AFK disable sync dừng listener/nhả locks; acquisition/unregister lỗi vẫn cleanup. STOP không start service; notification gate và signature IPC fail-closed giữ. Settings Intent thiếu/bị OS từ chối được báo lỗi. Pulse thất bại không báo đã flash/đã có Shizuku hardware pulse. | Source/XML/APK-parser/workflow mutation checks đã chạy; helper và3 Plugin sources compile. Thêm overlay/AFK/disabled-service/no-pulse tests, exact permission/provider assertions và static shortcut device assertions. **Chưa APK audit/Robolectric/KVM**. Budget độ mờ không bảo đảm OEM/target cho phép overlay; không vượt policy bảo vệ của đích. |

Bằng chứng API cho budget: [AOSP Android12 InputManager.java](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-12.0.0_r1/core/java/android/hardware/input/InputManager.java), public `getMaximumObscuringOpacityForTouch()` mô tả giới hạn opacity **tổng theo UID**. Helper dùng nhánh API31+, fallback bảo thủ cho API26–30; compile public API36 thành công, không suy ra đã chạy mọi API/OEM. Công thức hai cửa sổ `1-(1-a)^2` có margin làm tròn; bốn plain-JVM tests thực chạy kiểm limit thường/thấp/zero/invalid, integration test single-flight còn chờ Robolectric.

Native verification/swap đồng bộ đang thực thi có thể hoàn tất trước khi cancellation có hiệu lực; UI đã hủy không nhận late callback. Không tuyên bố OS DNS hoặc native call có thể bị ngắt tức thì. Visual33ms là lịch yêu cầu, không phép đo điện dung/thời gian phần cứng.

## 6. Khôi phục test và CI không hạ chuẩn

- Giữ các assertions gốc: `PressureGaugeAndUiTest`, `TactileSafetyRobolectricTest`, `V2SubstrateAndFoldTest` byte-identical d373437. V220 chỉ thêm master=true ở hai fixture service vì mặc định mới opt-in; không giảm assert/count.
- Khôi phục `ZeroShizukuFlushCoordinatorTest` và thêm ca không được báo pulse khi không có Overlay/Plugin.
- Khôi phục đủ5 `TactileInstrumentedTest` methods và22 OS touch receipts + JNI delta gốc; chỉ thêm TestWatcher. Ba native methods của lớp LegacyNative nằm trong lớp gốc này, không bị xóa coverage.
- Giữ24 Gate Robolectric methods ×4 SDK =96; retarget launcher tests sang `VpnLauncherActivity`. Các kiểm tra “manifest không service” sai phạm vi được thay bằng **exact restored permission/component/signature** + **runtime Gate không start/init**, không bỏ assertion fail-closed/Back/HTTP/TTL.
- Source inventory: **277 unit dự kiến** =103 original +96 Gate +8 session +10 HTTP +48 integration +4 release metadata +4 extra no-pulse +4 opacity arithmetic. Trong đó251 Robolectric,26 plain JVM. Đây không phải kết quả277/277.
- Instrumentation **10/API31,35** chia pha rõ:5 VPN không Plugin/special grants, card replay39.2°C; sau đó mới cài Plugin/cấp quyền Tactile,5 tests gốc, warning replay39.2°C và host OS input/AFK/same-PID/foreground. Archive XML riêng rồi kiểm tổng; xóa output cũ để không đếm nhầm báo cáo stale. Thiếu/thừa/fail/skipped đều lỗi.
- Release audit build **hai** APK cùng identity CI tạm, kiểm compiled Core/Plugin manifest/NSC/static shortcut/signature/size/ABI/assets/alignment. CI identity không publish.
- Publish tương lai chỉ manual affirmative input trên tested main, đủ all-tier needs, existing PKCS12 và freshness check; tag mới chưa tồn tại, overwrite=false. Gửi lại bundled Wasm/capsule/pub byte-identical cho đường manual OTA, **không** tạo trust anchor/VNVC identity mới. v2.3.0 không bị retarget/reupload.
- Đã phát hiện/sửa tên step YAML chứa `:` chưa quote trong lượt kiểm local; thêm regression, rồi parse YAML thật lại thành công. Source-guard tests không thay thế GitHub Actions execution.

## 7. Kết quả thực chạy trên working tree

| Kiểm tra | Kết quả thực tế, giới hạn |
|---|---|
| `make validate` | **PASS source-only**: XML33 files, references/JNI18/scoped permissions/startup/inventory/workflow guards. Không compile Android resources. |
| Portable `make test` (cũng chạy trong `make check`) | **PASS** GCC C11/C++/BS1–11/zero-allocation/engine2536B≤8192/Wasm/assets; Node3962 checks; **51 Python tests** =14 report +6 inventory +23 APK-parser +8 workflow guards. Host metrics không phải M51. |
| Plain JVM | **26/26 PASS** (8 session +10 actual HTTP sockets +4 metadata/invalid-request inputs +4 opacity arithmetic), Kotlin2.1/JRE17; compile `-no-jdk` với public API36. Không gọi live IP/GitHub OTA hoặc giả một VPN để duyệt PASS. |
| Limited Kotlin compile | **30 production helper/Application/visual-overlay files +3 Plugin sources PASS**, public API36/coroutines thực. Có warning deprecated `unsafeCheckOpNoThrow`. **Không compile Activities/Fragments/services, TargetLauncher, ZeroShizuku coordinator, notification UI, R/resources/R8/JNI APK**. |
| Kotlin PSI | **72 Kotlin/Gradle files,0 syntax errors**; chỉ parse, không resolve AndroidX/R hay chứng nhận API interoperability. |
| Shell/Python/YAML/diff | Shell syntax, Python compile, YAML parse + manual/main/needs/tag/assets guard inspection và `git diff --check` **PASS** cục bộ. |
| `make check` đầy đủ | **BLOCKED/exit2**, sau portable checks: thiếu `javac`/full JDK/Gradle/SDK/NDK/CMake. Không biến portable PASS thành Android PASS. |
| KVM / release audit preflight | **BLOCKED/exit2**: KVM thiếu Gradle; APK audit thiếu javac. Không có instrumentation/APK audit nào chạy cho bản tích hợp. |
| Android unit/instrumented execution | **CHƯA CHẠY**251 Robolectric;277 unit tổng qua Gradle;10/API KVM + replays/host scenarios. Không có kết quả all-green mới. |
| Vật lý / live providers / OEM | **CHƯA KIỂM** M51, live IP/OTA TLS, actual routing/split tunnel, launcher pin, remote DocumentsProvider, battery-life/cooling/One UI survival. |

JRE17/Kotlin2.1/ECJ và public API36 jar chỉ nằm trong `.cache`; JUnit dựng từ upstream r4.13.2 (in `4.13.2-SNAPSHOT`), JSON-java từ tag20240303, genuine Hamcrest. Không dựng app/Android stubs để giả APK PASS. Các file/log local `build/reports/restoration-*` bị ignore, có thể không tồn tại ở phiên sandbox khác; source/tests/CI trong Git mới là đầu vào tái chạy.

## 8. Release v2.3.0 vẫn nguyên vẹn

Read-only recheck remote: tag `v2.3.0` vẫn trỏ `cd79f730e69b6b3a339fd111d9f7a9f686f58074`; release504726745 public/final, sole asset975066112 `ViNext-Tactile-Core-release.apk`,2,014,099B. GitHub-reported SHA256 vẫn `2fd078ec2c196153cb2628d7a2404d16ff10d07e58189915221be11e4fac4faa`; không khẳng định đã download/hash APK độc lập. Chưa thấy tag v2.3.1 tại lần đọc; pipeline sẽ kiểm lại trước bất kỳ publication nào được cấp phép.

Các run xanh cũ chỉ chứng nhận source cũ. Người dùng đã chấp thuận tạo PR/chạy một lượt CI cho source khôi phục và merge khi mọi kiểm tra đạt. Không tự retry/rerun/dispatch thêm, không bypass checks; chưa có chấp thuận publish. Không dùng PR5/6 đã merge để chứng nhận hoặc merge source mới.

## 9. PR7 — lượt CI tích hợp đầu tiên, KHÔNG đủ điều kiện merge

[PR7](https://github.com/BachDaThan/vinext-tactile/pull/7), commit `6026c9bc17f798865b0e4a1d10b372658166e26b`, [run52885385175/attempt1](https://github.com/BachDaThan/vinext-tactile/actions/runs/52885385175). Đây là lượt CI mới được người dùng duyệt; đã dùng đủ1/1, không retry/rerun.

| Gate thực chạy trong CI | Kết quả ở commit6026c9b |
|---|---|
| Tier1/native/VM/assets/Clang/source guards | **PASS**, job163724109282 |
| Build Core + Plugin debug / unit277 | Build thành công; **269 PASS,8 FAIL,0 skipped**, exact inventory đủ, job163724108375 **FAIL** |
| Hai APK release audit, CI identity tạm | **PASS**: Core2,139,388B; Plugin23,537B;2.3.1/vc8, compiled permission/component/NSC/shortcut/signature/4ABI/assets/alignment checks. Không production signing/publish. |
| KVM API31 | **PASS**, job163724323121:5 Gate không grants/Plugin +5 Tactile; cả hai replay39.2°C và host OS-input/same-PID/foreground checks theo script fail-closed |
| KVM API35 | **PASS**, job163724323172: cùng đủ10 cases/phases/replays/host checks |
| Release job | **SKIPPED** đúng manual guard; không tạo tag/release/APK production |

Tám lỗi unit gồm hai nhóm, mỗi nhóm chạy trên4 SDK:

1. `V220ThermalProtectionRobolectricTest.arrheniusWarningIsOneGentlePulseAndNotificationRespectsPermission`: expected hardcode2.2.0, actual đúng2.3.1. Bản sửa pending dùng `BuildConfig.VERSION_NAME` trong expected và vẫn assert toàn chuỗi; không đổi runtime quay về phiên bản cũ.
2. `TactileGateIntegrationTest.simultaneousPolarityPulsesCannotExceedTheTwoWindowBudget`: completion vẫn null sau40ms. Callback Handler đồng bộ chờ ViewRoot traversal barrier; callback thứ hai lại bắt đầu delay17ms tương đối sau callback đầu bị trễ. Bản sửa pending lên lịch hai asynchronous Message trên main ở start+16/start+33ms và removeViewImmediate trước nhả slot. Test **siết** deadline từ40 xuống33ms, assert chưa hoàn tất ở32ms và pulse trùng phải bị từ chối; teardown200ms chỉ sau assertions, không che failure.

Đối chiếu source [Robolectric4.14.1 ShadowPausedMessageQueue](https://github.com/robolectric/robolectric/blob/robolectric-4.14.1/shadows/framework/src/main/java/org/robolectric/shadows/ShadowPausedMessageQueue.java) chọn asynchronous message khi gặp barrier; [ShadowChoreographer](https://github.com/robolectric/robolectric/blob/robolectric-4.14.1/shadows/framework/src/main/java/org/robolectric/shadows/ShadowChoreographer.java) mô tả paused frame clock. Không tăng timeout hoặc bỏ test để kiếm xanh. Asynchronous ở đây là cơ chế scheduling trong UI của chính app, không bypass Gate/permission/CI/target input policy.

Kết quả CI trên6026c9b không tự chứng nhận bản sửa. Raw run-log download bị EOF ở host artifact ngoài allowlist; kết quả/test identity/stack và APK audit lấy từ completed jobs + structured check annotations, không bịa log tải được. Sau khi nhận báo cáo8 lỗi, người dùng đã duyệt push bản sửa và **thêm đúng một lượt PR CI**; chỉ merge nếu mọi gate đạt. Người dùng cũng đã được thông báo workflow main sẽ tự chạy sau merge theo cấu hình hiện có; không publish.

## 10. PR7 — CI2 sửa unit đạt, API35 focus vẫn chặn merge

Người dùng duyệt thêm đúng1 lượt PR CI, không retry, chỉ merge nếu all-green. Bản sửa được push fast-forward thành commit `99a98ba5b5e518e220ee9e5cf1ab67dc279bafde` trên cùng nhánh. Lượt [52895587534/attempt1](https://github.com/BachDaThan/vinext-tactile/actions/runs/52895587534) hoàn tất **FAILURE**.

| Gate | Kết quả đúng commit99a98ba |
|---|---|
| Tier1 | **PASS**, job163757851872 |
| Build Core + Plugin, unit inventory | **277/277 PASS,0 failures,0 skipped**, job163757852301. Hai nhóm8 lỗi của CI1 đã qua regression đầy đủ; không giảm277 executions. |
| Hai-APK release audit trong Tier2 | **PASS**, Core2,139,388B và Plugin23,537B;2.3.1/vc8; compiled permission/component/NSC/shortcut/certificate/4ABI/assets/alignment checks; CI-only identity, không publish |
| KVM API31 | **PASS**, job163757979325:5 Gate +5 Tactile, exact combined10/10, replays/host scenarios theo script |
| KVM API35 | **FAIL**, job163757979348: pha Gate4/5,0 skipped; `unverifiedShortcutStaysLockedEvenWithOverrideAndRealOsBack` không có focus. Pha Tactile/replays/host API35 **KHÔNG CHẠY** vì script dừng đúng lỗi pha1. Không mang API35 xanh của CI1 sang tính PASS cho source mới. |
| Release | **SKIPPED** theo manual guard, job163760319337 |

Bằng chứng failure trước teardown: scenario `RESUMED`, decor attached/shown/visibility0,1080×2400; `hasWindowFocus=false`, finishing=false, windowType1, flags0x81810100; InputDispatcher có `FocusedWindows:<none>`. Assertion8s tại `awaitFocusedGate` vẫn được giữ nguyên. Chưa chứng minh nguyên nhân gốc của lỗi focus chập chờn; không gọi nó là đã sửa chỉ vì CI1 từng xanh. Không ép focus/launch lại/increase-timeout/bỏ OS Back assertion để che lỗi.

Metadata checkout đã bị tái tạo ở base1dd1e82 sau bước xác nhận, khiến một lần push bị từ chối non-fast-forward. Đã fetch remote6026c9b, kiểm staged tree chỉ khác đúng3 code/test fixes + báo cáo, dựng lại **unpublished** commit với parent đúng và xác nhận tree hash trước/sau y nguyên. Push99a98ba là fast-forward; không hard-reset, không force-push/checkout/source overwrite và không tạo/đổi nhánh. Lần push bị từ chối không kích hoạt thêm CI.

Hai lượt PR CI được duyệt riêng đã dùng hết; không tự rerun/dispatch. **PR7 chưa merge**, không forced/admin/auto merge. Sau báo cáo CI2, người dùng yêu cầu rõ “coi rồi fix ... đưa lên nhánh để nó chạy test lại”: đã có ủy quyền cho bản sửa + lượt CI tiếp theo ở mục11; không hỏi lặp lại quyền này. Không duyệt retry tùy ý, bypass hoặc publication; v2.3.0 và production identity không bị đổi.

## 11. Bản sửa isolation cửa sổ cho lượt CI tiếp theo

**Phát hiện có bằng chứng source:** [AndroidX Test core1.6.1 — InstrumentationActivityInvoker](https://github.com/android/android-test/blob/axt_06_26_2024/core/java/androidx/test/core/app/InstrumentationActivityInvoker.java) luôn mở `EmptyActivity` trong `finishActivity()`, rồi gửi broadcast đóng facilitator bất đồng bộ. `ActivityScenario.close()` chờ Activity đích DESTROYED, **không chờ task/window facilitator đóng hẳn**; `RESUMED` của ca sau cũng không bảo đảm focus. Ca “Settings return” trước đây thực ra dùng chính EmptyActivity qua `moveToState`, không mở Settings thật. [Upstream commit ea2ea816](https://github.com/android/android-test/commit/ea2ea816594180ed12155d60f297d16864818f43) đã bỏ đường teardown EmptyActivity trên API30+, giữ cho API≤29. Đây là bằng chứng về đường teardown cần sửa, **chưa đủ chứng minh nó là nguyên nhân duy nhất của focus timeout CI2**.

Bản sửa nằm trong **androidTest/CI diagnostics**, không đổi focus flags/theme/approval/runtime của app:

- `useOwnedTask`: chỉ được remove khi `isTaskRoot` (fixture launch NEW_TASK|CLEAR_TASK); `finishAndRemoveTask()` trên main, chờ **DESTROYED + decor detached + task ID không còn trong appTasks** trong8s rồi mới đóng Scenario/unregister lifecycle observer. Kiểm tra cleanup thất bại vẫn làm test đỏ; nested `use` giữ nguyên lỗi test chính và suppressed cleanup errors. Không focus forcing, relaunch, retry hay tăng focus timeout.
- Cả ba Scenario của pha Gate dùng owned cleanup, gồm cả launcher đã HOME. Ca recreation vẫn assert override/approval reset; thêm focus assertions trước/sau recreate và sau quay lại. Sau đó bấm đúng nút Date Settings của production, chờ Settings giữ focus, gửi **OS BACK DOWN/UP thật**, rồi kiểm Gate trở lại RESUMED/focused và không khôi phục override/approval, không start Tactile. Không thay OS Back bằng callback.
- Diagnostic focus trước teardown bổ sung display/power/keyguard, lấy đúng block GateWindow thay vì chỉ18 dòng SystemUI đầu; full dumps lưu vào app cache và copy vào artifact khi lỗi. Tóm tắt chia nhỏ để không mất trường do logcat4KB/annotation2KB. Không coi dump sau cleanup là owner trước failure.

Diff cốt lõi (không phải toàn patch):

```diff
-ActivityScenario.launch<VpnGateActivity>(intent).use { scenario ->
+ActivityScenario.launch<VpnGateActivity>(intent).useOwnedTask { scenario ->
     awaitFocusedGate(scenario) // vẫn8s, phải có focus thật
-scenario.moveToState(Lifecycle.State.CREATED)
-scenario.moveToState(Lifecycle.State.RESUMED)
+// Bấm open_date_settings → đợi Settings focus → OS BACK DOWN/UP
+awaitFocusedGate(scenario)
```

| Kiểm tra mới thực chạy local | Kết quả và giới hạn |
|---|---|
| `make validate` | **PASS source-only**,33 XML/18 JNI, exact277 unit +10 instrumented source counts, không phải Android execution |
| `make test` | **PASS** native/C11/C++/BS1–11/Wasm/assets, Node3962, Python51; không phải đo M51 hoặc kiểm window focus |
| Kotlin2.1 PSI/JRE17 | **73 Kotlin/Gradle files,0 parser errors**; không resolve AndroidX/R, không compile APK |
| Shell/diff + production diff | `bash -n`, `git diff --check` **PASS**; production/native/Plugin không đổi so với99a98ba |
| Android/KVM local | **BLOCKED/exit2**, thiếu system Java/Gradle/SDK/ADB; JRE chỉ dùng cho PSI. Chưa chạy bản sửa trên emulator local |
| Raw CI2 log/artifact download | **Không tải được**, cả job log và artifact API35 đều EOF ở artifact hosts ngoài allowlist. Không có full dump CI2 để kết luận nhân quả chắc chắn |

Lượt CI mới được người dùng yêu cầu sẽ chạy từ corrective push trên đúng nhánh. Kết quả trước đó **không chứng nhận bản sửa này**; chỉ merge nếu mọi gate bắt buộc của đúng SHA xanh, không tính missing/skipped/unrun là PASS. Không release/tag/signing change.

## [HLM-CHECKPOINT]

- Nhánh Arena `arena/bda1193c-vinext-tactile`; parent bản sửa99a98ba; PR7 vẫn mở, chưa merge. Bản sửa owned-task isolation + Settings/OS-Back regression + pre-teardown diagnostic đã viết, chờ corrective push/CI được người dùng yêu cầu.
- Kiến trúc: đầy đủ Tactile + VPN riêng, config-only/lazy/opt-in;2.3.1/vc8, native/JNI/DSL/assets giữ baseline. Không đổi production để ép test focus.
- CI1/run52885385175/head6026c9b: unit269/277 (8FAIL), KVM31/35 và auditPASS. CI2/run52895587534/head99a98ba: **unit277/277, Tier1, cả hai APK audit và KVM31PASS**; KVM35Gate4/5FAIL do window focus; Tactile35/replays/host chưa chạy; releaseSKIPPED.
- Local lần sửa focus: portable/native/Wasm/Node3962/Python51PASS; source277+10/PSI73 lỗi0/shell/diffPASS. Android chưa chạy local; causal attribution cho CI2 còn giới hạn như mục11.
- Người dùng đã duyệt rõ fix+push để chạy CI kế tiếp. Không tự retry/bypass/merge khi đỏ/publish. Chỉ conditional merge sau all-green đúng head; automatic main CI sau merge đã được duyệt trước. v2.3.0/tag/APK và signing identity giữ nguyên.
