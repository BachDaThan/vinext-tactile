CC      ?= gcc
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

BIN_DIR := native/bin

.PHONY: all pq-tool test bench zero-alloc-check validate clean

all: $(BIN_DIR)/test_unit_core $(BIN_DIR)/test_digital_twin $(BIN_DIR)/test_black_swan $(BIN_DIR)/test_pq_ota $(BIN_DIR)/pq_sign_tool

pq-tool: $(BIN_DIR)/pq_sign_tool

$(BIN_DIR):
	mkdir -p $(BIN_DIR)

$(BIN_DIR)/test_unit_core: $(CORE_SRCS) native/tests/test_unit_core.c | $(BIN_DIR)
	$(CC) $(CFLAGS) $^ -o $@ $(LDFLAGS)

$(BIN_DIR)/test_digital_twin: $(CORE_SRCS) native/tests/test_digital_twin.c | $(BIN_DIR)
	$(CC) $(CFLAGS) $^ -o $@ $(LDFLAGS)

$(BIN_DIR)/test_black_swan: $(CORE_SRCS) native/tests/test_black_swan.c | $(BIN_DIR)
	$(CC) $(CFLAGS) $^ -o $@ $(LDFLAGS)

$(BIN_DIR)/test_pq_ota: $(PQ_SRCS) native/tests/test_pq_ota.c | $(BIN_DIR)
	$(CC) -std=c11 -O3 -Wall -Wextra -Werror -Inative/include $^ -o $@ $(LDFLAGS)

$(BIN_DIR)/pq_sign_tool: $(PQ_SRCS) scripts/pq_sign_tool.c | $(BIN_DIR)
	$(CC) -std=c11 -O3 -Wall -Wextra -Werror -Inative/include $^ -o $@ $(LDFLAGS)

zero-alloc-check:
	@echo "[CHECK] Verifying zero dynamic allocation symbols in native/src/*.c..."
	@! grep -rnE '\b(malloc|calloc|realloc|free|aligned_alloc|strdup)\s*\(' native/src/ native/include/
	@echo "[CHECK] Verifying zero anti-cheat forbidden syscalls/hooks..."
	@! grep -rnE '\b(ptrace|LD_PRELOAD|process_vm_readv|process_vm_writev|dlopen)\b' native/ android/app/src/main/cpp/
	@echo "[CHECK] Compiling native core + PQ verifier with -O3 and inspecting undefined symbols..."
	@mkdir -p $(BIN_DIR)
	@$(CC) $(CFLAGS) -c $(CORE_SRCS)
	@$(CC) -std=c11 -O3 -Wall -Wextra -Werror -Inative/include -c $(PQ_SRCS)
	@mv *.o $(BIN_DIR)/
	@! nm -u $(BIN_DIR)/vt_*.o | grep -E '\b(malloc|calloc|realloc|free|mmap)\b'
	@echo "[PASS] Zero-allocation & anti-cheat static checks passed!"

test: all zero-alloc-check
	@echo "=== [1/4] C11 Core Unit Tests (v2.0) ==="
	./$(BIN_DIR)/test_unit_core
	@echo "=== [2/4] Faulty-Screen Digital Twin (Tier 1) ==="
	./$(BIN_DIR)/test_digital_twin
	@echo "=== [3/4] Black-Swan Stress & Hidden Edge-Case Suite ==="
	./$(BIN_DIR)/test_black_swan
	@echo "=== [4/4] Post-Quantum SLH-DSA-SHAKE-128f + VNVC OTA Verifier ==="
	./$(BIN_DIR)/test_pq_ota

validate:
	python3 scripts/validate_repo.py

clean:
	rm -rf $(BIN_DIR)
