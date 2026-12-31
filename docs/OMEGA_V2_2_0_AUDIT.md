# Kiểm toán nâng cấp ViNext Tactile v2.2.0

> **Audit lịch sử v2.2.0.** Baseline chức năng được merge ở `d373437b90a95f6f50acc1cfa43c9fb9320adc09`. v2.3.1 đang phục hồi UI/service/IPC và tests từ baseline này, với Gate bổ sung độc lập; xem [integration record hiện tại](TACTILE_GATE_INTEGRATION.md). Các trạng thái PR/CI/chưa merge/chưa publish và ngân sách chạy bên dưới là timeline lịch sử, không phải chấp thuận hoặc kết quả kiểm chứng code v2.3.1.

> **Nguồn trạng thái hiện tại: [checks của PR#5](https://github.com/BachDaThan/vinext-tactile/pull/5/checks).** Mốc cff5a16/run52411350177 đã FAIL ở counter19/22, không dùng run xanh cũ thay kết quả head. Đợt cuối được cấp phép đúng1 vòng mới để kiểm từng receipt OS→View→JNI và insets/state sau wake; kế hoạch, bằng chứng và giới hạn ở đầu báo cáo, kết quả cuối trong mô tả/comment PR#5 để không push thêm gây vòng CI thứ hai. Agent chưa merge main hay phát hành APK.

## PR#5: đối chiếu từng OS sample với native, vòng cuối được cấp phép

### Chẩn đoán trước khi viết code

- Run52411350177/cff5a16: API35 nhận đủ callback View theo assertion cũ nhưng `totalEvents` chỉ tăng19; API31 tăng22. Không có danh tính/timestamp từng mẫu trong log cũ nên **không thể chỉ ra hồi tố chính xác3 mẫu nào**. Rect edge-to-edge khác nhau là dữ liệu geometry, chưa phải bằng chứng InputDispatcher chặn/gộp mẫu; đặc biệt điểm cũ250..418/800 không tự nhiên nằm ở cạnh1080×2400.
- C11 `vt_engine_process_touch_vsync` trả về Zero-Drain **trước** `total_events++` khi cfg.screen_on=false; safe-zone status/nav trả về **sau** counter. Vì vậy totalEvents không phải bộ đếm mọi lần gọi JNI, và19/22 có thể là22 lần vào engine với3 lượt screen-off bypass. Không thay semantics counter để làm xanh.
- Fixture cũ chỉ đợi PowerManager/display/window-ready sau KEYCODE_SLEEP/WAKE, chưa đợi service nhận ACTION_SCREEN_OFF/ON và công bố poll mới với native.zeroDrain tương ứng. Broadcast/lifecycle có thể chưa đồng bộ; cần kiểm tra production state, không gọi setScreenOnSafe(true) trong test để ép đúng.

### So sánh thuật toán trước code

| Phương án | Ascetics: CPU/RAM | Expansionists: nhiệt/pin | Wardens: treo/độ đúng | Synthesists / quyết định |
|---|---|---|---|---|
| A: chỉ đổi250/800 thành hằng tọa độ giữa màn, tăng sleep | Nhẹ nhưng vẫn phụ thuộc thiết bị | Không đồng bộ service sau wake | Không phân biệt batch/extra gesture/Zero-Drain; counter tổng vẫn mơ hồ | Loại khi đứng riêng |
| B: giảm22, gọi thẳng JNI, tắt GuardPlugin hoặc tự bật native screen-on | Rẻ nhưng bỏ pipeline | Đổi hành vi/phạm vi kiểm chứng | PASS giả, vi phạm yêu cầu | Loại |
| C: đổi C counter để tính cả Zero-Drain hoặc lặp lại event bị thiếu | Đụng native hot path không cần | Phá ý nghĩa screen-off/nhân đôi input | Che mẫu bypass, không chứng minh22 OS samples duy nhất | Loại |
| D: insets→screen-safe rect có margin; real frame + một mẫu đang chờ; receipt định danh time/action/downTime và đo native pre/post trên main; đợi service/native screen state thực | Chỉ test:22 records hữu hạn, mỗi wait có deadline; không thêm thư viện | Không đổi APK/runtime/thermal/polling | Fail ngay đúng seq, không retry/ignore native thiếu; vẫn GuardPlugin thật | **Chọn D** |

### Phạm vi và cách ghi kết quả

Giữ103/36 Robolectric,5+1 instrumentation mỗi API31/35,22 OS injections và kiểm JNI không nới. Chỉ sửa test/diagnostic và thêm native unit regression dùng engine thật để chứng minh ý nghĩa counter, không mock app hay đổi production. Lấy WindowInsets system bars/display cutout/system gestures/mandatory gestures và vị trí View/decor trên screen, chọn đường đi ở phần giữa safe rect. Đợi native Zero-Drain=true sau sleep, rồi poll service mới/native=false sau wake trước baseline. Trước mỗi mẫu đợi frame thật; chỉ gửi mẫu sau khi mẫu trước đã có receipt đúng danh tính và native delta=1. Log từng mẫu gồm raw/local XY, action/time/downTime/history, native pre/post/zeroDrain và poll counter; extra callback không được dùng để bù mẫu thiếu.

Người dùng cấp phép **đúng1 vòng cuối mới**: push sửa PR một lần, chỉ dùng run pull_request/synchronize đó; không dispatch/rerun/push thêm sau kết quả. Kết quả cuối ghi vào mô tả/comment PR#5, không lấy run lịch sử làm xanh head. Chưa có Java/Gradle/SDK/KVM local; portable và syntax không thay runtime CI.

### Kiểm local trước push đợt cuối

- Native unit dùng engine C thật tái hiện22 lần gọi với3 Zero-Drain +19 counted, đồng thời chứng minh safe-zone bypass vẫn tăng counter. Đây là kiểm semantics counter, **không phải bằng chứng3 timestamp lịch sử thực sự rơi ở nhánh này**.
- `make validate` PASS **0,067s**; `make test` PASS **9,020s**, BS-1..11/zero-allocation/engine2536 B/Node3962/ABI C11+C++ cùng **14 report/annotation regressions +11 APK-parser regressions**. Log tạm `build/reports/final-touch/local-validation.log`; không phải benchmark M51.
-41 Kotlin files parse sạch (không phải compile); shell/Python/YAML,103/36/5+1,main-only/all-tier release guards PASS. Không có Java/Gradle/SDK/adb/KVM local. Không đổi code production Android/Plugin/native, assets, Gradle hoặc workflow.
- Logs `[v220-touch]` có budget độc lập26 dòng đủ22 receipt +geometry/native-ready, mỗi dòng≤2000 ký tự và escape; full log giữ trong artifact. Regression bảo đảm đủ cả seq1..22, giới hạn flood, và stdout `hard_failures=0` không thể ghi đè XML failure/count. Tất cả assertions22 gốc giữ, thêm22 receipt duy nhất vànativeDelta=1 từng mẫu; không resubmit event thiếu.

## PR#5: sửa tiền điều kiện màn hình/focus, đúng1 vòng mới (2026-12-28)

### Bằng chứng trước khi sửa

- [PR run52327683148](https://github.com/BachDaThan/vinext-tactile/actions/runs/52327683148), head `bdee5a4`, **FAILURE**: Tier1 PASS, Robolectric103/103 (V22036/36,0 lỗi/skip) và Release Audit PASS, KVM31 PASS; **KVM35 FAIL** tại assertion `Touch window must own focus before OS injection`. Đây không phải regression attach Auto-Eco ở Tier2; Android/NDK/APK build của KVM35 đã PASS.
- Annotations không có dump WindowManager/Power/Activity tại thời điểm focus mất. Log/artifact download từ máy chủ lưu trữ ngoài GitHub trả EOF trong sandbox; không suy đoán cửa sổ/dialog cụ thể, không gọi đây là lỗi emulator ngẫu nhiên đã được chứng minh.
- `ActivityScenario` core1.6.1 chỉ đợi lifecycle, không hứa wake/unlock hoặc window focus. `android-emulator-runner@v2` gửi MENU một lần sau boot rồi bỏ ngỏ thời gian build/setup; AOSP API35 có mặc định screen-off60s, stay-on=false. Script cũ còn `dumpsys battery unplug`, nên không thể dựa vào trạng thái cắm sạc giữ sáng. Test thiếu hợp đồng **interactive + unlocked + resumed + attached/visible + real window focus**, không chỉ thiếu thời gian chờ.
- Không có bằng chứng lỗi production service/ripple từ assertion trước injection này; không thay thermal/permission/overlay runtime để làm xanh.

### So sánh trước khi viết code (bốn góc nhìn)

| Phương án | Ascetics: CPU/RAM | Expansionists: nhiệt/pin | Wardens: treo/độ đúng/input | Synthesists: tích hợp/quyết định |
|---|---|---|---|---|
| A: tăng sleep/timeout hoặc retry test tới xanh | Thời gian CI lớn, không xác định | Không sửa tiền điều kiện display | Có thể vẫn chờ cửa sổ bị khóa; retry che race | **Loại**, không rerun mù |
| B: bỏ assert focus, dispatchTouchEvent trực tiếp, ép callback focus hoặc tắt GuardPlugin | Rẻ nhưng không kiểm OS | Không kiểm hệ thống thật | Vượt InputDispatcher, mất yêu cầu22 OS samples/JNI | **Loại** |
| C: thêm SHOW_WHEN_LOCKED/TURN_SCREEN_ON/wakelock vào Activity production | Thêm trạng thái runtime | Thay pin/khóa màn hình người dùng không cần thiết | Che setup CI bằng thay sản phẩm | **Loại** |
| D: fixture CI lưu/khôi phục timeout màn hình, wake/unlock thật; test đợi hợp đồng đầy đủ hữu hạn, chủ động sleep/wake để regression và giữ22 mẫu OS + JNI; dump khi fail | Poll chỉ trong test, deadline hữu hạn; không thư viện mới | Timeout chỉ trên emulator, restore khi thoát; KEEP_SCREEN_ON chỉ View test | Fail-closed, không tắt service/quyền/kiểm tra; có bằng chứng state, focus, event receipt | **Chọn D** |

### Kế hoạch kiểm chứng và ngân sách

Giữ nguyên5 tests instrumented +1 replay39,2°C trên mỗi API31/35,103/36 gate Robolectric, toàn bộ Tier1 và release audit. Chủ động dùng KEYCODE_SLEEP trong ca cảm ứng để xác nhận state chưa sẵn sàng; wake/dismiss keyguard qua shell, đợi thật trước khi inject22 SOURCE_TOUCHSCREEN samples. Không tự đặt `hasWindowFocus`, không dùng requestFocus của View thay focus hệ điều hành.

Người dùng cho phép **đúng1 vòng mới**. Vì PR đang mở, chỉ push một commit sửa sẽ tự kích hoạt `pull_request/synchronize`; lượt đó tính1/1, không dispatch/rerun thêm. Sau kết quả chỉ cập nhật mô tả/comment PR (không push thêm tài liệu hoặc code để tránh tạo vòng thứ hai). Local chỉ có native/Python/Node, không có JDK/Gradle/SDK/KVM; không ghi portable/static PASS là Android PASS. Trước khi push sẽ ghi kiểm local dưới mục này; bằng chứng Android cuối xem link checks/comment PR#5.

### Bản vá đã kiểm local trước push

- `TactileInstrumentedTest`: wake/unlock trước và sau mỗi ca; `TouchWindowState` lấy PowerManager/KeyguardManager/lifecycle/focus/attachment/visible bounds thật, chờ hữu hạn12s. Trong ca thermal+touch, xác nhận trước sleep, thực hiện KEYCODE_SLEEP, assert state không-ready, đánh thức/mở keyguard, đợi focus lại rồi inject đủ22 mẫu gốc. Có assertion toàn bộ tọa độ trong View, đủ22 receipt và JNI,0 genuine drop/watchdog; log4 pha có API thực tế. Không gọi focus/attach callback hoặc listener trực tiếp.
- `run_kvm_tests.sh`: lưu setting screen-off timeout (hoặc trạng thái chưa đặt), đặt tạm tối đa chỉ trên emulator rồi restore trong EXIT cleanup (mỗi lệnh cleanup/diagnostic hữu hạn). Battery unplug và ngưỡng nhiệt không đổi. ERR trap giữ nguyên exit failure, không rerun; lấy dump WindowManager/Power/Activity và tag log instrumentation. Dump sau teardown được ghi rõ không phải snapshot tại assertion; assertion mang last-state thật ngay trước failure.
- Annotations focus là notice bị giới hạn20 dòng/2000 ký tự, escape `%`/newline; không tham gia result gate. Hai regression thêm dùng fixture log/XML thật của parser, không mock app;12 report/annotation regressions +11 release-parser regressions PASS.
- **Local thực thi:** `make validate` PASS **0,101s**, `make test` PASS **9,065s**; BS-1..11,0 allocation, engine2536 B, Node3962, các test ABI C11/C++ đều PASS. Đây là runner sandbox, không phải latency điện thoại. Log local `build/reports/focus-repair/local-validation.log` là artifact tạm không commit.
- **Static:**41 Kotlin files parse không lỗi (không phải Kotlin compile), tất cả shell/Python syntax và YAML PASS;103/36/5+1 gates, main-only/all-tier release guard giữ nguyên. Không có Java/Gradle/adb/SDK/KVM local, nên Android build/test cần vòng CI của PR. Không sửa production Android/Plugin/native/assets/Gradle/workflow.

Nguồn đọc: [ActivityScenario core1.6.1](https://github.com/android/android-test/blob/axt_06_26_2024/core/java/androidx/test/core/app/ActivityScenario.java), [InstrumentationActivityInvoker cùng release](https://github.com/android/android-test/blob/axt_06_26_2024/core/java/androidx/test/core/app/InstrumentationActivityInvoker.java), [emulator runner v2](https://github.com/ReactiveCircus/android-emulator-runner/blob/v2/src/emulator-manager.ts), [AOSP35 defaults](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/packages/SettingsProvider/res/values/defaults.xml). Source chứng minh thiếu tiền điều kiện, không thay thế snapshot nguyên nhân chính xác của lượt cũ hay kiểm chứng runtime bản sửa.

## Lịch sử: run xanh `be39de5` trước khi mở PR (2026-12-28)

[GitHub Actions run52324200935](https://github.com/BachDaThan/vinext-tactile/actions/runs/52324200935), workflow `android`, nhánh `arena/bda1193c-vinext-tactile`, đúng SHA **`be39de56932e760bfa2969d1ee6c7437032d1d00`**: **completed / SUCCESS**. Chỉ dispatch một run cho lần cấp phép sửa attach này, không rerun job/workflow. Các cập nhật sau kết quả xanh chỉ là tài liệu, không đổi test/production code so với SHA đã chạy.

| Gate thực tế | Kết quả xác nhận |
|---|---|
| Tier1 C11/Clang/DSL/Wasm/BS-1..11 | **PASS** (job29s); engine2536 B; BS-11 cả hai mode0/70 real_block; Node3962; toàn bộ portable/zero-allocation/asset/report-parser suites đạt. Runner83,9 ns/event, VM137,9 ns/call, không phải benchmark điện thoại |
| Build Android debug/NDK + Kotlin | **PASS**, build/cài Core, GuardPlugin và instrumentation APK trên cả hai KVM; không bỏ ABI hay tắt `-Werror` |
| Tier2 Robolectric API26/30/31/35 | **103/103 PASS; hard_failures=0, skipped=0, incomplete=false**. Riêng V220 **36/36** (9×4), bao gồm đầy đủ4 ca Auto-Eco restore từng lỗi; không bớt assertion/count |
| JDK17 PKCS12 password/alias regression | **PASS**; dùng identity kiểm thử, không tạo/thay secret production |
| Build hai release variants + APK audit | **PASS** trong cùng Tier2 job3m26s; cả hai APK versionCode6/versionName2.2.0; Core **2.070.152 B**, GuardPlugin **23.537 B**; cùng chứng thư CI tạm; Core4 ABI, byte-identical assets v220, zipalign16KB; Plugin <300KB/no native/no INTERNET/window-content=false; Core không A11y |
| Tier3 KVM API31 toàn job | **PASS** (4m22s):5/5 suite +1/1 replay39,2°C;0 lỗi/skip; OS-input/AFK/pickup/cùng PID/foreground service PASS |
| Tier3 KVM API35 toàn job | **PASS** (5m21s):5/5 suite +1/1 replay39,2°C;0 lỗi/skip; các host scenarios tương tự PASS |
| Production publish | **SKIPPED đúng main-only guard**, không phải một test bị skip. Không ký bằng secret production, không merge/tag/publish. Bốn job kiểm thử bắt buộc ở trên đều SUCCESS; không dùng skipped job làm bằng chứng PASS |

Trích số liệu JUnit thật từ annotations (không suy diễn từ cấu hình):

```json
{"tests":103,"passed":103,"hard_failures":0,"skipped":0,"incomplete":false,"success":true}
```

### Nguyên nhân gốc đã được kiểm chứng bằng lifecycle thật

**Không phải điều kiện khôi phục của service chưa kích hoạt**: trên cả4 API, WindowManager registry chứa đúng View production, parent là `ViewRootImpl`, state Auto-Eco đã tắt và rendering bật. **Cũng không phải ShadowWindowManagerImpl chỉ ghi danh sách rồi bỏ callback**: shadow delegate tới addView thật; ViewRoot cần traversal/VSync sau addView để dispatch attach.

Sai ở cách test đồng bộ: một `idleFor(48ms)` không bảo đảm3 frame16ms khi Choreographer PAUSED. Lượt poll có thể thêm View ở lần idle cuối, trong khi traversal vừa được lên lịch cho frame kế tiếp. Visibility property chỉ đổi add flags, không chạy traversal. Bản sửa chờ riêng từng pha bằng tick16ms hữu hạn (tối đa8/pha), không tự gọi attach/detach hay fake state.

Bằng chứng trên **cả4 API26/30/31/35**, được xuất từ system-out của JUnit thật:

| API | Sau production addView, trước chờ attach | Sau frame kế tiếp | Khi Eco bật lại |
|---|---|---|---|
|26|registered=true, parent=ViewRootImpl, attached=false, nextVsyncMs=148|1 tick: attached=true, VSync=true|unregistered,1 tick: detached, VSync=false, preference=true|
|30|registered=true, parent=ViewRootImpl, attached=false, nextVsyncMs=148|1 tick: attached=true, VSync=true|unregistered,1 tick: detached, VSync=false, preference=true|
|31|registered=true, parent=ViewRootImpl, attached=false, nextVsyncMs=148|1 tick: attached=true, VSync=true|unregistered,1 tick: detached, VSync=false, preference=true|
|35|registered=true, parent=ViewRootImpl, attached=false, nextVsyncMs=148|1 tick: attached=true, VSync=true|unregistered,1 tick: detached, VSync=false, preference=true|

Đây là thời gian clock Robolectric, không phải latency vật lý. Assertions kiểm trực tiếp registration/parent/attachment/VSync/removal/saved preference; những observation chỉ bổ sung bằng chứng, **không tham gia quyết định success**. Regression parser đảm bảo stdout chứa `hard_failures=0` không thể che XML failed/missing/skipped. Production service/View/thermal policy không bị thay để sửa test setup.

### Bằng chứng và quyết định bàn giao

- [Tier2 job161826345672](https://github.com/BachDaThan/vinext-tactile/actions/runs/52324200935/job/161826345672):103/103,36/36,8 lifecycle observations và APK audit PASS; [artifact XML/logs/aapt dumps](https://github.com/BachDaThan/vinext-tactile/actions/runs/52324200935/artifacts/18061398449).
- [Tier1 artifact](https://github.com/BachDaThan/vinext-tactile/actions/runs/52324200935/artifacts/18062171786), [KVM31 artifact](https://github.com/BachDaThan/vinext-tactile/actions/runs/52324200935/artifacts/18061708057), [KVM35 artifact](https://github.com/BachDaThan/vinext-tactile/actions/runs/52324200935/artifacts/18062642136). Metadata các artifact chưa expired lúc ghi báo cáo; số liệu đã đối chiếu qua API job steps/annotations, không chỉ nhìn overall xanh.

**Kết luận tại mốc run52324200935 (không thay kết quả PR mới):** hai blocker Tier2 đã đóng trong phạm vi CI khi đó. Ở mốc này đã bàn giao để **người dùng** xem xét Merge và phát hành v2.2.0 theo pipeline main-only; lượt PR sau đó phát hiện blocker KVM35 riêng được ghi ở đầu báo cáo. Agent không mở PR gây thêm run, không merge main, không tự publish APK hay xoay khóa ký. Chưa kiểm thử M51 vật lý và chưa dùng secret production trong run nhánh; các giới hạn phần cứng/OEM ở dưới vẫn giữ nguyên. Các run FAILURE sau mục này là lịch sử, không phải trạng thái code `be39de5` hiện tại.

## Sửa nguyên nhân attach và ngân sách1 run mới (2026-12-28)

### Kiểm tra trực tiếp trước khi sửa

- Test260–310: lượt poll mới đã chạy, `autoEco` đã false, `rippleOverlay` không null, `renderingEnabled` true trước assertion attach. Vì vậy điều kiện khôi phục trong service đã được kích hoạt; không được đổi ngưỡng/hysteresis production để né assertion.
- `TactileOverlayService.thermalPollRunnable` cập nhật `autoEcoActive` rồi gọi `syncOverlayViews`; `showRippleOverlay` tạo View, lưu field và gọi `windowManager.addView`. `removeRippleOverlay` tắt rendering/callback, gọi removeView rồi xóa field. Không có callback attach thủ công trong production.
- Robolectric4.14.1 `ShadowWindowManagerImpl.addView` **vừa ghi danh sách vừa delegate `@Direct` tới addView thật**, không phải stub chỉ ghi danh sách. AOSP WindowManagerGlobal gọi `ViewRootImpl.setView`; `requestLayout` đặt traversal barrier/callback; `dispatchAttachedToWindow` xảy ra trong `performTraversals`, không bắt buộc đồng bộ ngay sau addView.
- `ShadowPausedLooper.idleFor` chỉ tiến tới các Message đã hẹn và cuối khoảng chờ, rồi idle thêm một lần. VSync đang PAUSED được lên lịch qua clock listener của `ShadowDisplayEventReceiver`, không nhất thiết là một Message sẵn có. Do đó **một lần idleFor48ms không tương đương3 frame16ms**. Nếu poll khôi phục ở lần idle cuối, traversal mới vẫn chờ VSync sau thời điểm kết thúc. Comment3-frame trong helper cũ sai giả định; property visibility không sửa được thứ tự này.

### So sánh phương án trước khi triển khai

| Phương án | Ascetics: CPU/RAM | Expansionists: nhiệt/pin | Wardens: treo/sai kiểm chứng | Synthesists / quyết định |
|---|---|---|---|---|
| A: chỉ assert View khác null hoặc bỏ attach/VSync | Nhẹ | Không xác nhận Eco thật | Mất ý nghĩa window lifecycle | **Loại** |
| B: tự gọi dispatch/onAttachedToWindow hoặc custom shadow ép attach | Thêm mô phỏng riêng | Không xác minh runtime | Tạo PASS giả, tách khỏi WindowManager thật | **Loại** |
| C: một lần idleFor dài hơn hoặc drain đến hết task | Thời gian không xác định | Không cần cho production | Chờ dài vẫn có thể kết thúc ở lúc addView; drain vô hạn treo vì poll/VSync tự post | **Loại** |
| D: chờ từng pha bằng các tick16ms có giới hạn, kiểm registration/parent và attach thật | Chỉ test, tối đa8 tick/pha | Không đổi polling/thermal/VSync APK | Fail-closed, có giới hạn; cả callback attach/detach đi qua ViewRoot thật | **Chọn** |

Kế hoạch trước dispatch giữ103 execution và9×4 V220; không skip/hạ assertions. Thêm bằng chứng WindowManager registry và log lifecycle theo API, tách rõ restored-registered khỏi attached; giữ gỡ/khôi phục/gỡ lần nữa, saved preference và VSync. Production không cần thay để sửa lỗi chờ test. Local không có JDK/Gradle/SDK nên chỉ portable/static trước khi dùng đúng1 CI run mới.

Bản sửa đã chuẩn bị: helper chờ condition qua từng tick16ms, tối đa8 tick/pha; assert registration + ViewRoot parent trước khi chờ attach, assert remove-registration + detach/VSync off khi Eco trở lại. JUnit XML chỉ bổ sung observation có giới hạn để hiện bằng chứng lifecycle qua annotations; stdout không tham gia tính PASS/FAIL/count, có regression chống stdout giả `hard_failures=0` che XML failure/missing.

Kiểm local trước dispatch: `make validate && make test` PASS;10 report-gate regressions và11 release-parser regressions PASS;41 Kotlin parse, YAML/main-only release/dependencies/103+36 gates/shell/Python/diff checks PASS. Không đổi production code hay workflow; khi đó chưa có kết quả Android của bản sửa. Run52324200935 ở đầu báo cáo sau đó đã xác nhận toàn bộ PASS.

Nguồn đối chiếu chính xác: [ShadowWindowManagerImpl4.14.1](https://github.com/robolectric/robolectric/blob/robolectric-4.14.1/shadows/framework/src/main/java/org/robolectric/shadows/ShadowWindowManagerImpl.java), [ShadowPausedLooper4.14.1](https://github.com/robolectric/robolectric/blob/robolectric-4.14.1/shadows/framework/src/main/java/org/robolectric/shadows/ShadowPausedLooper.java), [ShadowDisplayEventReceiver4.14.1](https://github.com/robolectric/robolectric/blob/robolectric-4.14.1/shadows/framework/src/main/java/org/robolectric/shadows/ShadowDisplayEventReceiver.java), AOSP [ViewRootImpl API26](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-8.0.0_r36/core/java/android/view/ViewRootImpl.java) / [API35](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/core/java/android/view/ViewRootImpl.java). Không coi source evidence hay portable PASS là Android PASS; lượt CI duy nhất sau đó đã kiểm chứng, với bằng chứng runtime ghi ở đầu báo cáo.

## Lượt xác nhận duy nhất trên `26018b4` (2026-12-28)

Người dùng cấp phép **đúng một vòng GitHub Actions** để kiểm chứng commit `26018b40d170cef4613b2e1078f4e22ae4b489b5` trên `arena/bda1193c-vinext-tactile`. Trước dispatch đã kiểm tra local HEAD, origin tip và working tree sạch đúng commit này; main-only publish guard và dependency cả3 tầng không đổi. [Run52320834405](https://github.com/BachDaThan/vinext-tactile/actions/runs/52320834405) đã hoàn tất, **overall FAILURE**. Ngân sách1/1 đã dùng hết; không rerun job/workflow, không dispatch thêm.

| Gate thực thi | Kết quả thực tế trên `26018b4` |
|---|---|
| Tier1 native/Clang/DSL/Wasm/BS-1..11 | **PASS** (38s); engine2536 B; BS-11 cả hai mode0/70 real_block; Node3962; runner104,8 ns/event và VM184,2 ns/call (không phải số đo M51) |
| JDK17 PKCS12 regression | **PASS**; không xác minh khóa production |
| Robolectric API26/30/31/35 | **103 execution: 99 PASS / 4 FAIL / 0 skipped**, complete; riêng V220 đủ36 execution:32 PASS / 4 FAIL. Gate vẫn FAIL, không hạ yêu cầu103/36 |
| Hai release variants + APK audit | **PASS**; Core2.070.152 B, GuardPlugin23.537 B; cả hai versionCode6/versionName2.2.0; cùng chứng thư ký CI tạm; Core4 ABI, assets byte-identical v220; zipalign16KB; Plugin <300KB/no native/no INTERNET/window-content=false |
| KVM API31 toàn job | **PASS** (5m28s):5/5 suite +1/1 replay39,2°C, 0 lỗi/skip; OS-input/AFK/pickup/cùng PID/foreground service PASS |
| KVM API35 toàn job | **PASS** (4m20s):5/5 suite +1/1 replay39,2°C, 0 lỗi/skip; host scenarios tương tự PASS |
| Production release/publish | **SKIPPED đúng main-only guard**; không merge, không dùng secret production, không publish. Không được tính skipped job này là production-signing PASS |

### Blocker đã được xác nhận vẫn còn, không chỉ là chưa chạy thử

Cả bốn execution của `V220ThermalProtectionRobolectricTest.foregroundServiceActuallyRemovesEcoOverlayAndRestoresUserPreference` đều báo:

```text
java.lang.AssertionError: Restored production view must attach to WindowManager
at com.vinext.tactile.V220ThermalProtectionRobolectricTest
    .foregroundServiceActuallyRemovesEcoOverlayAndRestoresUserPreference
    (V220ThermalProtectionRobolectricTest.kt:300)
```

Không còn NPE tại điểm đọc protection cũ, nhưng **toàn ca vẫn FAIL** và những assertion VSync/detach ở sau điểm dừng này chưa được nghiệm thu bằng ca đó. Run thực tế bác bỏ việc coi `robolectric.areWindowsMarkedVisible=true` là bản sửa đầy đủ. Nguồn framework giải thích một điều kiện visibility, không đủ xác định nguyên nhân duy nhất của attach failure; vẫn cần chẩn đoán lifecycle WindowManager/ViewRoot/traversal. KVM PASS không thay thế ca Robolectric đang lỗi hoặc chứng minh toàn bộ restore lifecycle đã đúng.

Bằng chứng đã đọc từ job steps/annotations GitHub API: [Tier2 job161814931997](https://github.com/BachDaThan/vinext-tactile/actions/runs/52320834405/job/161814931997), [artifact Tier2 XML/logs](https://github.com/BachDaThan/vinext-tactile/actions/runs/52320834405/artifacts/18061910203), [artifact KVM31](https://github.com/BachDaThan/vinext-tactile/actions/runs/52320834405/artifacts/18062340045), [artifact KVM35](https://github.com/BachDaThan/vinext-tactile/actions/runs/52320834405/artifacts/18060348626). Không thêm lần chạy local Android hay sửa code/test/config trong lượt xác nhận này; cập nhật sau CI chỉ là tài liệu kết quả.

**Quyết định:** không ghi “xanh100%”, không khuyến nghị Merge. Đã dừng đúng1 run được phép. Cần sửa và xác minh lỗi attach còn lại trước khi đủ điều kiện merge/phát hành; không chỉ rerun nguyên commit để giả định sẽ PASS. Các kết quả lịch sử bên dưới không phải trạng thái nghiệm thu hiện tại.

## Đợt sửa Tier2 trước lượt xác nhận đơn (2026-12-28)

### So sánh phương án trước khi sửa

| Phương án | Ascetics: CPU/RAM | Expansionists: nhiệt/pin | Wardens: treo/sai kết quả | Synthesists: tích hợp/quyết định |
|---|---|---|---|---|
| A: bắt NPE/skip ca lỗi; chỉ kiểm version trong source | Nhẹ nhưng không có giá trị nghiệm thu | Không xác nhận khôi phục Eco | Che lỗi lifecycle và artifact; loại |
| B: thêm null-check production khi chưa có stack, mở rộng regex hex đơn lẻ | Đụng runtime không có bằng chứng | Có nguy cơ thay đổi hành vi Eco | Không phân biệt lỗi thật với Robolectric; regex tiếp tục dễ sai theo kiểu dữ liệu | Loại việc sửa mù; không nới gate |
| C: giữ đủ103 test, lấy message **và** stack JUnit; parse output aapt2 theo loại/element, kiểm trực tiếp APK | Chỉ thêm chi phí CI, O(n) theo dump/XML | Không thay thermal/VSync runtime trong bước chẩn đoán | Fail-closed; regression nhận đúng decimal/hex/false và từ chối sai version/quyền | **Chọn C**; sửa đúng nguồn sau khi có stack, tối đa2 run mới |
| D: tự viết decoder binary Android XML hoặc thay SDK/test framework | Phức tạp hơn, tăng bề mặt bảo trì | Không có lợi cho runtime | Rủi ro tạo lỗi parser/framework mới | Không cần; dùng aapt2/build-tools36 sẵn có |

### Bằng chứng trước sửa và kế hoạch thực thi

- `android/app/build.gradle.kts` và `android/plugin/build.gradle.kts` đều đã có đúng `versionCode = 6`, `versionName = "2.2.0"`; không đổi version để làm xanh gate.
- Kiểm nguồn AOSP Android16 `tools/aapt2/ResourceValues.cpp`: `TYPE_INT_DEC` in decimal, `TYPE_INT_HEX` in hex, `TYPE_INT_BOOLEAN` in `true/false`. Regex version hiện chỉ chấp nhận `0x6`; regex window-content chỉ chấp nhận `0x0`. Đây là sai giả định của parser; chưa thay thế bằng chứng dump APK thực tế.
- Download artifact `tier2-robolectric-results` và job log run52310065884 đều trả EOF ở máy chủ lưu logs/artifacts ngoài GitHub; metadata/annotations GitHub vẫn đọc được. Không suy đoán stack NPE từ tên ca.
- Vòng1 mới sẽ giữ nguyên test lỗi, bổ sung stack đầy đủ có giới hạn qua JUnit annotations và dump aapt2/version để xác định lỗi code thật hay môi trường. Vòng2 chỉ dùng nếu còn cần sửa/xác nhận; không hạ103/36/5 test, không tính skipped thành pass, không dispatch quá2 run.
- Kiểm local trước vòng1: `make validate && make test` PASS; parser release11 regression PASS, gate report8 regression PASS, YAML/shell/Python/diff syntax PASS. Không có JDK/Gradle/SDK local nên đây **không phải** kết quả Android mới. Test và code production Android giữ nguyên để tái hiện chính xác NPE; gate tổng tăng từ36 lên103 trong khi vẫn yêu cầu riêng36 lượt V220.

### Lượt1/2 của đợt sửa Tier2 — `7b3df7f`

[Run52314172704](https://github.com/BachDaThan/vinext-tactile/actions/runs/52314172704), **overall FAILURE** do ca lỗi được giữ nguyên để tái hiện. Tier1 PASS; KVM API31 và API35 đều **full-job PASS**. Robolectric đủ103 execution, 99 PASS / 4 FAIL / 0 skipped; 36 lượt riêng V220 vẫn đủ. JDK17 PKCS12 PASS.

**Stack thực tế của cả bốn API:** `java.lang.NullPointerException` → `V220ThermalProtectionRobolectricTest.kt:261`, chính dòng test `assertTrue(TactileOverlayService.status.protection!!.autoEco)`. Không có frame production ném NPE. Dịch vụ mới tạo đã đánh dấu `running=true` nhưng lượt Handler poll đầu chưa công bố `protection`; khi View thêm cửa sổ, traversal barrier cần một VSync tương lai. `ShadowChoreographer` đã PAUSED nên `idle()` chỉ xử lý thời điểm hiện tại, không đưa clock tới frame đó. Đây là lỗi đồng bộ đồng hồ/test setup, không có bằng chứng crash dereference trong production service.

**Release audit trên APK thật đã PASS**, không chỉ parser fixtures:

- Core **2.070.152 B**; GuardPlugin **23.537 B <300.000 B**.
- Dump aapt2 xác nhận **cả hai**: `versionCode(...)=6`, `versionName(...)="2.2.0"`; bridge `protectionLevel(...)=0x00000002`; compiled Plugin config `canRetrieveWindowContent(...)=false`.
- Cùng chứng thư ký PKCS12 tạm; 4 ABI Core, byte-identical assets v220, zipalign16KB, Core không A11y, Plugin không INTERNET/native đều đạt. Đây là CI identity dùng một lần, **không phải khóa production** và không publish APK.
- Bằng chứng annotations nằm ở [Tier2 job161792045000](https://github.com/BachDaThan/vinext-tactile/actions/runs/52314172704/job/161792045000); dump và `release-apk-audit/result.json` được upload cùng reports.

### Sửa trước lượt2/2 của đợt sửa Tier2

Chỉ đổi ca Robolectric lỗi: mỗi lần tạo/chuyển trạng thái dịch vụ sẽ tick **48ms (3×16ms)** có giới hạn và yêu cầu số poll production tăng trước khi đọc state; không gọi thẳng runnable, không tự gán state, không catch/skip lỗi. Giữ toàn bộ ca9×4 và assertions Eco/poll10s/saved preference/VSync; bổ sung khôi phục phải thật sự attach và khi Eco trở lại phải detach WindowManager. Không đổi code production, ngưỡng nhiệt, scheduler hay logic overlay để làm xanh test.

Portable `make validate && make test` sau bản sửa PASS; 41 Kotlin parse PASS, YAML/main-only release/dependencies/103 và36 gates/shell/Python/diff checks PASS. Không có Android local nên chưa coi test sửa đã PASS trước lượt2. Đó là kiểm tra trước lượt2; kết quả thực tế được ghi ngay dưới, không dùng portable PASS thay thế Android PASS.

### Lượt2/2 của đợt sửa Tier2 — `3b8b3efe5df6d7f83e6eb60a21bf0b22251f97b1`

[Run52315570547](https://github.com/BachDaThan/vinext-tactile/actions/runs/52315570547), đã hoàn tất, **overall FAILURE**. Đây là lượt cuối được cấp phép trong đợt này, không rerun job hay tạo workflow khác để vượt ngân sách.

| Gate thực thi | Kết quả xác nhận trên commit `3b8b3ef` |
|---|---|
| Tier1 C11/Clang/DSL/Wasm/BS-1..11 | **PASS** (20s); engine2536 B; 101,6 ns/event, VM212,9 ns/call; BS-11 cả hai mode 0/70 real_block; Node3962; Python report8 và APK-parser11 regressions PASS |
| PKCS12 JDK17 | **PASS**, kiểm password/alias với khóa CI tạm, không xác minh secret production |
| Robolectric API26/30/31/35 | **103 execution, 99 PASS / 4 FAIL / 0 skipped**, complete, riêng V220 đủ36 (32 PASS / 4 FAIL). Bốn ca restore đã qua init/poll/Eco state và không còn NPE tại dòng cũ, nhưng FAIL ở assertion attach WindowManager, không tính PASS |
| Release variants + APK audit | **PASS** trên cả hai APK; versionCode6/versionName2.2.0; Core **2.070.152 B**, GuardPlugin **23.537 B**; cùng chứng thư; 4ABI Core; tài sản v220 byte-identical; zipalign16KB; Plugin <300KB/no native/no INTERNET/window-content=false |
| KVM API31 full job | **PASS** (4m32s):5/5 suite +1/1 replay39,2°C, 0 failure/skip; host OS-input, AFK/pickup, cùng PID và foreground service PASS |
| KVM API35 full job | **PASS** (4m25s):5/5 suite +1/1 replay39,2°C, 0 failure/skip; host scenarios tương tự PASS |
| Production publish | **SKIPPED đúng main-only guard**, không merge, không ký bằng khóa production, không publish. Đây không phải skipped test hay bằng chứng production signing PASS |

Bằng chứng: [Tier2 annotations/job161796871232](https://github.com/BachDaThan/vinext-tactile/actions/runs/52315570547/job/161796871232), [artifact Tier2](https://github.com/BachDaThan/vinext-tactile/actions/runs/52315570547/artifacts/18056599712), [KVM31](https://github.com/BachDaThan/vinext-tactile/actions/runs/52315570547/artifacts/18059346275), [KVM35](https://github.com/BachDaThan/vinext-tactile/actions/runs/52315570547/artifacts/18059171451). Logs/artifacts không download được trong sandbox, nhưng kết quả cụ thể ở trên đã đọc được qua API annotations và trạng thái các step; không suy diễn từ YAML.

### Phát hiện sau lượt2 và quyết định trước sửa visibility

Lượt2 còn4 lỗi ở assertion `Restored production view must attach to WindowManager` (`V220ThermalProtectionRobolectricTest.kt:286`); điểm NPE cũ đã qua nhưng **toàn ca chưa PASS**. Đối chiếu Robolectric4.14.1 `ShadowWindowManagerGlobal.WindowSessionDelegate.getAddFlags()`: LEGACY không bật `ADD_FLAG_APP_VISIBLE` trừ khi `robolectric.areWindowsMarkedVisible=true`; nguồn framework ghi mặc định cũ này là bug. `ShadowWindowManagerGlobalTest.setup()` upstream cũng bật property đó.

| Phương án tiếp theo | Ascetics | Expansionists | Wardens | Synthesists / quyết định |
|---|---|---|---|---|
| Bỏ assertion attach/VSync hoặc gọi `onAttachedToWindow` thủ công | Ít việc | Không chứng minh runtime Eco | Che lỗi môi trường, không còn kiểm window lifecycle thật | **Loại** |
| Bật lại tự chạy Choreographer hoặc drain vô hạn | Có thể treo vì callback tự post | Không cần thiết | Lặp lại timeout đã gặp | **Loại** |
| Bật visibility opt-in có sẵn của framework, khôi phục property sau mỗi test | Chỉ môi trường JVM, không chi phí APK | Không sửa logic nhiệt/pin production | Giữ mọi assertion/poll/frame có giới hạn | **Chọn**, nhưng không coi source evidence là test PASS |

Đã thêm property scoped bằng `@Before`/`@After`, lưu/khôi phục giá trị trước đó để không rò sang suite khác. Không đổi production service/View/Gradle version, không gọi attach thủ công và không bớt assertions. Tham chiếu nguồn framework:

- [ShadowWindowManagerGlobal4.14.1](https://github.com/robolectric/robolectric/blob/robolectric-4.14.1/shadows/framework/src/main/java/org/robolectric/shadows/ShadowWindowManagerGlobal.java): `getAddFlags()` thiếu `ADD_FLAG_APP_VISIBLE` ở LEGACY nếu không opt-in.
- [ShadowWindowManagerGlobalTest4.14.1](https://github.com/robolectric/robolectric/blob/robolectric-4.14.1/robolectric/src/test/java/org/robolectric/shadows/ShadowWindowManagerGlobalTest.java): upstream bật `robolectric.areWindowsMarkedVisible=true` trong setup.
- [AAPT2 ResourceValues Android16](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-16.0.0_r1/tools/aapt2/ResourceValues.cpp): decimal/hex/boolean được in theo kiểu dữ liệu, giải thích lỗi regex cũ; dump APK thực tế ở cả hai run mới đã xác nhận.

Local sau property fix: `make validate && make test` PASS (`build/reports/authorized-ci-blockers/local-after-visibility-fix.log`), report-gate8 và release-parser11 PASS; 41 Kotlin parse, YAML/release guard/103+36 counts, shell/Python syntax, diff-check PASS. **Không có JDK/Gradle/SDK/adb local nên không có Android local result**; đây không phải bằng chứng103/103. Tại thời điểm bàn giao đợt trước, bản sửa scoped visibility chưa được Android/CI xác nhận. Lượt xác nhận đơn trên26018b4 ghi ở đầu báo cáo sau đó đã xác nhận ca attach vẫn FAIL; blocker chưa đóng.

**Quyết định bàn giao:** đã hết2/2 run, không dispatch/rerun tiếp. Cần xác minh bản sửa visibility bằng Gradle/Robolectric thực tế và một lượt CI được cấp phép mới để đạt103/103 cùng các gate còn lại. Chưa đề nghị Merge, chưa publish; không dùng kết quả Tier1/KVM/release audit để che4 lỗi unit tests.

## Kiểm chứng CI bổ sung của ngân sách trước (2026-12-28)

Ngân sách mới: tối đa **2 run CI bổ sung**, chỉ trên `arena/bda1193c-vinext-tactile`; không merge/publish. Các run cũ bên dưới giữ làm lịch sử, không dùng làm bằng chứng cho code mới.

### Bổ sung 1/2 — đúng commit `5bb7763`

[Actions 52306316143](https://github.com/BachDaThan/vinext-tactile/actions/runs/52306316143), kết quả cuối **FAILURE**:

- Tier 1 PASS (13s), BS-11 0/70 mỗi mode, Node3962; engine2536 B; trung bình81,7 ns/event và VM134,5 ns/call trên runner CI này.
- NDK build/debug đủ ABI, Core/Plugin và APK instrumentation **BUILD SUCCESSFUL**, bản vá atomic alignment không còn chặn build x86. PKCS12/JDK17 regression PASS.
- Robolectric task chạy đến timeout12 phút, không có XML JUnit hoàn tất; gate đúng đắn báo `tests=0, incomplete=true`, không tính PASS.
- KVM API35: XML xác nhận **5/5 instrumentation PASS**, 0 failure/error/skip. Tuy nhiên script sau suite lỗi, toàn job vẫn FAIL. AGP8.9.1 mặc định gỡ target/test APK sau suite (option `android.injected.androidTest.leaveApksInstalledAfterRun=false`), không thể dựa vào APK đó cho `am instrument` replay.
- KVM API31: build thành công, suite FAIL ở assertion `Window events must actually reach JNI`; không giảm yêu cầu22 sự kiện và không bù bằng lời gọi JNI giả.
- Release audit chưa chạy ở run này; job publish cố ý SKIPPED trên nhánh không phải main, không phải PASS production signing.

### Sửa trước bổ sung 2/2

- Điều khiển đồng hồ Robolectric: ngoài Looper PAUSED còn phải `ShadowChoreographer.setPaused(true)` và tick frame16ms tường minh. Mặc định Robolectric tự tăng giờ khi nhận callback; View production tự post VSync liên tục có thể làm `idle()` không kết thúc. Giữ nguyên VSync production; kiểm thêm khôi phục VSync rồi bật Eco lại phải hủy callback/view.
- Sự kiện qua OS: đợi cửa sổ có focus, đặt `SOURCE_TOUCHSCREEN` rõ ràng, đợi touch listener thực nhận từng sample trước sample kế tiếp để tránh định tuyến SOURCE_UNKNOWN/batching khác nhau giữa API. Vẫn đòi đủ22 sự kiện tới JNI, chặn nhầm0, watchdog0; không chèn touch trực tiếp vào engine để làm xanh test.
- Bật option giữ APK của UTP cho suite, xác nhận PackageManager vẫn thấy cả ba package trước replay39,2°C; không bỏ test hay thay quyền IPC. Lưu log toàn scenario, replay và PID/FGS, thêm ERR trap với dòng/lệnh lỗi.
- Release-variant audit với khóa CI tạm được chạy độc lập ngay cả khi unit test lỗi; một test lỗi vẫn khiến Tier2 FAIL và main-only release bị chặn. Không dùng khóa tạm để phát hành.

### Bổ sung 2/2 — commit `bacde73a72e603119549ac199d45ab5c2aad159b`

[Actions 52310065884](https://github.com/BachDaThan/vinext-tactile/actions/runs/52310065884), đã hoàn tất, **overall FAILURE**. Không có run bổ sung thứ3 được dispatch/rerun. Code sau đó chỉ cập nhật tài liệu kết quả; các số sau thuộc đúng commit được CI chạy.

| Gate / phép kiểm thực tế | Kết quả cuối được xác nhận |
|---|---|
| Tier1 C11 / C++ atomic layout / Wasm / BS-1..11 | **PASS**; engine2536 B; BS-11 0/70 mỗi mode; Node3962; 134,3 ns/event và VM262,5 ns/call trên runner này, không phải số đo M51 |
| NDK debug / Kotlin / instrumentation compilation | **BUILD SUCCESSFUL**, cài Core + Plugin + test APK trên cả hai emulator; không còn lỗi Clang unused helper/atomic alignment |
| JDK17 PKCS12 password/alias regression | **PASS**; không có xác minh secret production trong phép kiểm này |
| Tier2 Robolectric | **103 execution: 99 PASS / 4 FAIL / 0 skipped**, không thiếu class/matrix. Riêng V220 đủ36 execution (9×API26/30/31/35), 32 PASS / 4 FAIL. Lệnh build+unit kết thúc sau1m25s, không còn timeout |
| KVM API31 full job | **PASS**: XML5/5 PASS, không lỗi/skip; replay39,2°C **1/1 PASS**; OS tap/swipe, sensor pickup, cùng PID và foreground service **PASS** |
| KVM API35 full job | **PASS**: XML5/5 PASS, không lỗi/skip; replay39,2°C **1/1 PASS**; OS tap/swipe, sensor pickup, cùng PID và foreground service **PASS** |
| Hai release variants với khóa CI tạm | Gradle `:app:assembleRelease :plugin:assembleRelease` **BUILD SUCCESSFUL** (1m12s), nhưng **audit FAIL** ngay gate version metadata Core. Không thể coi build thành công là audit thành công |
| Job publish production | **SKIPPED đúng điều kiện nhánh**, chưa merge main, không xuất APK lên Releases; không tính là một lần ký/phát hành production PASS |

Tổng instrumentation đã xác nhận ở run này: **12 execution PASS** (5+1 trên API31 và5+1 trên API35), cộng hai host OS-input/foreground scenarios PASS. Các xác nhận sensor36,4/39,2°C có `OK` của emulator và nhiệt pin được inject riêng; không phải đo nhiệt độ thật hay đo hiệu quả làm nguội M51.

#### Hai blocker ở lần bàn giao trước — lưu làm lịch sử

1. **Robolectric Auto-Eco overlay restore**: `V220ThermalProtectionRobolectricTest.foregroundServiceActuallyRemovesEcoOverlayAndRestoresUserPreference` bị `java.lang.NullPointerException` trên cả API26/30/31/35. Những test ADPF, thermal boundaries, Arrhenius/notifier và 0-draw riêng lẻ đã hoàn tất; chưa thể suy ra restore/lifecycle đã đúng từ các test khác. Annotations hiện có tên ca và kiểu lỗi, chưa xác định được stack frame gốc, nên không gán nguyên nhân giả định.
2. **Release metadata gate**: `scripts/verify_release_apks.py:34` báo `ValueError: Core: wrong versionCode/versionName`. Cần đối chiếu output thật của aapt2 với manifest APK để phân biệt lỗi artifact với lỗi trích xuất/định dạng. Giá trị6/2.2.0 trong source không thay thế phép kiểm APK. Gate dừng trước các kiểm chứng release tiếp theo, nên chưa xác nhận trọn vẹn size Plugin/chứng thư/parity/alignment trên APK release.

Bằng chứng chi tiết nằm trong artifact [tier2-robolectric-results](https://github.com/BachDaThan/vinext-tactile/actions/runs/52310065884/artifacts/18055518339): XML/HTML JUnit đầy đủ, `tier2.json`, `tier2.log`, `release-audit.log`. Artifact KVM [API31](https://github.com/BachDaThan/vinext-tactile/actions/runs/52310065884/artifacts/18055699664) / [API35](https://github.com/BachDaThan/vinext-tactile/actions/runs/52310065884/artifacts/18055523255) chứa `tier3.json`, replay39°C và host/PID logs. Metadata API xác nhận cả ba artifact chưa expired lúc bàn giao.

**Quyết định ở lần bàn giao trước:** chưa khuyến nghị Merge. Đã dùng đủ2/2 run của ngân sách trước; cần sửa/kiểm chứng hai blocker còn lại trong một lượt được cho phép tiếp theo hoặc trên toolchain Android cục bộ. Không báo `hard_failures==0` cho toàn bộ nâng cấp; số0 chỉ đúng cho các suite đã PASS như Tier1/KVM. Không đánh đồng release job SKIPPED với audit PASS.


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

## Triển khai và lệnh xác minh

- Core và Plugin cùng `2.2.0` / `versionCode 6`; các ràng buộc manifest/IPC không nới lỏng.
- HeatGuard chọn ngưỡng từ số điểm đo được; C11 và Kotlin có boundary tests cho preheat/latch/release, ADPF có cờ riêng và timeout.
- Mọi xả nhiệt tự động chỉ gửi Tầng 1, cooldown 18s kể cả timestamp 0/clock lùi; đường thủ công ngoài game vẫn giữ tầng 33ms và tùy chọn Shizuku.
- Rung cảnh báo là một yêu cầu 35ms/amplitude 50, giới hạn 180s, thông báo silent riêng nếu được phép; không đo được motor vật lý trên emulator.
- Auto-Eco gỡ view và hủy VSync; giữ nguyên `rippleEnabled` để khôi phục; không kill tiến trình khác.
- Assets v220 được tạo và xác minh bằng signer sẵn có, không thay thuật toán hay đường ký/xác minh; chỉ xóa hai helper không được gọi để tương thích Clang `-Werror`; Wasm 403 B, VNM1 17613 B, 0 imports, 3 exports, 9 chú thích hợp đồng. Chú thích không phải chứng minh hình thức; Node chạy 3962 kiểm tra độc lập.
- BS-1/2/3/8/9/10 và edge suite kế thừa giữ lại; các hợp đồng an toàn vốn chưa đặt số được bổ sung kiểm tra tường minh BS-4..7; thêm BS-11 cho mild heat. Không giả rằng baseline đã có bốn hàm BS-4..7 được đặt tên.
- Sửa data race stop flag của test BS-9 bằng atomic, không thay thuật toán crypto/VM.
- Release xác minh assets **trước** build, so byte assets trong APK, kiểm 4 ABI/16KB alignment, Plugin `<300000 B`/không INTERNET/.so/window-content, chứng thư Core/Plugin khớp. Kiểm thử release variant trên nhánh dùng khóa CI tạm và **không publish**; job publish trên main dùng khóa production ổn định từ secrets.
- JUnit gate từ chối missing/failed/skipped. Job Release skipped trên nhánh kiểm thử là **không phát hành**, không được ghi là kiểm thử Release production đã pass.

### Một lệnh cục bộ

```sh
make check
```

Cần GCC/Clang với C++17 + Make + Python 3 + Node 22; Android cần JDK 17, Gradle 8.11.1, SDK/build-tools 36/36.0.0, NDK 27.0.12077973, CMake 3.22.1 và `ANDROID_HOME`. Lệnh chạy native/asset/Node/gate tests, build APK debug và Robolectric; thiếu công cụ trả lỗi, không bỏ qua để báo pass. Phần portable: `make validate && make test`. Với emulator KVM đã boot: `make test-kvm`.

Nhiệt `adb emu sensor set temperature 36.4/39.2` là sensor môi trường, không phải nhiệt pin. Host và instrumentation dùng thêm `dumpsys battery set temp 364/392`, kiểm chứng BatteryManager đã nhận đúng số. MotionEvent đi qua InputDispatcher tới touch listener của View production được gắn vào Activity test; đây không phải khả năng đọc/chặn touch của game khác. UiAutomation giữ dịch vụ Accessibility khác hoạt động thay vì vô tình tắt GuardPlugin trong test.

### Quản trị ký/phát hành

Cấu hình GitHub secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` với khóa đã dùng để phát hành; `KEY_PASSWORD` nếu có phải trùng mật khẩu store. Không tạo khóa thay thế tự động. Không lưu private key/seed vào repository hay báo cáo. Bộ assets đã commit có public key đi kèm và được xác minh lại ở CI; việc luân chuyển khóa tin cậy cho bản rules kế tiếp phải do người bảo trì quản lý riêng. Pipeline phát hành lên `latest` chỉ sau cả ba tầng thành công trên main. Phiên làm việc này không merge main hoặc chạy job publish.

## Kết quả đo — Sandbox và GitHub Actions tách biệt

### Sandbox Linux x86_64

| Hạng mục đã chạy | Kết quả thực tế |
|---|---|
| Portable loop 1, `make validate && make test` | PASS, exit 0, 6,579s; `build/reports/v220-loop1.log` |
| Portable loop 2, sau fix build Clang và gate theo class | PASS, exit 0, **6,902s**; `build/reports/v220-loop2.log` |
| Portable loop 3, sau fix atomic alignment C11/C++ | PASS, exit 0, **6,932s**; `build/reports/v220-loop3.log`; đây là vòng portable cuối |
| Engine / bộ dịch và kiểm tra tĩnh | **2536 B / 8192 B**; C11/O3/Wall/Wextra/Werror, không allocation/hook bị cấm; 27 XML, 18 JNI, 12 C sources trong CMake |
| Digital Twin loop 3 | ghost/duplicate 99,8%; wet-palm 100%; real_block 0%; 200.000 events, **129,0 ns/event** trung bình |
| BS-11 loop 3 | DAILY_READING và RANKED_GAME: mỗi chế độ **0/70 chặn nhầm, 0,00%**, preheat 35,8 / latch 36,2; 2 request cách >=18s; không cờ flash |
| BS-1..10 / watchdog / chord | PASS trong portable suite; BS-4..7 và BS-11 cũng PASS với ASan+UBSan, không diagnostic sanitizer |
| Wasm VM loop 3 | 100.000 calls **253,2 ns/call**; Fuel Guard dừng vòng lặp tại 513 steps / 3,56µs; 50.000 hot-swap reads / 5025 swaps / không corruption |
| Assets / runtime độc lập | v220, Wasm 403 B / VNM1 17613 B, byte parity và chữ ký hợp lệ; Node **3962 checks**, `hard_failures=0 skipped=0` |
| Gate CI-report | **6 Python tests PASS**, có regression không cho 40 test suite cũ che lấp matrix v220 chỉ chạy 1 test. Đây không phải 6 Android tests |
| Clang bổ sung | Cả 12 production C translation units build PASS bằng Clang đóng gói trong Zig 0.13.0, host và x86 32-bit Linux/musl objects; **không phải build NDK** |
| Regression atomic ABI mới | Tái hiện assertion FAIL với header cũ trên x86 32-bit, rồi dùng `alignas(8)`/`_Alignas(8)` cho từng counter. Host C11 và C++17 đều chạy PASS: container **5576 B**, align8, counter đầu offset5536. Cả 4 target x86/x86_64/ARM/AArch64 × C11/C++17 = **8 compile checks PASS** bằng Clang/Zig + musl headers; không tuyên bố runtime trên 4 target hay NDK đã PASS |
| Kotlin / shell / Python / YAML | Parse 41 tệp Kotlin và YAML thành công, shell/Python syntax + diff-check PASS; không thay thế Gradle compilation |
| Android cục bộ | Không có JDK/Gradle/SDK/adb/KVM; lần Gradle đã thử trả exit 127. **Không có kết quả Android local** |

GCC 12.2.0, Node 22.22.3, Python 3.11.2. Số ns/µs không phải p99, không phải điện thoại, không được dùng làm cam kết độ trễ M51. Request C11/broadcast chỉ chứng minh yêu cầu logic, không xác nhận Android đã nhận gesture hoặc xả điện phần cứng.

### GitHub Actions: ba run đầu (lịch sử trước ngân sách bổ sung)

- [Run 1 — f665fb5](https://github.com/BachDaThan/vinext-tactile/actions/runs/52295419264): Tier 1 PASS; SDK/JDK17 PKCS12 regression PASS. KVM API31/35 FAIL trước boot tại bước quyền `/dev/kvm`; chưa khôi phục được nguyên nhân thiết bị cụ thể. Tier 2 bị hủy khi vượt giới hạn **35 phút**, gate JUnit FAIL; không có bằng chứng đủ test đã chạy. Log zip không tải được trong sandbox (EOF), chưa xác định điểm gây timeout.
- [Run 2 — acf481a](https://github.com/BachDaThan/vinext-tactile/actions/runs/52296932989): Tier 1 PASS; **104,2 ns/event**, engine 2536 B; VM 187,4 ns/call; BS-11 0/70 mỗi mode và Node3962 được xác nhận qua Actions annotations. SDK/JDK17 PKCS12 regression PASS. Hai job KVM đã vượt bước thiết bị/SDK và vào script build sau emulator boot, nhưng NDK Clang FAIL tại helper `ct_u32_ge_mask` không dùng đến; **instrumentation chưa thực thi**, không được tính PASS. Hai helper chết đã xóa, không nới `-Werror`. Tier 2 cũng hết **35 phút**, không tạo được XML JUnit (`tests=0, incomplete=true`), release audit không chạy. Bản sửa cuối giới hạn task Test 12 phút / lệnh CI 20 phút, timeout kết nối/đọc và dùng endpoint Maven Central canonical; in đuôi log qua annotations. Đây là biện pháp chặn treo và tăng chẩn đoán, **không khẳng định mạng là nguyên nhân timeout**.
- [Run 3 — fbd2dc4](https://github.com/BachDaThan/vinext-tactile/actions/runs/52301524858): **overall FAILURE**. Tier 1 PASS, kể cả build toàn bộ C bằng Clang: 153,3 ns/event, state2536 B; VM248,1 ns/call; BS-11 0/70 mỗi mode; Node3962. JDK17 PKCS12 regression PASS. Tier 2 và cả hai KVM job FAIL tại `:app:buildCMakeDebug[x86]`, JNI lines382–385: atomic64 yêu cầu align8 nhưng layout cũ chỉ align4. JUnit XML **0 execution**, instrumentation chưa chạy, release audit/Release production **SKIPPED ≠ PASS**. Không còn bằng chứng cho phép ghi “Android build thành công”.
- **Sửa sau Run 3, chưa chạy CI lần 4:** căn chỉnh cả năm counter atomic64 trong header chung C/C++; không tắt `-Watomic-alignment`, không bỏ ABI x86. Thêm `test_wasm_atomic_layout.c` vào Makefile để build/chạy cả C11 và C++17, thêm kiểm tra biên dịch 32/64-bit trong sandbox. Portable loop3 PASS như bảng trên. Điều này sửa nguyên nhân alignment đã tái hiện, **không xác nhận APK/NDK/Robolectric/emulator đã đạt**.
- Gate cuối yêu cầu **ít nhất 36 execution riêng class V220** (9 tests × API26/30/31/35), không chỉ tổng test >=32; instrumentation yêu cầu ít nhất 5 execution riêng class đích. Missing/failed/skipped đều chặn phát hành.
- Chưa merge main, chưa publish Release, chưa kiểm thử điện thoại M51 vật lý. APK ký production chỉ được coi là sẵn sàng khi toàn bộ ba tầng và release audit thật sự xanh.

### Trạng thái nghiệm thu hiện tại

Xem [checks PR#5](https://github.com/BachDaThan/vinext-tactile/pull/5/checks) và kết luận/comment vòng sửa focus:103/103 và Release Audit xanh không đủ nếu một KVM còn đỏ. Run52324200935 là baseline lịch sử, không ghi đè FAILURE của PR52327683148. Bản sửa tiền điều kiện display/focus chỉ được phép một lượt synchronize CI mới; kết quả cuối ghi vào PR để không tạo lượt ngoài ngân sách. Chỉ người dùng quyết định merge sau khi mọi gate thực sự xanh. Chưa có test M51 vật lý hoặc production signing/publish trong phiên này.

## Danh sách tệp thay đổi / thêm

`A` = thêm, `M` = sửa; so với base `1dd1e8259d2c8d69aa08bff7474e6b08c3f01a6d`.

- `M` `.github/workflows/android.yml`
- `M` `.gitignore`
- `M` `Makefile`
- `M` `README.md`
- `M` `android/app/build.gradle.kts`
- `M` `android/app/src/androidTest/java/com/vinext/tactile/TactileInstrumentedTest.kt`
- `M` `android/app/src/main/AndroidManifest.xml`
- `M` `android/app/src/main/assets/tactile_rules.slhdsa.pub`
- `M` `android/app/src/main/assets/tactile_rules.wasm`
- `M` `android/app/src/main/assets/tactile_rules.wasm.vnm1`
- `M` `android/app/src/main/cpp/CMakeLists.txt`
- `M` `android/app/src/main/cpp/jni_bridge.cpp`
- `M` `android/app/src/main/java/com/vinext/tactile/core/HeatGuardHysteresis.kt`
- `M` `android/app/src/main/java/com/vinext/tactile/core/NativeTactileEngine.kt`
- `M` `android/app/src/main/java/com/vinext/tactile/core/OtaUpdateChecker.kt`
- `M` `android/app/src/main/java/com/vinext/tactile/core/OtaUpdateManager.kt`
- `A` `android/app/src/main/java/com/vinext/tactile/core/ThermalHeadroomReader.kt`
- `A` `android/app/src/main/java/com/vinext/tactile/core/ThermalProtectionController.kt`
- `M` `android/app/src/main/java/com/vinext/tactile/core/ThermalTelemetry.kt`
- `A` `android/app/src/main/java/com/vinext/tactile/core/ThermalWarningNotifier.kt`
- `M` `android/app/src/main/java/com/vinext/tactile/core/ZeroShizukuFlushCoordinator.kt`
- `M` `android/app/src/main/java/com/vinext/tactile/service/TactileOverlayService.kt`
- `M` `android/app/src/main/java/com/vinext/tactile/ui/DashboardFragment.kt`
- `M` `android/app/src/main/java/com/vinext/tactile/ui/MainActivity.kt`
- `M` `android/app/src/main/java/com/vinext/tactile/ui/TouchRippleOverlayView.kt`
- `M` `android/app/src/main/java/com/vinext/tactile/ui/TuningFragment.kt`
- `M` `android/app/src/main/res/layout/fragment_dashboard.xml`
- `M` `android/app/src/main/res/values/strings.xml`
- `M` `android/app/src/test/java/com/vinext/tactile/PressureGaugeAndUiTest.kt`
- `A` `android/app/src/test/java/com/vinext/tactile/V220ThermalProtectionRobolectricTest.kt`
- `M` `android/app/src/test/java/com/vinext/tactile/ZeroShizukuFlushCoordinatorTest.kt`
- `M` `android/plugin/build.gradle.kts`
- `M` `android/plugin/src/main/java/com/vinext/tactile/plugin/PluginStatusActivity.kt`
- `M` `docs/ARCHITECTURE.md`
- `M` `docs/HARDWARE_PROFILER.md`
- `A` `docs/OMEGA_V2_2_0_AUDIT.md`
- `M` `docs/SAFETY_AND_ANTICHEAT.md`
- `M` `native/include/vt_engine.h`
- `M` `native/include/vt_heat_hyst.h`
- `M` `native/include/vt_pino_thermal.h`
- `M` `native/include/vt_types.h`
- `M` `native/include/vt_wasm_vm.h`
- `M` `native/src/vt_engine.c`
- `M` `native/src/vt_heat_hyst.c`
- `M` `native/src/vt_pino_thermal.c`
- `M` `native/src/vt_pq_verify.c`
- `M` `native/src/vt_wasm_vm.c`
- `M` `native/tests/test_black_swan.c`
- `M` `native/tests/test_unit_core.c`
- `A` `native/tests/test_wasm_atomic_layout.c`
- `M` `native/tests/test_wasm_vm.c`
- `A` `scripts/annotate_ci_failure.py`
- `A` `scripts/check_local.sh`
- `A` `scripts/check_release_build.sh`
- `A` `scripts/check_test_results.py`
- `M` `scripts/compile_vn_wasm.py`
- `A` `scripts/run_kvm_tests.sh`
- `A` `scripts/setup_android_ci.sh`
- `A` `scripts/test_keystore.sh`
- `A` `scripts/test_release_apks.py`
- `A` `scripts/test_rules.mjs`
- `A` `scripts/test_test_results.py`
- `M` `scripts/uinput_touch_injector.sh`
- `M` `scripts/validate_repo.py`
- `M` `scripts/verify_keystore.java`
- `A` `scripts/verify_release_apks.py`
- `A` `scripts/verify_rules_assets.py`
- `M` `vinext_dsl/bo_loc_cam_ung.vn`
- `M` `vinext_dsl/luat_xa_tu.vn`
