# An toàn, Play Protect & Chống Anti-Cheat (v2.0.0)

## 1. Zero Anti-Cheat Risk
- **0 Root**, **0 `ptrace`**, **0 `LD_PRELOAD`**, **0 `process_vm_readv` / `process_vm_writev`**, **0 sửa tệp game**, **0 đọc bộ nhớ tiến trình khác**.
- Kiểm tra tự động ở mỗi lần chạy `make test` (`zero-alloc-check`) và `python3 scripts/validate_repo.py`.

## 2. Sạch Google Play Protect (Enhanced Fraud Protection)
- APK chính **`ViNext-Tactile-Core-release.apk`** **không khai báo `BIND_ACCESSIBILITY_SERVICE`**.
- Dịch vụ hỗ trợ được tách riêng sang **`ViNext-Tactile-GuardPlugin-release.apk`** với:
  - `android:canRetrieveWindowContent="false"` (không bao giờ đọc nội dung văn bản trên màn hình).
  - Không chứa thư viện native `.so` (`< 300 KB`).
  - Không có quyền `INTERNET`.
- Kênh IPC giữa Core và Plugin khóa cứng bằng `android:protectionLevel="signature"` (`com.vinext.tactile.permission.SUBSTRATE_BRIDGE`).

## 3. Xác thực OTA hậu lượng tử (Fail-Closed)
- Định dạng chứng thư **`VNVC`** (`48 B` header: magic `VNVC`, version `1`, `payload_len`, `SHA3-256(payload)`, `proof_len` + chữ ký `SLH-DSA-SHAKE-128f` `17,088 B`).
- `vt_pq_verify.c` chạy thuần C11 streaming zero-alloc, constant-time, so khớp thẻ bằng `ct_memeq`, fail-closed mọi trường hợp lệch chữ ký, độ dài hoặc SHA3-256.

## 4. Cơ chế cứu hộFail-Open bất biến
- **Watchdog 200ms**: kẹt cảm ứng liên tục `≥ 200ms` tự động mở toàn bộ touch đi qua.
- **Tổ hợp phím cứng `Vol+` + `Vol-` giữ `1.5s`**: qua Guard Plugin ngắt khẩn cấp toàn bộ bộ lọc.
- **Vùng bất khả xâm phạm**: status bar và navigation bar luôn `DECISION_BYPASS_SAFE_ZONE`.
- **`SCREEN_OFF`**: đưa engine về trạng thái ngủ đông `0% CPU`.
