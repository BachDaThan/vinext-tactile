# Kiến trúc hệ thống ViNext Tactile v2.0.0 (`ABI 2`)

## 1. Split-Substrate (Play Protect Clean)

```
┌─────────────────────────────────────────┐        SUBSTRATE_BRIDGE        ┌──────────────────────────────────┐
│  ViNext Tactile Core (com.vinext.tactile)│  (protectionLevel="signature") │ Guard Plugin (.plugin, < 300 KB) │
│  • 0 BIND_ACCESSIBILITY_SERVICE         │◄────── EMERGENCY_CHORD ────────│ • TactileAccessibilityService    │
│  • UI Material 3 + App Picker fold()    │                                │ • canRetrieveWindowContent=false │
│  • libvinext_tactile.so (2496 B / 147ns)│─────── SAFE_NULL_FLUSH ───────►│ • dispatchGesture(w-1, h/2, 1ms) │
│  • 33ms OLED Polarity Inversion Overlay │                                │ • Vol+ & Vol- 1.5s chord filter  │
│  • SLH-DSA-SHAKE-128f VNVC OTA Verifier │                                │ • 0 native .so libraries         │
└─────────────────────────────────────────┘                                └──────────────────────────────────┘
```

Cả hai APK được ký bằng **cùng một khóa PKCS12 JDK 17** trong CI (`KEY_PASSWORD == KEYSTORE_PASSWORD`) và kiểm tra đối chiếu SHA-256 certificate trước khi publish lên GitHub Releases.

## 2. Lõi C11 Chrono-Phase v2.0 (Single-Gate FFI)

| Module | File | Vai trò |
|---|---|---|
| Single-Gate Engine | `vt_engine.c` | Cổng duy nhất `vt_engine_process_touch_vsync`, `VT_ENGINE_MAGIC = VTA2`, `sizeof = 2496 B` |
| 1€ Filter + VSync | `vt_one_euro.c` | Chặn rung trong dead-band, dự đoán vận tốc kẹp cứng tới mốc `next_vsync_us` của `Choreographer` |
| Ghost-Mirror Disentangler | `vt_ghost_mirror.c` | Phát hiện và loại bóng ma đối xứng ngang/dọc do nhiễu đường quét RX/TX màn linh kiện |
| MeZO O(1) Micro-Tuner | `vt_mezo.c` | Tự tinh chỉnh `beta` và `tau_ms` tại chỗ khi người dùng chủ động bấm xả tụ |
| LIF Time-Surface | `vt_lif_fifo.c` | Bộ đệm màng xung động học `tau_ms` (mặc định `15.0ms`, điều chỉnh bởi MeZO) |
| PINO 1D Heat PDE | `vt_pino_thermal.c` | Ước lượng nhiệt IC cảm ứng từ nhiệt độ pin + dòng sạc/xả |
| HeatGuard Hysteresis | `vt_heat_hyst.c` | Khóa trễ nhiệt `38.5°C` bật / `36.5°C` nhả, triệt dao động bật/tắt liên tục |
| DBSCAN + 1.58-bit Policy | `vt_dbscan_policy.c` | Phát hiện điểm nóng ghost-touch theo không gian và tự siết ngưỡng |
| Safety & Watchdog | `vt_safety.c` | Watchdog 200ms Fail-Open, vùng bất khả xâm phạm nav/status bar, Vol+/Vol- 1.5s |
| AFK Guard | `vt_afk_guard.c` | IMU + Proximity phát hiện đặt máy nằm yên và kích hoạt xả tụ sau 150ms khi nhấc lên |
| Post-Quantum Verifier | `vt_pq_verify.c` | FIPS 202 (`SHA3-256`, `SHAKE256`) + FIPS 205 `SLH-DSA-SHAKE-128f` CT + `VNVC 48B`, **0 `malloc`**, **0 `div`/`idiv`** |

## 3. Xả tụ sinh học 3 tầng Zero-Shizuku (`ZeroShizukuFlushCoordinator.kt`)

1. **Safe-Null Kernel InputDispatcher Flush**: gửi broadcast khóa chữ ký sang Guard Plugin → bắn `dispatchGesture()` `0px / 1ms` tại `(width - 1, height / 2)`.
2. **33ms OLED Polarity Inversion**: `PolarityInversionOverlay` chớp khung `#000000` (`16ms`) rồi `#FFFFFF` (`17ms`).
## 4. Giai đoạn 3 — Máy ảo WebAssembly 1.0 `0-libc` (`vt_wasm_vm.c`) & Hot-Swap `VNM1`

```
vinext_dsl/*.vn ──► scripts/compile_vn_wasm.py ──► tactile_rules.wasm (309 B, 0 imports)
                                                        │
                                                        ▼ (pq_sign_tool: VNM1 48B + VNVC + SLH-DSA-SHAKE-128f)
                                               tactile_rules.wasm.vnm1 (17,519 B)
                                                        │
                        ┌───────────────────────────────┴───────────────────────────────┐
                        ▼                                                               ▼
            Bundled APK assets/                                         GitHub Releases OTA (~17 KB)
                        └───────────────────────► vt_wasm_hotswap_vnm1 ◄────────────────┘
                                                    • NIST FIPS 202 SHA3-256
                                                    • FIPS 205 SLH-DSA-SHAKE-128f CT
                                                    • Atomic Double-Buffer (readers[2])
                                                    • Instruction Fuel Guard (<= 512 steps)
```

- Thời gian thực thi thực đo (sandbox): **`203.2 ns/call`** (`0.203 µs/call`).
- Ngắt vòng lặp vô tận (`BS-8b`): `513 steps` / **`2.88 µs`**, fail-closed về công thức C11 gốc.
- Chuyển đổi nguyên tử giữa bão chạm (`BS-9`): `50,000` lượt đọc + `3,364` lượt hoán đổi đồng thời, **`0` rơi sự kiện / `0` corrupt**.
- `ContextModeSwitcher`: 3 chế độ (`RANKED_GAME`, `DAILY_READING`, `HIBERNATE_AUDIO`).

