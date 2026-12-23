// SPDX-License-Identifier: MIT
#ifndef GLKS_BOUNDS_H
#define GLKS_BOUNDS_H

#include <stddef.h>
#include <stdint.h>

static inline uint64_t glks_min_u64(uint64_t left, uint64_t right) {
    return left < right ? left : right;
}

static inline uint64_t glks_saturating_add_u64(uint64_t left, uint64_t right) {
    return UINT64_MAX - left < right ? UINT64_MAX : left + right;
}

static inline int glks_is_power_of_two_u64(uint64_t value) {
    return value != 0U && (value & (value - 1U)) == 0U;
}

static inline uint64_t glks_canonicalize_address(
    uint64_t address,
    uint64_t mask,
    uint64_t value
) {
    return (address & ~mask) | (value & mask);
}

static inline int glks_address_in_interval(uint64_t address, uint64_t start, uint64_t end) {
    return address >= start && address < end;
}

#endif
