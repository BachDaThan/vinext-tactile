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
	native/src/vt_engine.c

BIN_DIR := native/bin

.PHONY: all test bench zero-alloc-check validate clean

all: $(BIN_DIR)/test_unit_core $(BIN_DIR)/test_digital_twin $(BIN_DIR)/test_black_swan

$(BIN_DIR):
	mkdir -p $(BIN_DIR)

$(BIN_DIR)/test_unit_core: $(CORE_SRCS) native/tests/test_unit_core.c | $(BIN_DIR)
	$(CC) $(CFLAGS) $^ -o $@ $(LDFLAGS)

$(BIN_DIR)/test_digital_twin: $(CORE_SRCS) native/tests/test_digital_twin.c | $(BIN_DIR)
	$(CC) $(CFLAGS) $^ -o $@ $(LDFLAGS)

$(BIN_DIR)/test_black_swan: $(CORE_SRCS) native/tests/test_black_swan.c | $(BIN_DIR)
	$(CC) $(CFLAGS) $^ -o $@ $(LDFLAGS)

zero-alloc-check:
	@echo "[CHECK] Verifying zero dynamic allocation symbols in native/src/*.c..."
	@! grep -rnE '\b(malloc|calloc|realloc|free|aligned_alloc|strdup)\s*\(' native/src/ native/include/
	@echo "[CHECK] Verifying zero anti-cheat forbidden syscalls/hooks..."
	@! grep -rnE '\b(ptrace|LD_PRELOAD|process_vm_readv|process_vm_writev|dlopen)\b' native/ android/app/src/main/cpp/
	@echo "[CHECK] Compiling native core with -O3 and inspecting undefined symbols..."
	@mkdir -p $(BIN_DIR)
	@$(CC) $(CFLAGS) -c $(CORE_SRCS)
	@mv *.o $(BIN_DIR)/
	@! nm -u $(BIN_DIR)/vt_*.o | grep -E '\b(malloc|calloc|realloc|free|mmap)\b'
	@echo "[PASS] Zero-allocation & anti-cheat static checks passed!"

test: all zero-alloc-check
	@echo "=== [1/3] C11 Core Unit Tests ==="
	./$(BIN_DIR)/test_unit_core
	@echo "=== [2/3] Faulty-Screen Digital Twin (Tier 1) ==="
	./$(BIN_DIR)/test_digital_twin
	@echo "=== [3/3] Black-Swan Stress & Hidden Edge-Case Suite ==="
	./$(BIN_DIR)/test_black_swan

validate:
	python3 scripts/validate_repo.py

clean:
	rm -rf $(BIN_DIR)
