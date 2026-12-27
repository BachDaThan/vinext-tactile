<p align="center">
  <img src="logo.svg" width="112" height="112" alt="ViNext Tactile Logo" />
</p>

<h1 align="center">ViNext Tactile v2.1.0</h1>

<p align="center">
  <strong>Lá chắn cảm ứng Zero-Root · Split-Substrate sạch Play Protect · Lõi ngôn ngữ tiếng Việt ViNext (.vn → WebAssembly 1.0 0-libc Hot-Swap) · Xác thực hậu lượng tử SLH-DSA-SHAKE-128f</strong>
</p>

<p align="center">
  <a href="https://github.com/BachDaThan/vinext-tactile/releases/latest">
    <img src="https://img.shields.io/badge/Tải%20APK-v2.0.0%20Core%20%2B%20GuardPlugin-0EA5E9?style=for-the-badge&logo=android" alt="Download Release APKs" />
  </a>
  <img src="https://img.shields.io/badge/Android-8.0–16%20(API%2026–36)-10B981?style=for-the-badge" alt="Android 8.0-16" />
  <img src="https://img.shields.io/badge/License-MIT-6366F1?style=for-the-badge" alt="MIT License" />
</p>

---

## Nâng cấp Giai đoạn 3 — `ViNext Tactile v2.1.0` (`versionCode = 4`)

6. **Ngôn ngữ tiếng Việt `ViNext` (`.vn`) → WebAssembly 1.0 `0-libc` Hot-Swap Micro-Kernel**
   - `vinext_dsl/bo_loc_cam_ung.vn` & `vinext_dsl/luat_xa_tu.vn`: viết quy tắc cảm ứng & luật xả tụ bằng tiếng Việt chuẩn `ViNext` kèm 8 hợp đồng `@require` / `@ensure`.
   - `scripts/compile_vn_wasm.py`: biên dịch thuần Python stdlib sang **`tactile_rules.wasm` (`309 B`, `0 import`, `3 export`)**, đóng gói header **`VNM1 48 B`** + chữ ký hậu lượng tử **`SLH-DSA-SHAKE-128f`** (`tactile_rules.wasm.vnm1`, `17,519 B`).
   - `native/src/vt_wasm_vm.c`: máy ảo WebAssembly 1.0 `0-libc` C11 thuần (**`0 malloc`**, **`0 stdlib.h`**), giới hạn **`Instruction Fuel Guard = 512 bước`**, nạp nóng nguyên tử **2 vùng đệm (`slots[2]`) + atomic reader refcount (`BS-9`: 50,000 reads / 3,364 swaps, `0` lỗi)**.
   - **`ContextModeSwitcher.kt`**: tự chuyển đổi 3 ngữ cảnh (*Leo Rank* / *Lướt Web - Đọc Truyện* / *Ngủ Đông `SCREEN_OFF` 0% CPU*).
   - **`OtaUpdateManager.kt`**: tải & nạp nóng `tactile_rules.wasm.vnm1` từ GitHub Releases mà không cần cài lại APK.

---

## Tổng quan nền tảng v2.0.0 (được bảo toàn 100%)

1. **Split-Substrate (Play Protect Enhanced Fraud Protection Clean)**
   - **`ViNext-Tactile-Core-release.apk`** (`com.vinext.tactile`): **KHÔNG chứa `BIND_ACCESSIBILITY_SERVICE`** — cài đặt và cập nhật OTA 1 chạm trơn tru. Chứa UI Material 3, lõi C11 `libvinext_tactile.so`, `HardwareProfiler`, App Picker tìm kiếm không dấu, `OtaUpdateChecker` hậu lượng tử, và overlay đảo cực 33ms.
   - **`ViNext-Tactile-GuardPlugin-release.apk`** (`com.vinext.tactile.plugin`, `< 300 KB`, **0 native `.so`**): Tách riêng `TactileAccessibilityService` (`canRetrieveWindowContent="false"`) chỉ để xả tụ Safe-Null 1ms và nghe phím cứng khẩn cấp `Vol+ & Vol-` giữ 1.5s.
   - Giao tiếp khóa cứng bằng `android:protectionLevel="signature"` (`com.vinext.tactile.permission.SUBSTRATE_BRIDGE`), cả 2 APK ký bởi **cùng 1 khóa PKCS12 JDK 17**.

