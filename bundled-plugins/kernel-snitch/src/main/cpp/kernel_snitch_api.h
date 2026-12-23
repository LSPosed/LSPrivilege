// SPDX-License-Identifier: MIT
// Copyright (c) 2024-2026 Lukas Maar
// GhostLock adapter copyright (c) 2026 LSPrivilege contributors
#ifndef KS_API_H
#define KS_API_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define KS_ABI_VERSION 1U

enum ks_status {
    KS_STATUS_FOUND = 0,
    KS_STATUS_NOT_FOUND = 1,
    KS_STATUS_INVALID_REQUEST = 2,
    KS_STATUS_SYSTEM_ERROR = 3,
    KS_STATUS_DEADLINE = 4,
    KS_STATUS_CLEANUP_UNKNOWN = 5,
    KS_STATUS_INVALID_ADDRESS = 6,
};

enum ks_stage {
    KS_STAGE_VALIDATE = 0,
    KS_STAGE_SETUP = 1,
    KS_STAGE_COLLISIONS = 2,
    KS_STAGE_SCAN = 3,
    KS_STAGE_CLEANUP = 4,
    KS_STAGE_COMPLETE = 5,
};

struct ks_find_request {
    uint32_t struct_size;
    uint32_t abi_version;
    uint64_t mm_struct_slab_size;
    uint32_t mm_slab_order;
    uint32_t thread_count;
    uint32_t collision_count;
    uint32_t waiter_count;
    uint32_t pin_cpu;
    uint32_t possible_cpu_count;
    uint32_t flags;
    uint64_t direct_map_start;
    uint64_t direct_map_end;
    uint64_t canonical_address_mask;
    uint64_t canonical_address_value;
    uint64_t deadline_monotonic_ns;
};

struct ks_find_result {
    uint32_t struct_size;
    uint32_t abi_version;
    uint32_t status;
    uint32_t stage;
    int32_t system_errno;
    uint32_t cleanup_complete;
    uint64_t mm_struct_address;
    uint64_t canonical_mm_struct_address;
    uint64_t elapsed_ns;
    uint64_t owner_pid;
    uint64_t owner_start_time_ticks;
    uint64_t attempted_candidates;
    uint64_t futex_table_size;
    uint32_t collision_count;
    uint32_t reserved;
};

#if defined(_WIN32)
#define KS_EXPORT __declspec(dllexport)
#else
#define KS_EXPORT __attribute__((visibility("default")))
#endif

KS_EXPORT int ks_find_mm_struct_exact(
    const struct ks_find_request *request,
    struct ks_find_result *result
);

#ifdef __cplusplus
}
#endif

#endif
