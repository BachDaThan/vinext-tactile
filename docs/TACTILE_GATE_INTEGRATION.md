# v2.3.1 — khôi phục Tactile, bổ sung VPN Gate

> **Trạng thái mới nhất xem mục9–14. Phần1–8 là ảnh chụp bằng chứng local trước CI:** đã khôi phục/tích hợp source; **chưa nghiệm thu Android ở thời điểm lập báo cáo**. Người dùng đã duyệt commit/push, tạo PR mới và **một lượt CI**, chỉ merge khi mọi kiểm tra đạt; không duyệt phát hành. Kết quả CI/merge tiếp theo được ghi tại PR, không suy ra từ bảng local này. Đếm source không phải test PASS.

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

## 12. CI3 PASS, PR7 đã merge; kết quả main riêng ở mục13

Bản sửa **75f07a02d0822c4a17ec261066c4fecc2a16506b**, parent99a98ba, đã push fast-forward lên đúng nhánh Arena. [Run52979442023/attempt1](https://github.com/BachDaThan/vinext-tactile/actions/runs/52979442023) **SUCCESS**, không rerun/retry/bypass. [PR7](https://github.com/BachDaThan/vinext-tactile/pull/7) đã merge thường với exact-head guard, **chỉ sau** kiểm tra structured results + OPEN/MERGEABLE/CLEAN trên đúng head.

| Gate trên75f07a0 | Kết quả CI3 đã kiểm |
|---|---|
| Tier1/job164034705023 | **PASS** |
| Unit/job164034704756 | **277/277,0fail,0skip**, complete, inventory_mismatches={} |
| Hai APK audit cùng job Tier2 | **PASS** Core2,139,388B + Plugin23,537B;2.3.1/vc8; CI-only identity, không publish |
| API31/job164035019763 | **5 Gate +5 Tactile =10/10,0fail,0skip**; required replays/host scenarios đạt theo fail-closed job |
| API35/job164035019848 | **5 Gate +5 Tactile =10/10,0fail,0skip**; required replays/host scenarios đạt theo fail-closed job |
| Manual release/job164038272020 | **SKIPPED** đúng guard, không tính là test PASS |

Cả hai API có đủ ba receipts `cleanup=destroyed/detached/removed` và `unverifiedShortcut=blocked overrideCannotBypass=true osBack=blocked`. Ca Settings/recreation thật cũng đã đạt trong inventory5 Gate; không tăng focus8s/bỏ OS Back. Đây là regression evidence cho đúng head, không chứng minh mọi emulator/OEM sẽ không bao giờ mất focus, cũng không khôi phục được full dump CI2 bị chặn tải.

Merge commit **3f40d3fb4aa368f6364f8b084406e344d21db3fd**. Đã đối chiếu merge tree bằng đúng tested tree `eaaba60db60c7ee693af1f5d67baa0ff46577d05`; không đổi nhánh local, không xóa/rename branch. Main đã chuyển sang merge commit, **không** có nghĩa tag v2.3.0 bị chuyển.

Workflow push-to-main hiện có tự khởi chạy [52980739786/attempt1](https://github.com/BachDaThan/vinext-tactile/actions/runs/52980739786), head3f40d3f/eventpush, đã được người dùng biết/chấp thuận trước merge. **Đã kết thúc CANCELLED do API31 vượt40 phút**, không phải main all-green; không có rerun/dispatch/cancel do agent thực hiện.

| Gate main3f40d3f | Trạng thái đã đọc riêng, không lấy PR thay thế |
|---|---|
| Tier1/job164039003191 | **PASS** |
| Tier2/job164039002529 | **277/277,0fail/skip** + real Core2,139,388B/Plugin23,537B audit **PASS** |
| API35/job164039472040 | **5+5=10/10,0fail/skip**, complete + cleanup/OS Back receipts, job **PASS** |
| API31/job164039472018 | **CANCELLED/timeout40m**; log người dùng bổ sung xác nhận **10/10 + cả hai replay + host PASS**, sau đó kẹt tại **Terminate Emulator**; xem mục14 |
| Main workflow tổng/release job | **CANCELLED**; release/job164059065456 **SKIPPED**, không manual publish |

Kết quả PR CI/merge và trạng thái main riêng ghi tại [comment8256499450](https://github.com/BachDaThan/vinext-tactile/pull/7#issuecomment-8256499450). Watcher chỉ đọc đã thoát exit1 sau khi run bị hủy bởi giới hạn thời gian; không tự chạy lại workflow. Kết quả main không được thay bằng PR green.

Recheck read-only sau merge: v2.3.0 vẫn trỏcd79f730e69b6b3a339fd111d9f7a9f686f58074; release504726745/sole asset975066112,2,014,099B, GitHub digest `2fd078ec2c196153cb2628d7a2404d16ff10d07e58189915221be11e4fac4faa` nguyên vẹn; không tải/hash asset độc lập. Không có tag v2.3.1, không publication/production signing change. Phần báo cáo kết quả sau run này **chỉ cập nhật local**, không push một result-only commit để sinh thêm CI.

## 13. Main API31 timeout — bằng chứng trước khi nhận log bổ sung (đã cập nhật ở mục14)

Sau khi người dùng hỏi lại trạng thái, đã đọc run/job/check annotations hoàn tất: [run52980739786](https://github.com/BachDaThan/vinext-tactile/actions/runs/52980739786) **CANCELLED**; [jobAPI31/164039472018](https://github.com/BachDaThan/vinext-tactile/actions/runs/52980739786/job/164039472018) có lỗi chính xác **“The job has exceeded the maximum execution time of 40m0s”** và **“The operation was canceled.”** Action KVM hai pha bị canceled; job chạy40m3s. Đây không phải bằng chứng đã tái phát assertion focus8s API35.

Structured annotations API31 có **5 Gate +5 Tactile =10/10,0hard_failures,0skipped,complete=true** và cleanup/OS-Back receipts. Tuy nhiên combined inventory được in **trước** replay Tactile39.2°C/host script/thu log và action emulator teardown. Không có full log để xác nhận chính xác đã kẹt tại replay, host command, thu log hay tắt emulator; không khẳng định các phần đó đã FAIL hoặc đã hoàn tất. Không gắn nhãn “chỉ hạ tầng/ứng dụng vô can”. Unit277, native/audit và API35 vẫn PASS như bảng riêng.

Đã thử read-only cả raw job log và artifact `tier3-kvm-api-31-results` (artifact18337534753,20,254B, không expired). Cả hai download đều **EOF tại artifact hosts ngoài allowlist**, raw job log0bytes; GitHub job web chỉ cho annotations và báo log cần đăng nhập/raw view. Không có full raw log/artifact được tải. Không yêu cầu credentials hoặc đổi kết nối GitHub vì API/auth vẫn hoạt động. Cần phần cuối log action hoặc artifact người dùng đính kèm để xác định đúng command/teardown đang chặn; chưa viết/push bản sửa dựa vào suy đoán.

Upstream runner source có `killEmulator()` gọi `adb emu kill` không đặt deadline; script repo cũng còn những lệnhADB/replay không deadline. Đây là **các điểm có thể chặn cần phân biệt bằng log**, không phải bằng chứng quy kết root cause của run này. Không tăng timeout40m, bỏ test/assertion hoặc tự rerun để tìm xanh. Chưa được cấp thêm CI sau corrective push đã dùng.

Cập nhật này chỉ là báo cáo local + trạng thái PR comment; **không source change/commit/push/new CI/release**.

## 14. Log người dùng chốt teardown emulator — snapshot trước corrective push054a8f6

Người dùng đã dán đầy đủ log action sau yêu cầu ở mục13. Đuôi log có thứ tự rõ:

```text
OK (1 test)                    # replay Tactile39.2°C
[Tier3:host] ... hard_failures=0 skipped=0
KVM API31: ... both independent 39.2C replays ... PASS; hard_failures=0 skipped=0
Terminate Emulator
Error: The operation was canceled.
```

**Kết luận được cập nhật:** 10 test chính, hai replay và host-input/AFK/same-PID/foreground checks đều hoàn tất. Job bị kẹt **sau payload, trong teardown của action**, không phải thiếu replay/host hoặc tái phát focus8s. Trạng thái GitHub của main vẫn là **CANCELLED**, không sửa báo cáo thành SUCCESS chỉ vì các assertions đã qua.

[Upstream emulator-manager.ts](https://github.com/ReactiveCircus/android-emulator-runner/blob/v2/src/emulator-manager.ts) gọi `killEmulator → adb emu kill → await exec.exec(...)` không đặt deadline. [main.ts](https://github.com/ReactiveCircus/android-emulator-runner/blob/v2/src/main.ts) chờ nó sau khi custom script đã xong. **Nguyên nhân pipeline kéo tới40m là teardown phụ thuộc vô hạn vào console này.** Chưa kết luận nguyên nhân nội bộ khiến console không trả lời; các warning ColorBuffer không tự chứng minh app hỏng hoặc là nguyên nhân hang.

### Bản sửa tại thời điểm trước push; kết quả sau đó ở mục15–16

- Thay action sở hữu shutdown bằng `scripts/run_owned_emulator.py` (Python stdlib/Linux). Cài đúng system image bằng setup SDK hiện có; AVD tạm riêng; giữ API31/35, pixel_6, google_apis/x86_64, KVM bắt buộc,3072MiB/2cores và flags GPU/animations như trước. Không đổi default keyboard theo action cũ.
- Tự `Popen(start_new_session=True)` emulator thật, lưu PID/PGID của chính nó. Giữ leader bằng `waitid(WNOWAIT)` tới cuối để tránh PID reuse. Không `adb emu kill`, kill-server, pkill hoặc dò/kết liễu emulator khác theo tên/port. Kiểm port rảnh và actual SDK đúng matrix trước khi chạy payload.
- Teardown trực tiếp kernel SIGTERM với grace2s, rồi SIGKILL tối đa2s nếu còn live member, kiểm group đã quiet và reap leader. Escalation được ghi `forced=true` + warning, không giả test status; không đóng/reap được là lỗi. Stop idempotent; không signal lại PID đã reap. Child stdout/tee được drain hữu hạn khi shell đã xong.
- Boot deadline300s, payload deadline1200s, command setup hữu hạn; đây là giới hạn fail-closed, không retry. **Job vẫn40m, focus vẫn8s**. Chạy đúng `bash scripts/run_kvm_tests.sh` một lần; app/native/instrumentation/payload/replays/host source không đổi.
- Giữ test failure/cancellation là nonzero. Signal handler chỉ ghi yêu cầu, không ném exception đúng khe Popen/ownership; wait-loop hủy rồi finally cleanup. Phát hiện emulator chết trước teardown là lỗi. Ghi `emulator-console.log`, `emulator-runner.log`, `emulator-lifecycle.json` vào artifacts; thiếuKVM/SDK không ghi device PASS.
- Thêm16 regression chạy **process/session/signal Linux thật**: status0/nonzero, TERM/KILL, descendant sống sau leader, PID pin/reap/idempotence, không giết group khác, deadline/cancel, stdout drain và emulator-process death. Không fake SDK/ADB/emulator để duyệt device PASS. Make/Tier1 chạy các test này; workflow guards10 cases chống quay lại unbounded action, tăng40m, bỏ API/ownership/payload.

Diff workflow cốt lõi:

```diff
-uses: reactivecircus/android-emulator-runner@v2
-# custom script xong vẫn chờ console shutdown vô hạn
+python3 scripts/run_owned_emulator.py --api ${{ matrix.api }}
+# payload y nguyên; finally stop/reap đúng group, deadline hữu hạn
```

| Kiểm tra bản sửa mới thực chạy | Kết quả / giới hạn |
|---|---|
| `make test` | **PASS** native/BS1–11/Wasm/assets + Node3962 + **Python69** (14report+6inventory+23APK-parser+10workflow+16process lifecycle) |
| `make validate` / exact Android source inventory | **PASS source-only**,33XML/18JNI, vẫn277unit +10instrumented; không phải Android execution |
| Real YAML parse / Python / shell / diff | PyYAML6.0.3 parse thật + py_compile/bash-n/git-diff-check **PASS** |
| New owned runner local preflight | **BLOCKED/exit2** do không có /dev/kvm; lifecycle JSON có tests_exit_code=null/cleanup=null/result=failure, không giả emulator PASS |
| App/native/device payload diff | Không đổi so với75f07a0; không chỉnh Gate, approval/permission, Native/JNI/assets, run_kvm_tests hay host-input assertions |
| SDK/KVM runner end-to-end mới | **CHƯA CHẠY**. Host process regressions không chứng nhận Android boot/interoperability; cần CI mới được người dùng duyệt |

Đã đối chiếu source ADB daemon Linux tách `setsid()` riêng; cleanup không dừng ADB server. Ba edge-review cho thay đổi này: **lifecycle/cancellation/PID reuse**, **console mất phản hồi hoặc emulator chết**, **scope quyền/KVM/foreign-process isolation**. Không gọi bản runner mới all-green bằng kết quả runner cũ.

Cùng nhánh Arena, HEAD/remote vẫn75f07a0; main3f40d3f. Không còn PR mở thực tế ở lần query read-only; PR7 đã merge, nên corrective push tiếp cần PR kế tiếp **từ cùng nhánh**, không đổi/tạo nhánh. Chưa có push/CI mới sau khi người dùng đưa log. Người dùng đã chọn `approve_ci_conditional_merge`: duyệt corrective commit/push, mở PR tiếp theo trên cùng nhánh và **1PR CI**, chỉ merge sau mọi gate đạt; đã rõ main CI tự chạy sau merge. Không tự retry/bypass/release/tag/signing change.

Trước corrective push, snapshot lại tái tạo Git HEAD ởbase1dd1e82. Guard dừng **trước commit/push/CI**; đã stage toàn tree, fetch remote75f07a0, kiểm source trùng remote ngoại trừ đúng8 file sửa chủ đích, rồi CAS update-ref về75f07a0. Staged tree hash giữ nguyên; không reset/checkout/force-push/ghi đè source. Tool cache bị loại khỏi snapshot; đã tải lại parser YAML và chạy lại toàn bộ portable/source checks PASS trên tree bảo toàn.

## 15. Đóng lifecycle fix: PR8 + main đều SUCCESS, không phát hành tự động

Corrective commit **054a8f67a80461e8351c7ca686b1c90503f99e44** đã normal-push trên cùng nhánh, [PR8](https://github.com/BachDaThan/vinext-tactile/pull/8) merge có điều kiện thành **3612c4415e355127e5169b14a489c820dbe51e87**. Tested PR merge85ac44c7 và main3612c441 có cùng tree **bf94048e1b45b8c94489cd0c04c203b2ba67dba0**. Không đổi nhánh/force-push/bypass.

| Evidence thực đọc qua GitHub run/jobs/check annotations | PR CI53001891846/attempt1 | Main CI53003200510/attempt1 |
|---|---|---|
| Overall /4mandatory jobs | SUCCESS /4SUCCESS | SUCCESS /4SUCCESS |
| Unit /2real APK audits, CI-only signing | 277/277,0fail/skip/inventory mismatch; auditPASS | 277/277,0fail/skip/inventory mismatch; auditPASS |
| API31 /API35 | 10/10 mỗi API; job6m06s /6m16s | 10/10 mỗi API; job6m46s /6m24s |
| Production publish | SKIPPED, chưa được duyệt ở giai đoạn này | SKIPPED, chưa được duyệt ở giai đoạn này |

Cả4job KVM xác nhận **SIGKILL sau TERM grace, group quiet, leader reaped**, không miễn test failure. Thời gian bảng là toàn job, không phải số đo riêng teardown. [PR verification](https://github.com/BachDaThan/vinext-tactile/pull/8#issuecomment-8260133185), [main verification](https://github.com/BachDaThan/vinext-tactile/pull/8#issuecomment-8260343316). Một raw-log fetch vẫn EOF tại results-receiver; full lifecycleJSON không tải độc lập. Main cũ52980739786 vẫnCANCELLED, không đổi thànhPASS.

## 16. Manual release mới bị Maven429; sửa provisioning SDK test ở local

Người dùng sau đó duyệt `authorize_v231_release → approve_one_v231_release`: **1workflow manual đầy đủ**, chỉ publish v2.3.1/Core+optionalPlugin+existing OTA assets/Latest khi mọi gate đạt, cùng signing identity, không retry hoặc chạm v2.3.0. Đã dispatch đúng1run [53069042705/attempt1](https://github.com/BachDaThan/vinext-tactile/actions/runs/53069042705), head3612c441. **OverallFAILURE**: Tier1PASS, cả API31/35PASS10/10 (4m53s/4m56s), Tier2 **26PASS/251failures/0errors/0skipped** trên277records/14XML; APK audit bằng khóaCI-only vẫnPASS. Production job164334203415 **SKIPPED, chưa ký/upload**, không có tag/release v2.3.1. [Report đầy đủ](https://github.com/BachDaThan/vinext-tactile/pull/8#issuecomment-8270212217). Secret-metadata query ở sandbox bị403; không suy ra khóa sai/thiếu vì job ký chưa chạy. Không yêu cầu/đọc giá trị secret, không tạo/đổi khóa.

**Root có log trực tiếp:** `MavenArtifactFetcher` ném `AssertionError` do tải JAR `android-all-instrumented` bị **HTTP429** từ Maven Central (11/14/15-i7 xuất hiện trong full log người dùng). `check_android_results.py` tổng hợp đúng, không phải nguồn lỗi. `errors=0`, `incomplete=false`, `inventory_mismatches={}` chỉ nói về kiểu record/inventory; **không biến251setup failures thành testPASS**.

Đã đối chiếu đúng [Robolectric4.14.1 commit2659448b](https://github.com/robolectric/robolectric/tree/2659448b30bee335f909557629d555bbe3d43495): `MavenDependencyResolver` mặc định dùng `.m2/repository`, khác artifact cache của `setup-gradle`; `LegacyDependencyResolver`/`LocalDependencyResolver` hỗ trợ directory offline và ném lỗi nếu thiếu JAR, không fetch fallback. `SandboxManager` dùng max-supported SDK35 cho compile resources, `AndroidTestEnvironment.loadAppPackage_measured` gọi `compileSdk.getJarPath()`: vì vậy test runtimeAPI26 vẫn có thể cần JARAndroid15, **không phải tự đổi runtime test thành API35**.

Bản sửa local mới, **chưa commit/push/CI**:

- Giữ library4.14.1; stage đúng5SDK trong `DefaultSdkProvider`: API26=`8.0.0_r4-robolectric-r1-i7`,30=`11-robolectric-6757853-i7`,31=`12-robolectric-7732740-i7`,34=`14-robolectric-10818077-i7`,35=`15-robolectric-12650502-i7`. Không lọc `enabledSdks`, đổi `@Config` hoặc hạ coverage.
- Mỗi SDK có **một resolvable/non-consumable/non-transitive Gradle configuration riêng**; không dồn5version cùng module vào1configuration rồi bị conflict resolution chỉ giữ version cao nhất. JAR là Gradle dependency thông thường, vào `caches/modules-2` do setup-gradle hiện có quản lý, không thêm cache chồng lên signing/project build hoặc mirror khác.
- `prepareRobolectricSdks` dùng `Sync` vào riêng `android/app/build/robolectric-sdks`, bỏ stale files; yêu cầu đủ đúng tên5JAR, readable/nonempty, ZIP mở được và có Activity/Build classes. Đây là sanity validation của artifact Gradle, **không tuyên bố độc lập xác thực upstream SHA256**.
- Test task luôn `dependsOn` preparation, đặt `robolectric.offline=true`, `dependency.dir` local, `usePreinstrumentedJars=true`. **Không cache/reuse kết quả unit tests** (`upToDateWhen=false`, `doNotCacheIf=true`); chỉ cache dependency.
- CI prefetch trước test, deadline **6m +TERM/KILL30s**, pipefail+tee và annotate log riêng. Thiếu SDK/repository không dùng được thì dừng; exact inventory checker vẫn fail-closed nếu chưa có test. Không retry workflow/test, bỏ gate, fakeSDK hay fetch framework từ trong test.
- Giữ unit execution20m/task12m/job35m, KVM40m/focus8s/API31+35, app/native/JNI/assets/device payload và **toàn bộ production-release job byte-identical** so với054a8f6. Thêm6mutation groups:16workflow-contract tests tổng cộng, chặn mấtSDK, collapse versions, archive/inventory bỏ sót, network fallback/cached test results, timeout/status/order/diagnostic regression.

| Validation local bản sửa provisioning | Kết quả / giới hạn |
|---|---|
| `make validate` | PASS source-only,33XML/18JNI; inventory vẫn277unit+10instrumented |
| `make test` | PASS native/BS/Wasm/assets, Node3962, Python75=14report+6inventory+23APKparser+16workflow+16real process tests |
| Đối chiếu5JAR version + local-resolver semantics | PASS trên source upstream thật tại immutable2659448b; không phải execution Robolectric |
| Real PyYAML6.0.3 parse /bash-n mọi run block /Pythoncompile /diff | PASS;35m/40m/API31+35/manual-only-release giữ nguyên |
| GradleKotlinDSL/preparation cold+warm/277Androidunit mới | **NOT RUN**: sandbox thiếu Java/javac/Gradle/AndroidSDK; không có real framework JAR được tải/chạy local, không giảAndroidPASS |

**Giới hạn:** cache giảm việc tải lại và tách lỗi provisioning khỏi assertion, nhưng không bảo đảm Maven không bao giờ429. Cold cache vẫn cần repository khả dụng; nếu upstream tiếp tục chặn thì preparation phảiFAIL trong deadline, không được coi làPASS. Thiếu phép chạy thực tế nên chưa gọi bản sửa mới là CI-green. Ba edge-review: không thêm Activity/coroutine/runtime leak (runtime source không đổi); mất mạng ở preparation bị chặn trước test, test resolver không fallback; cache chỉ chứa SDK public, không cache/đổi keystore hoặc quyền Android.

Người dùng đã chọn **`authorize_robolectric_provision_fix_delivery → approve_pr_main_release_once`**: duyệt commit/push bản sửa trên cùng nhánh, PR mới và **1PR CI**; chỉ merge khi mọi mandatory gate xanh, theo dõi **main CI tự động**, sau đó **1manual full release workflow** trên main sau fix để ký khóa hiện có/publish v2.3.1+Latest. Tổng3workflow; dừng nếu bất kỳ gate/khóa ký lỗi, không tự retry/bypass/ghi đè v2.3.0. Đây là approval mới cho fix mới, không tái dùng allowance53069042705 đã thất bại.

## [HLM-CHECKPOINT]

- Nhánh cố định `arena/bda1193c-vinext-tactile`, HEAD/remote054a8f6; main3612c441. PR8 đã merge bình thường sau PR53001891846PASS, automatic main53003200510PASS; không xóa nhánh/đổiv2.3.0. API31+35 teardown mới đã có evidence thật quiet/reaped.
- Manual-release allowance **1/1 đã dùng** bởi53069042705/attempt1/FAILURE. Tier2Maven429:26PASS/251FAIL; KVM cả2API10/10PASS, production sign/publishSKIPPED. Không tag/releasev2.3.1; secret readiness chưa được chứng minh. Không retry/bypass/publication sau failure.
- Full log mới xác nhận cả11/14/15 framework JAR bị429, parser đúng. Fix mới local ở5files: workflow, app Gradle, workflow checker+16mutation tests, report này; **chưa commit/push/new CI**. Runtime/native/device assertions và release job không đổi.
- Kiến trúc mới:5SDKconfig tách riêng → Gradle artifact cache → Sync/check5JAR → mandatory offline local SDK resolver; unit results phải chạy mới. Cold upstream failure vẫnFAIL, không promise outage bypass.
- Local portable/source checksPASS (Node3962/Python75/native,277+10source/YAML/shell/upstream versions). **Gradle/Android run của fix mới NOT RUN** do toolchain sandbox thiếu; cần CI thật sau approval.
- Đã duyệt `approve_pr_main_release_once`: tiếp theo commit/push cùng nhánh +1PR CI → merge chỉ all-green → main CI tự động →1manual full release workflow nếu main xanh. Tổng3workflow được duyệt; dừng ở bất kỳ failure, không auto retry, không đổi signing identity/v2.3.0. Snapshot kiểm chứng local ở trên là trước corrective push mới.
