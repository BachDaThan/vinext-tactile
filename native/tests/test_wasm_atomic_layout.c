/* Shared C11/C++ header regression for 64-bit atomics on 32-bit Android x86.
 * Compile this translation unit in both languages and on 32/64-bit targets.
 * No JVM, allocator, Android HAL or cryptographic test doubles are involved. */
#include "vt_wasm_vm.h"
#include <assert.h>
#include <stdio.h>

#ifdef __cplusplus
#define VT_LAYOUT_ASSERT static_assert
#define VT_LAYOUT_ALIGNOF alignof
#else
#define VT_LAYOUT_ASSERT _Static_assert
#define VT_LAYOUT_ALIGNOF _Alignof
#endif

VT_LAYOUT_ASSERT(VT_LAYOUT_ALIGNOF(vt_wasm_hotswap_t) >= 8u,
                 "Wasm container must preserve 8-byte atomic alignment");
#define VT_CHECK_COUNTER(member) \
    VT_LAYOUT_ASSERT(offsetof(vt_wasm_hotswap_t, member) % 8u == 0u, \
                     #member " must be 8-byte aligned in C and C++")
VT_CHECK_COUNTER(swap_count);
VT_CHECK_COUNTER(reject_count);
VT_CHECK_COUNTER(fuel_trips);
VT_CHECK_COUNTER(total_calls);
VT_CHECK_COUNTER(total_steps);

static vt_wasm_hotswap_t container;

int main(void) {
    __atomic_store_n(&container.swap_count, 1u, __ATOMIC_RELAXED);
    __atomic_store_n(&container.reject_count, 2u, __ATOMIC_RELAXED);
    __atomic_store_n(&container.fuel_trips, 3u, __ATOMIC_RELAXED);
    __atomic_store_n(&container.total_calls, 4u, __ATOMIC_RELAXED);
    __atomic_store_n(&container.total_steps, 5u, __ATOMIC_RELAXED);
    uint64_t total = __atomic_load_n(&container.swap_count, __ATOMIC_RELAXED) +
                     __atomic_load_n(&container.reject_count, __ATOMIC_RELAXED) +
                     __atomic_load_n(&container.fuel_trips, __ATOMIC_RELAXED) +
                     __atomic_load_n(&container.total_calls, __ATOMIC_RELAXED) +
                     __atomic_load_n(&container.total_steps, __ATOMIC_RELAXED);
    if (total != 15u) {
        fputs("[FAIL] Wasm atomic stores/loads did not retain their values\n", stderr);
        return 1;
    }
    printf("[wasm-atomic-layout] size=%zu align=%zu swap_offset=%zu: atomic store/load PASS\n",
           sizeof(container), (size_t)VT_LAYOUT_ALIGNOF(vt_wasm_hotswap_t),
           offsetof(vt_wasm_hotswap_t, swap_count));
    return 0;
}
