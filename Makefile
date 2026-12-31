CC      ?= gcc
CXX     ?= c++
CFLAGS  ?= -std=c11 -O3 -Wall -Wextra -Werror -Wpedantic -Wshadow -Wconversion -Wno-sign-conversion -Inative/include
LDFLAGS ?= -lm

CORE_SRCS := \
	native/src/vt_one_euro.c \
	native/src/vt_lif_fifo.c \
	native/src/vt_pino_thermal.c \
	native/src/vt_dbscan_policy.c \
	native/src/vt_safety.c \
	native/src/vt_afk_guard.c \
	native/src/vt_ghost_mirror.c \
	native/src/vt_mezo.c \
	native/src/vt_heat_hyst.c \
	native/src/vt_engine.c

PQ_SRCS := native/src/vt_pq_verify.c
WASM_SRCS := native/src/vt_wasm_vm.c

HEADERS := $(wildcard native/include/*.h)
BIN_DIR := native/bin

.PHONY: all pq-tool wasm-rules verify-assets test bench zero-alloc-check validate check test-kvm clean

all: $(BIN_DIR)/test_wasm_atomic_layout $(BIN_DIR)/test_wasm_atomic_layout_cxx $(BIN_DIR)/test_unit_core $(BIN_DIR)/test_digital_twin $(BIN_DIR)/test_black_swan $(BIN_DIR)/test_pq_ota $(BIN_DIR)/pq_sign_tool $(BIN_DIR)/test_wasm_vm

pq-tool: $(BIN_DIR)/pq_sign_tool

$(BIN_DIR):
	mkdir -p $(BIN_DIR)

$(BIN_DIR)/test_wasm_atomic_layout: native/tests/test_wasm_atomic_layout.c $(HEADERS) | $(BIN_DIR)
	$(CC) $(CFLAGS) $< -o $@

$(BIN_DIR)/test_wasm_atomic_layout_cxx: native/tests/test_wasm_atomic_layout.c $(HEADERS) | $(BIN_DIR)
	$(CXX) -std=c++17 -O3 -Wall -Wextra -Werror -Inative/include -x c++ $< -o $@

$(BIN_DIR)/test_unit_core: $(CORE_SRCS) native/tests/test_unit_core.c $(HEADERS) | $(BIN_DIR)
	$(CC) $(CFLAGS) $(filter %.c,$^) -o $@ $(LDFLAGS)

$(BIN_DIR)/test_digital_twin: $(CORE_SRCS) native/tests/test_digital_twin.c $(HEADERS) | $(BIN_DIR)
	$(CC) $(CFLAGS) $(filter %.c,$^) -o $@ $(LDFLAGS)

$(BIN_DIR)/test_black_swan: $(CORE_SRCS) native/tests/test_black_swan.c $(HEADERS) | $(BIN_DIR)
	$(CC) $(CFLAGS) $(filter %.c,$^) -o $@ $(LDFLAGS)

$(BIN_DIR)/test_pq_ota: $(PQ_SRCS) native/tests/test_pq_ota.c $(HEADERS) | $(BIN_DIR)
	$(CC) -std=c11 -O3 -Wall -Wextra -Werror -Inative/include $(filter %.c,$^) -o $@ $(LDFLAGS)

$(BIN_DIR)/pq_sign_tool: $(PQ_SRCS) scripts/pq_sign_tool.c $(HEADERS) | $(BIN_DIR)
	$(CC) -std=c11 -O3 -Wall -Wextra -Werror -Inative/include $(filter %.c,$^) -o $@ $(LDFLAGS)

$(BIN_DIR)/test_wasm_vm: $(PQ_SRCS) $(WASM_SRCS) native/tests/test_wasm_vm.c $(HEADERS) | $(BIN_DIR)
	$(CC) -std=c11 -O3 -Wall -Wextra -Werror -Inative/include $(filter %.c,$^) -o $@ $(LDFLAGS) -pthread

wasm-rules: $(BIN_DIR)/pq_sign_tool
	python3 scripts/compile_vn_wasm.py \
		--out $(BIN_DIR)/tactile_rules.wasm \
		--sign-vnm1 $(BIN_DIR)/tactile_rules.wasm.vnm1 \
		--out-pub $(BIN_DIR)/tactile_rules.slhdsa.pub \
		--pq-tool $(BIN_DIR)/pq_sign_tool \
		--rules-version 220
	python3 scripts/compile_vn_wasm.py --emit-infinite-loop $(BIN_DIR)/evil_loop.wasm

zero-alloc-check:
	@echo "[CHECK] Verifying zero dynamic allocation symbols in native/src/*.c..."
	@! grep -rnE '\b(malloc|calloc|realloc|free|aligned_alloc|strdup|mmap)\s*\(' native/src/ native/include/
	@echo "[CHECK] Verifying zero anti-cheat forbidden syscalls/hooks..."
	@! grep -rnE '\b(ptrace|LD_PRELOAD|process_vm_readv|process_vm_writev|dlopen)\b' native/src/ native/include/ android/app/src/main/cpp/
	@echo "[CHECK] Compiling native core + PQ verifier + Wasm VM with -O3 and inspecting undefined symbols..."
	@mkdir -p $(BIN_DIR)
	@$(CC) $(CFLAGS) -c $(CORE_SRCS)
	@$(CC) -std=c11 -O3 -Wall -Wextra -Werror -Inative/include -c $(PQ_SRCS) $(WASM_SRCS)
	@mv *.o $(BIN_DIR)/
	@! nm -u $(BIN_DIR)/vt_*.o | grep -E '\b(malloc|calloc|realloc|free|mmap)\b'
	@echo "[PASS] Zero-allocation & anti-cheat static checks passed!"

test: all wasm-rules zero-alloc-check verify-assets
	@echo "=== [1/6] Retained C11 Core Unit Tests (v2.2.0) ==="
	./$(BIN_DIR)/test_unit_core
	@echo "=== [2/6] Faulty-Screen Digital Twin (Tier 1) ==="
	./$(BIN_DIR)/test_digital_twin
	@echo "=== [3/6] Black-Swan Stress & Hidden Edge-Case Suite ==="
	./$(BIN_DIR)/test_black_swan
	@echo "=== [4/6] Post-Quantum SLH-DSA-SHAKE-128f + VNVC OTA Verifier ==="
	./$(BIN_DIR)/test_pq_ota
	@echo "=== [5/6] WebAssembly 1.0 0-libc VM, BS-8 (Fuel/Tamper) & BS-9 (Hot-Swap) ==="
	./$(BIN_DIR)/test_wasm_vm

	@echo "=== [6/6] Shared C11/C++ Wasm Atomic Layout ==="
	./$(BIN_DIR)/test_wasm_atomic_layout
	./$(BIN_DIR)/test_wasm_atomic_layout_cxx
	@echo "=== Independent WebAssembly Runtime + CI Result Gate Tests ==="
	node scripts/test_rules.mjs
	python3 scripts/test_test_results.py
	python3 scripts/test_android_results.py
	python3 scripts/test_release_apks.py
	python3 scripts/test_workflow_contracts.py
	python3 scripts/test_owned_emulator.py
	@echo "[PASS] Native + Wasm + asset + CI-gate suites: hard_failures=0 skipped=0"

verify-assets: $(BIN_DIR)/pq_sign_tool
	python3 scripts/verify_rules_assets.py

check:
	bash scripts/check_local.sh

test-kvm:
	bash scripts/run_kvm_tests.sh

validate:
	python3 scripts/validate_repo.py

clean:
	rm -rf $(BIN_DIR)
