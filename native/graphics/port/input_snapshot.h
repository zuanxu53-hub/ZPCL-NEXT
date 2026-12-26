#pragma once
#include <stdbool.h>
#include <stdint.h>
#include <stdatomic.h>

// One atomic publication: readers never combine dimensions from different surfaces.
static inline uint64_t pack_surface_size(int w, int h) {
    return w > 0 && h > 0 ? ((uint64_t)w << 32) | (uint32_t)h : 0;
}

static inline void unpack_surface_size(uint64_t size, int *w, int *h) {
    *w = (int)(size >> 32);
    *h = (int)(uint32_t)size;
}

#define KEY_WORDS(n) (((n) + 63) / 64)
typedef _Atomic(uint64_t) KeyWord;

static inline void set_pressed(KeyWord *keys, unsigned code, bool down) {
    uint64_t mask = UINT64_C(1) << (code % 64);
    if (down) atomic_fetch_or_explicit(&keys[code / 64], mask, memory_order_relaxed);
    else atomic_fetch_and_explicit(&keys[code / 64], ~mask, memory_order_relaxed);
}

// The SDL driver owns its live keyboard array. Never modify or cache that array.
static inline void merge_pressed(bool *out, unsigned count, const bool *real, int n,
                                 const KeyWord *keys) {
    unsigned copied = !real || n <= 0 ? 0 : (unsigned)n < count ? (unsigned)n : count;
    if (copied) __builtin_memcpy(out, real, copied * sizeof(*out));
    if (copied < count) __builtin_memset(out + copied, 0, (count - copied) * sizeof(*out));
    for (unsigned i = 0; i < KEY_WORDS(count); ++i) {
        uint64_t bits = atomic_load_explicit(&keys[i], memory_order_relaxed);
        while (bits) {
            unsigned code = i * 64 + (unsigned)__builtin_ctzll(bits);
            if (code < count) out[code] = true;
            bits &= bits - 1;
        }
    }
}