2. **Xả tụ sinh học 3 tầng Zero-Shizuku**
   - **Tầng 1 (Safe-Null Kernel InputDispatcher Flush):** qua Guard Plugin `dispatchGesture()` tại điểm mù hình học `(width - 1, height / 2)`, `0px`, `1ms`.
   - **Tầng 2 (33ms OLED Polarity Inversion):** overlay không chạm chớp `#000000` (16ms) → `#FFFFFF` (17ms) trung hòa điện tích bề mặt.
   - **Tầng 3 (HeatGuard Hysteresis):** bật siết nhiệt & đề xuất xả tụ khi `≥ 38.5°C`, chỉ nhả khi `< 36.5°C` (triệt dao động bang-bang).
   - *Shizuku được giữ thuần túy là tùy chọn phụ nếu người dùng đã cấp quyền.*

3. **Lõi C11 Chrono-Phase v2.0 (`-std=c11 -O3 -Wall -Wextra -Werror`)**
   - **Kích thước thực đo (sandbox):** `sizeof(vt_engine_t) = 2496 bytes` (chỉ **30.5%** ngân sách `8192 B` L1 cache).
   - **Độ trễ thực đo (200,000 events):** **`147.2 ns/event`** (`0.147 µs/event`).
   - **0 malloc / 0 free / 0 mmap** trên toàn bộ `native/src/*.c` (gồm cả `vt_pq_verify.c`).
   - Mới trong v2.0: `Choreographer` VSync-locked extrapolation, `Kinematic Ghost-Mirror Disentangler`, `On-Device O(1) MeZO Micro-Tuner` (`β`, `τ_ms`), `HeatGuard Hysteresis`, và cổng FFI đơn nhất (`vt_engine_process_touch_vsync`).

4. **App Picker & tìm kiếm tiếng Việt tức thì (`fold()`)**
   - Nút **`+ Thêm ứng dụng`** mở hộp thoại Material 3 hiển thị app người dùng cài (icon, tên, packageName), hỗ trợ tìm không dấu (`đ -> d`, bỏ dấu kết hợp, chữ thường) `< 1 ms`.

5. **Xác thực OTA hậu lượng tử (`SLH-DSA-SHAKE-128f` + `VNVC 48B`)**
   - `native/src/vt_pq_verify.c` kế thừa FIPS 202 (`SHA3-256`, `SHAKE256`) & FIPS 205 `SLH-DSA-SHAKE-128f` constant-time (`0 div/idiv`, `0 malloc` nhờ streaming Keccak absorb/squeeze) từ `BachDaThan/ViNext`.

---

## Số liệu kiểm chứng thực tế (Phân tách trung thực)

### A. Chạy trực tiếp trong Sandbox (Linux x86_64 GCC, `make test && make validate`)
- `sizeof(vt_engine_t) = 2496 B` (`<= 8192 B`), `avg latency = 147.2 ns/event` (`0.147 µs/event`).
- `twin-5pt`: `real_blocked=0.00%`, `dup_rejected=99.8%`.
- `twin-crack`: `ghost_100hz_rejected=99.8%`, `real_blocked=0.00%`.
- `twin-120hz`: `wet_palm_rejected=100.0%`, `real_blocked=0.00%`.
- `BS-1` (50cps + 100Hz @ 41°C): `storm_dropped=99/100`, `real_blocked=0/34`, `ic=38.2°C`.
- `test_pq_ota`: Chứng thư `VNVC 48B` + `SLH-DSA-SHAKE-128f` (`17,170 B`) xác thực & chặn giả mạo fail-closed OK.

### B. Chạy trên GitHub Actions CI (`ubuntu-latest` Android SDK 36 + NDK 27 + KVM Emulator)
- **Tier 1:** `make test` + `python3 scripts/validate_repo.py`.
- **Tier 2:** Robolectric API 26/30/34/35 (`:app:testDebugUnitTest` + `:plugin:assembleDebug`).
- **Tier 3:** Máy ảo KVM thật API 34 (`:app:connectedDebugAndroidTest`, `:app:installDebug :plugin:installDebug`, `uinput_touch_injector.sh`).
- **Release:** Build & ký chung PKCS12 JDK 17 cho cả `ViNext-Tactile-Core-release.apk` (4 ABI, 16 KB align) và `ViNext-Tactile-GuardPlugin-release.apk` (`< 300 KB`, 0 `.so`), kiểm khớp SHA-256 cert, sinh & kiểm chứng `.vnvc` bằng `pq_sign_tool`, đăng lên GitHub Releases tag `latest`.

---

## Tài liệu chi tiết
- [Kiến trúc hệ thống & Split-Substrate v2.0](docs/ARCHITECTURE.md)
- [An toàn, Play Protect & Chống Anti-Cheat](docs/SAFETY_AND_ANTICHEAT.md)
- [Hardware Profiler & Tinh chỉnh cảm ứng](docs/HARDWARE_PROFILER.md)
