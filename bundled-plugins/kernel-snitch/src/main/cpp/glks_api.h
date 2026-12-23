// SPDX-License-Identifier: MIT
// Copyright (c) 2024-2026 Lukas Maar
// GhostLock adapter copyright (c) 2026 LSPrivilege contributors
#ifndef GLKS_API_H
#define GLKS_API_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define GLKS_ABI_VERSION 1U

enum glks_status {
    GLKS_STATUS_FOUND = 0,
    GLKS_STATUS_NOT_FOUND = 1,
    GLKS_STATUS_INVALID_REQUEST = 2,
    GLKS_STATUS_SYSTEM_ERROR = 3,
    GLKS_STATUS_DEADLINE = 4,
    GLKS_STATUS_CLEANUP_UNKNOWN = 5,
    GLKS_STATUS_INVALID_ADDRESS = 6,
};

enum glks_stage {
    GLKS_STAGE_VALIDATE = 0,
    GLKS_STAGE_SETUP = 1,
    GLKS_STAGE_COLLISIONS = 2,
    GLKS_STAGE_SCAN = 3,
    GLKS_STAGE_CLEANUP = 4,
    GLKS_STAGE_COMPLETE = 5,
};

struct glks_find_request {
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

struct glks_find_result {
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
#define GLKS_EXPORT __declspec(dllexport)
#else
#define GLKS_EXPORT __attribute__((visibility("default")))
#endif

GLKS_EXPORT int glks_find_mm_struct_exact(
    const struct glks_find_request *request,
    struct glks_find_result *result
);

#ifdef __cplusplus
}
#endif

#endif
