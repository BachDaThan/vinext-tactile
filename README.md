# ViNext Tactile v2.2.0

<p align="center"><img src="logo.svg" width="120" alt="ViNext Tactile" /></p>

Ứng dụng Android 8+ / API 26+ · MIT · `versionName = 2.2.0`, `versionCode = 6` cho cả Core và GuardPlugin.

> **Trạng thái nghiệm thu:** xem [checks của PR#5](https://github.com/BachDaThan/vinext-tactile/pull/5/checks) và comment kết quả vòng sửa focus. Run xanh `be39de5` là mốc lịch sử, không thay thế kiểm tra của PR head mới. Chỉ xem xét Merge khi mọi gate bắt buộc của head đều PASS; agent chưa merge main/publish APK hay kiểm thử M51 vật lý.

## Bản nâng cấp 2.2.0

| Bảo vệ nhiệt | Màn ≤5 điểm chạm / FIFO 320 B | Màn OEM 10 điểm |
|---|---|---|
| Bắt đầu siết lọc | **35,8°C** | 37,0°C |
| Khóa HeatGuard | **36,2°C** | 38,5°C |
| Nhả khóa | **<35,0°C** | <36,5°C |
| Tự xả nhiệt | Yêu cầu **Safe-Null Tầng 1, 1ms**, cooldown **18s** | Cùng chính sách |

- **ADPF (API 30+):** `getThermalHeadroom(30)` cách ít nhất 10 giây; `>=0,75` siết và đề xuất Safe-Null đón đầu. NaN/ngoại lệ/không hỗ trợ → bảo vệ bằng nhiệt độ. C11 loại dự báo quá hạn 20 giây khi xử lý sự kiện. Đây là tỷ lệ dự báo của OS, không phải phép đo độ dốc °C/s.
- **Pin:** ước lượng Q10/Arrhenius tương đối `2^((T-25)/10)` ở đường telemetry, không ở hot path; pin từ 39°C nhắc nghỉ tản nhiệt 3 phút bằng một nhịp rung nhẹ, kèm thông báo nếu được phép. Dashboard có kiểm tra/cấp quyền `POST_NOTIFICATIONS`.
- **Background Drain Guard / Auto-Eco:** khi không sạc, ngoài `RANKED_GAME`, dòng tiêu thụ `>450mA` gỡ overlay tia sáng và dừng VSync; nhả ở `<=350mA`. Poll 10s khi Eco/chưa nóng, vẫn 2,5s khi preheat/ADPF/HeatGuard, 15s khi màn tắt. Không tự kill ứng dụng khác và không ghi đè tùy chọn hiệu ứng của người dùng.
- **Wasm v220:** hai tệp `.vn` biên dịch thành WebAssembly 1.0 **403 B**, **0 imports**, 3 exports, 9 chú thích hợp đồng; capsule VNM1 **17.613 B**, ký/xác minh bằng triển khai SLH-DSA-SHAKE-128f sẵn có. Đối chiếu byte DSL ↔ assets ↔ APK trong CI.

## Kiến trúc được bảo toàn

- **Core:** `com.vinext.tactile`, không khai báo `BIND_ACCESSIBILITY_SERVICE`, C11/NDK 4 ABI, 16 KB page alignment.
- **GuardPlugin:** `com.vinext.tactile.plugin`, `canRetrieveWindowContent="false"`, không INTERNET, không native `.so`. CI kiểm tra APK release `<300.000 B` và chứng thư khớp Core.
- IPC `SUBSTRATE_BRIDGE` chỉ mức `signature`; hai APK dùng **cùng khóa PKCS12 ổn định**, JDK 17, `storePassword == keyPassword`.
- Zero-Shizuku mặc định: Tầng 1 gesture Safe-Null 1ms → Tầng 2 overlay 33ms khi xả thủ công ngoài game → Tầng 3 siết HeatGuard. **Mọi xả nhiệt tự động chỉ Tầng 1, không chớp 33ms**, kể cả nhắn tin. Shizuku vẫn là tùy chọn phụ.
- Không cấp phát động trong `native/src/*.c`; watchdog 200ms, vùng status/navigation bất khả xâm phạm và Vol+/Vol− giữ 1,5s được giữ lại.

> **Giới hạn thực tế:** overlay không chạm không thể thay thế/chặn cảm ứng của ứng dụng khác trên Android không root. Safe-Null là yêu cầu gesture Android, không phải API xả điện tụ phần cứng. Các bài test kiểm chứng engine và luồng Android nhận sự kiện, không chứng minh khả năng sửa màn hình vật lý, hạ máy về 32–34°C, hoặc không bao giờ bị OEM kill.

## Build / test cục bộ

Cần GCC/Clang với C++17, Make, Python 3, Node 22. Cho Android: **JDK 17**, **Gradle 8.11.1**, SDK 36/build-tools 36.0.0, NDK 27.0.12077973, CMake 3.22.1, `ANDROID_HOME` trỏ đúng SDK.

```sh
make check
```

Lệnh này chạy `make validate && make test`, build APK debug Core/Plugin và Robolectric. Thiếu toolchain sẽ **thất bại rõ ràng**, không tính Android là pass. Chỉ chạy phần portable:

```sh
make validate && make test
```

Với emulator Android API 31+ đã boot, có `/dev/kvm`, adb và SDK:

```sh
make test-kvm
```

## Kiểm chứng ba tầng và phát hành

1. **C11:** Digital Twin, BS-1..11 (BS-8/9 ở Wasm suite), ADPF/NaN/expiry, Q10, FIFO, watchdog/chord, zero-allocation; thực thi DSL bằng cả C VM và WebAssembly của Node.
2. **Robolectric:** kịch bản mới chạy **API 26, 30, 31, 35**, mô phỏng HAL Android nhưng thực thi reader/controller/service/Canvas/notification thật. XML gate từ chối test lỗi, thiếu hoặc `skipped`.
3. **KVM CI:** Android **API 31 và 35**, `reactivecircus/android-emulator-runner@v2`; bơm sensor `36.4/39.2`, đồng thời bơm nhiệt pin bằng `dumpsys battery` (sensor nhiệt môi trường không phải nhiệt pin); JNI + Wasm v220 + `MotionEvent` qua cửa sổ Activity, foreground survival trong thời gian kịch bản.

Workflow chỉ publish cả **`ViNext-Tactile-Core-release.apk`**, **`ViNext-Tactile-GuardPlugin-release.apk`**, `.vnvc`, `.wasm`, `.vnm1`, public key lên Releases `latest` sau khi merge/push `main` và **cả ba tầng thành công**. Phải cấu hình sẵn `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`; `KEY_PASSWORD` nếu có phải trùng mật khẩu store. Không tự tạo khóa thay thế khi cấu hình sai.

## Kết quả — không trộn Sandbox với CI

Ba vòng sandbox sau nâng cấp: `make validate && make test` thành công; vòng cuối 6,932s, kể cả regression atomic ABI C11/C++17. Engine **2.536 B**, BS-11 **0/70 chặn nhầm** cho mỗi chế độ, Node Wasm **3.962 kiểm tra**, `hard_failures=0`, `skipped=0` cho những suite đã chạy. Số đo thời gian phụ thuộc máy; xem log/báo cáo kiểm toán.

**Lịch sử trước bản sửa focus:** [run thủ công52324200935](https://github.com/BachDaThan/vinext-tactile/actions/runs/52324200935) trên `be39de5` SUCCESS (103/103, V22036/36, Release Audit, Tier1 và cả hai KVM). Tuy nhiên [lượt PR52327683148](https://github.com/BachDaThan/vinext-tactile/actions/runs/52327683148) trên `bdee5a4` sau đó **FAIL ở KVM35**: cửa sổ test không nhận focus trước OS injection. Tier1, Robolectric103/103, Release Audit và KVM31 của lượt PR vẫn PASS; không dùng run cũ để coi PR mới đã xanh.

**Bản sửa focus:** fixture emulator lưu/khôi phục screen timeout và đánh thức/mở keyguard; test yêu cầu interactive/unlocked/resumed/attached/visible/focus thật trước injection. Regression chủ động sleep → wake, rồi vẫn bắt đủ22 SOURCE_TOUCHSCREEN samples qua InputDispatcher tới View và JNI. KEEP_SCREEN_ON chỉ gắn View test; không thêm wakelock/lockscreen bypass hay sửa app/Plugin/native production. Khi fail lưu trạng thái WindowManager/Power/Activity và log focus, không retry/skip để che lỗi.

**Vòng cuối truy vết22 mẫu:** lượt [52411350177](https://github.com/BachDaThan/vinext-tactile/actions/runs/52411350177) trên `cff5a16` đã qua focus nhưng API35 chỉ tăng native counter19/22; các gate khác xanh, PR khi đó vẫn chưa đạt. `totalEvents` không đếm nhánh Zero-Drain trước screen-on nên chưa đủ kết luận InputDispatcher làm mất3 mẫu chỉ từ rect edge-to-edge. Bản sửa mới đợi service/native hoàn tất sleep→wake, chọn đường đi giữa vùng an toàn theo system bars/cutout/system+mandatory gesture insets với margin32dp, rồi gửi một mẫu mỗi frame và chờ receipt đúng timestamp/action/gesture cùng native delta=1. Log cả22 seq với raw/local XY, history và counter trước–sau; giữ toàn bộ22 OS injections và assertions, không gọi tắt JNI hay dùng callback khác bù mẫu thiếu.

**Kết quả head cuối:** xem [PR#5/checks](https://github.com/BachDaThan/vinext-tactile/pull/5/checks) và mô tả/comment PR. Người dùng cấp phép đúng1 vòng mới cho đợt22-receipt/insets này, dùng một push để kích hoạt `pull_request/synchronize`; không dispatch/rerun/push thêm sau kết quả. Local `make validate && make test` PASS,14 report/annotation và11 release-parser regressions PASS không thay thế Android/KVM.

**Blocker attach đã đóng:** không phải service chưa kích hoạt restore hoặc WindowManager shadow chỉ ghi danh sách. Test cũ coi một lần `idleFor(48ms)` là3 frame, trong khi poll có thể thêm View ở cuối lần idle và traversal cần frame tiếp theo. Test mới chờ từng pha qua tick16ms có giới hạn, giữ kiểm chứng registration/parent/attach/VSync và gỡ/detach khi bật Eco lại. Log cả4 API xác nhận registered=true/parent=ViewRootImpl/attached=false → sau1 tick attached=true/VSync=true → Eco bật lại unregister/detach/VSync=false, vẫn giữ tùy chọn người dùng. Không ép callback attach hay giảm số test/assertions.

**Điều kiện bàn giao:** chỉ khi Tier1, Robolectric103/103 (V22036/36,0 lỗi/skip), Release Audit và cả hai KVM của head cần kiểm tra thực sự PASS. Job publish trên nhánh cố ý SKIPPED, không tính là production signing PASS; chưa merge/tag/publish hay đổi khóa ký. Các bản APK audit dùng identity CI tạm, không chứng minh khóa production.

Chi tiết số đo, URL CI, trạng thái nghiệm thu và giới hạn trong [báo cáo bàn giao](docs/OMEGA_V2_2_0_AUDIT.md). Không có phép đo điện thoại M51 thật trong sandbox.

## Tài liệu

- [Kiểm toán v2.2.0: đối chiếu thuật toán, kết quả, tệp thay đổi, giới hạn](docs/OMEGA_V2_2_0_AUDIT.md)
- [Kiến trúc Split-Substrate](docs/ARCHITECTURE.md)
- [Hardware Profiler](docs/HARDWARE_PROFILER.md)
- [An toàn và giới hạn nền tảng](docs/SAFETY_AND_ANTICHEAT.md)
