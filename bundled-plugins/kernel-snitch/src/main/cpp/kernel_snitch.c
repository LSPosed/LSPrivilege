// SPDX-License-Identifier: MIT
// Copyright (c) 2024-2026 Lukas Maar
// GhostLock blocking adapter copyright (c) 2026 LSPrivilege contributors
//
// Algorithm source: lukasmaar/kernelsnitch@3464f1e136f9ddbc342cb928ed73e51a8e998546.
// Local changes make CPU-table sizing explicit, bound the direct-map scan, and
// give every waiter/scan thread an invocation-local wake/join owner.
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif

#include "glks_api.h"
#include "glks_bounds.h"
#include "glks_cleanup.h"
#include "futex_hash.h"
#include "glks_thread_owner.h"
#include "glks_terminal.h"

#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <linux/futex.h>
#include <pthread.h>
#include <sched.h>
#include <stdatomic.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <time.h>
#include <unistd.h>

#define GLKS_PAGE_SIZE 4096ULL
#define GLKS_FUTEX_SPACE_SIZE (64ULL << 30U)
#define GLKS_COARSE_SIZE (1ULL << 30U)
#define GLKS_COLLISION_MULTIPLE 4ULL
#define GLKS_MEASURE_SAMPLES 16U
#define GLKS_MEASURE_AVERAGE 8U
#define GLKS_THRESHOLD_MULTIPLE 10ULL
#define GLKS_FLAG_MTE_TAG_SWEEP 1U
#define GLKS_THREAD_REAP_TIMEOUT_NS (100ULL * 1000ULL * 1000ULL)

struct glks_context;

struct glks_waiter_arg {
    struct glks_context *context;
    atomic_int *tid_slot;
};

struct glks_scan_arg {
    struct glks_context *context;
    uint32_t id;
    uint64_t start;
    uint64_t end;
    atomic_int *tid_slot;
};

struct glks_context {
    struct glks_find_request request;
    struct glks_find_result *result;
    uint64_t start_ns;
    uint32_t futex_table_size;
    uint8_t *futex_space;
    uint32_t *pile_word;
    uint64_t *collision_addresses;
    pthread_t *waiter_threads;
    atomic_int *waiter_tids;
    struct glks_thread_owner waiters;
    pthread_t *scan_threads;
    atomic_int *scanner_tids;
    struct glks_thread_owner scanners;
    struct glks_scan_arg *scan_args;
    cpu_set_t original_affinity;
    int affinity_changed;
    atomic_uint stop;
    atomic_uint release_waiters;
    atomic_uint found;
    atomic_ullong found_address;
    atomic_ullong attempted_candidates;
    atomic_int first_errno;
};

static uint64_t glks_now_ns(void) {
    struct timespec value;
    if (clock_gettime(CLOCK_MONOTONIC, &value) != 0) return 0U;
    return (uint64_t)value.tv_sec * 1000000000ULL + (uint64_t)value.tv_nsec;
}

static int glks_wait_for_thread_task_entries(
    const atomic_int *tids,
    uint32_t capacity
) {
    if (tids == NULL) return 0;
    uint64_t start = glks_now_ns();
    if (start == 0U) return EIO;
    const struct timespec interval = {.tv_sec = 0, .tv_nsec = 1000000L};
    for (;;) {
        int entries_remain = 0;
        for (uint32_t index = 0U; index < capacity; ++index) {
            int tid = atomic_load(&tids[index]);
            if (tid <= 0) continue;
            char path[64];
            int length = snprintf(path, sizeof(path), "/proc/self/task/%d", tid);
            if (length <= 0 || (size_t)length >= sizeof(path)) return EOVERFLOW;
            if (access(path, F_OK) == 0) {
                entries_remain = 1;
                continue;
            }
            if (errno != ENOENT) return errno;
        }
        if (!entries_remain) return 0;
        uint64_t now = glks_now_ns();
        if (now == 0U) return EIO;
        if (now - start >= GLKS_THREAD_REAP_TIMEOUT_NS) return ETIMEDOUT;
        (void)nanosleep(&interval, NULL);
    }
}

static int glks_deadline_expired(const struct glks_context *context) {
    return context->request.deadline_monotonic_ns != 0U &&
        glks_now_ns() >= context->request.deadline_monotonic_ns;
}

static void glks_capture_errno(struct glks_context *context, int value) {
    int expected = 0;
    if (value != 0) atomic_compare_exchange_strong(&context->first_errno, &expected, value);
}

static int glks_futex(uint32_t *address, int operation, uint32_t value) {
    return (int)syscall(SYS_futex, address, operation, value, NULL, NULL, 0);
}

static int glks_futex_wait_bounded(uint32_t *address) {
    const struct timespec timeout = {.tv_sec = 0, .tv_nsec = 100000000L};
    return (int)syscall(SYS_futex, address, FUTEX_WAIT_PRIVATE, 0U, &timeout, NULL, 0);
}

static uint64_t glks_counter(void) {
#if defined(__aarch64__)
    uint64_t value;
    __asm__ volatile("isb" ::: "memory");
    __asm__ volatile("mrs %0, cntvct_el0" : "=r"(value));
    __asm__ volatile("isb" ::: "memory");
    return value;
#else
    return glks_now_ns();
#endif
}

static int glks_compare_u64(const void *left, const void *right) {
    uint64_t a = *(const uint64_t *)left;
    uint64_t b = *(const uint64_t *)right;
    return a < b ? -1 : a > b ? 1 : 0;
}

static uint64_t glks_measure(uint32_t *address) {
    uint64_t samples[GLKS_MEASURE_SAMPLES];
    uint64_t total = 0U;
    for (uint32_t index = 0U; index < GLKS_MEASURE_SAMPLES; ++index) {
        sched_yield();
        uint64_t begin = glks_counter();
        (void)glks_futex(address, FUTEX_WAKE_PRIVATE, 0U);
        uint64_t end = glks_counter();
        samples[index] = end - begin;
    }
    qsort(samples, GLKS_MEASURE_SAMPLES, sizeof(samples[0]), glks_compare_u64);
    for (uint32_t index = 0U; index < GLKS_MEASURE_AVERAGE; ++index) total += samples[index];
    return total / GLKS_MEASURE_AVERAGE;
}

static uint64_t glks_process_start_time_ticks(void) {
    char buffer[4096];
    int descriptor = open("/proc/self/stat", O_RDONLY | O_CLOEXEC);
    if (descriptor < 0) return 0U;
    ssize_t count = read(descriptor, buffer, sizeof(buffer) - 1U);
    int saved_errno = errno;
    (void)close(descriptor);
    errno = saved_errno;
    if (count <= 0) return 0U;
    buffer[count] = '\0';
    char *cursor = strrchr(buffer, ')');
    if (cursor == NULL || cursor[1] != ' ') return 0U;
    cursor += 2;
    char *save = NULL;
    char *token = strtok_r(cursor, " ", &save);
    for (uint32_t field = 3U; token != NULL; ++field) {
        if (field == 22U) return strtoull(token, NULL, 10);
        token = strtok_r(NULL, " ", &save);
    }
    return 0U;
}

static int glks_validate_request(
    const struct glks_find_request *request,
    struct glks_find_result *result
) {
    if (request == NULL || result == NULL) return EINVAL;
    if (request->struct_size != sizeof(*request) || request->abi_version != GLKS_ABI_VERSION ||
        result->struct_size != sizeof(*result) || result->abi_version != GLKS_ABI_VERSION) return EPROTO;
    if (request->mm_struct_slab_size == 0U || request->mm_struct_slab_size > (1ULL << 20U) ||
        request->mm_slab_order > 20U || request->thread_count == 0U || request->thread_count > 256U ||
        request->collision_count < 2U || request->collision_count > 64U ||
        request->waiter_count == 0U || request->waiter_count > 8192U || request->pin_cpu >= CPU_SETSIZE ||
        request->direct_map_start >= request->direct_map_end ||
        request->direct_map_end - request->direct_map_start < GLKS_PAGE_SIZE ||
        (request->canonical_address_value & ~request->canonical_address_mask) != 0U ||
        (request->direct_map_start & (GLKS_PAGE_SIZE - 1U)) != 0U ||
        (request->direct_map_end & (GLKS_PAGE_SIZE - 1U)) != 0U) return EINVAL;
    uint64_t allocation_size = GLKS_PAGE_SIZE << request->mm_slab_order;
    if (request->mm_struct_slab_size > allocation_size) return EINVAL;
    if (request->possible_cpu_count > (UINT32_MAX / 256U)) return EOVERFLOW;
    if (request->deadline_monotonic_ns != 0U && request->deadline_monotonic_ns <= glks_now_ns()) return ETIMEDOUT;
    return 0;
}

static void *glks_waiter_main(void *opaque) {
#if defined(__ANDROID__)
    (void)pthread_setname_np(pthread_self(), "glks-waiter");
#endif
    struct glks_waiter_arg *argument = opaque;
    struct glks_context *context = argument->context;
    atomic_store(argument->tid_slot, (int)syscall(SYS_gettid));
    free(argument);
    while (atomic_load(&context->release_waiters) == 0U) {
        int result = glks_futex_wait_bounded(context->pile_word);
        if (result != 0 && errno != EAGAIN && errno != EINTR && errno != ETIMEDOUT) {
            glks_capture_errno(context, errno);
            break;
        }
    }
    return NULL;
}

static int glks_start_waiters(struct glks_context *context) {
    for (uint32_t index = 0U; index < context->request.waiter_count; ++index) {
        if (glks_deadline_expired(context)) return ETIMEDOUT;
        if (context->waiters.count >= context->waiters.capacity) return ENOSPC;
        struct glks_waiter_arg *argument = calloc(1U, sizeof(*argument));
        if (argument == NULL) return ENOMEM;
        argument->context = context;
        argument->tid_slot = &context->waiter_tids[context->waiters.count];
        pthread_t thread;
        int error = pthread_create(&thread, NULL, glks_waiter_main, argument);
        if (error != 0) {
            free(argument);
            return error;
        }
        context->waiters.threads[context->waiters.count++] = thread;
    }
    for (uint32_t index = 0U; index < 2U; ++index) sched_yield();
    return 0;
}

static int glks_wake_waiters(void *opaque) {
    struct glks_context *context = opaque;
    if (context->pile_word == NULL || context->waiters.count == 0U) return 0;
    if (glks_futex(context->pile_word, FUTEX_WAKE_PRIVATE, INT_MAX) >= 0) return 0;
    return errno;
}

static int glks_drain_waiters(struct glks_context *context) {
    int error = glks_thread_owner_release_and_join(
        &context->waiters,
        &context->release_waiters,
        glks_wake_waiters,
        context,
        pthread_join
    );
    glks_capture_errno(context, error);
    return error == 0 && context->waiters.count == 0U;
}

static void glks_cleanup_stop(void *opaque) {
    struct glks_context *context = opaque;
    atomic_store(&context->stop, 1U);
    atomic_store(&context->release_waiters, 1U);
}

static int glks_cleanup_join_waiters(void *opaque) {
    struct glks_context *context = opaque;
    int error = glks_thread_owner_join_all(&context->waiters, pthread_join);
    if (error == 0) {
        error = glks_wait_for_thread_task_entries(
            context->waiter_tids,
            context->request.waiter_count
        );
    }
    glks_capture_errno(context, error);
    return error;
}

static int glks_cleanup_join_scanners(void *opaque) {
    struct glks_context *context = opaque;
    int error = glks_thread_owner_join_all(&context->scanners, pthread_join);
    if (error == 0) {
        error = glks_wait_for_thread_task_entries(
            context->scanner_tids,
            context->request.thread_count
        );
    }
    glks_capture_errno(context, error);
    return error;
}

static int glks_cleanup_restore_process_state(void *opaque) {
    struct glks_context *context = opaque;
    if (!context->affinity_changed) return 0;
    if (sched_setaffinity(0, sizeof(context->original_affinity), &context->original_affinity) == 0) {
        context->affinity_changed = 0;
        return 0;
    }
    int error = errno;
    glks_capture_errno(context, error);
    return error;
}

static int glks_cleanup_release_mappings(void *opaque) {
    struct glks_context *context = opaque;
    int first_error = 0;
    if (context->pile_word != NULL) {
        void *pile_base = (void *)((uintptr_t)context->pile_word & ~(uintptr_t)(GLKS_PAGE_SIZE - 1U));
        if (munmap(pile_base, GLKS_PAGE_SIZE) != 0) first_error = errno;
    }
    if (context->futex_space != NULL && munmap(context->futex_space, GLKS_FUTEX_SPACE_SIZE) != 0 &&
        first_error == 0) {
        first_error = errno;
    }
    glks_capture_errno(context, first_error);
    return first_error;
}

static void glks_cleanup_release_allocations(void *opaque) {
    struct glks_context *context = opaque;
    free(context->scan_args);
    free(context->scan_threads);
    free(context->scanner_tids);
    free(context->waiter_threads);
    free(context->waiter_tids);
    free(context->collision_addresses);
    context->scan_args = NULL;
    context->scan_threads = NULL;
    context->scanner_tids = NULL;
    context->waiter_threads = NULL;
    context->waiter_tids = NULL;
    context->collision_addresses = NULL;
}

static int glks_find_collisions(struct glks_context *context) {
    uint64_t baseline_a = glks_measure((uint32_t *)(context->futex_space));
    uint64_t baseline_b = glks_measure((uint32_t *)(context->futex_space + GLKS_PAGE_SIZE + 8U));
    uint64_t baseline = baseline_a < baseline_b ? baseline_a : baseline_b;
    if (baseline == 0U) baseline = 1U;
    int error = glks_start_waiters(context);
    if (error != 0) return error;

    uint32_t found = 1U;
    context->collision_addresses[0] = (uint64_t)(uintptr_t)context->pile_word;
    uint64_t total = (uint64_t)context->futex_table_size * context->request.collision_count *
        GLKS_COLLISION_MULTIPLE;
    for (uint64_t index = 2U; index < total && found < context->request.collision_count; ++index) {
        if (glks_deadline_expired(context)) return ETIMEDOUT;
        uint64_t offset = (index * GLKS_PAGE_SIZE) | ((index * 8U) & (GLKS_PAGE_SIZE - 1U));
        if (offset >= GLKS_FUTEX_SPACE_SIZE) break;
        uint32_t *candidate = (uint32_t *)(context->futex_space + offset);
        uint64_t measured = glks_measure(candidate);
        if (measured > baseline * GLKS_THRESHOLD_MULTIPLE) {
            context->collision_addresses[found++] = (uint64_t)(uintptr_t)candidate;
        }
    }
    context->result->collision_count = found;
    return found == context->request.collision_count ? 0 : ENOENT;
}

static int glks_candidate_matches(const struct glks_context *context, uint64_t candidate) {
    uint32_t expected = glks_futex_bucket(
        (size_t)context->collision_addresses[0],
        (size_t)candidate,
        context->futex_table_size
    );
    for (uint32_t index = 1U; index < context->request.collision_count; ++index) {
        uint32_t actual = glks_futex_bucket(
            (size_t)context->collision_addresses[index],
            (size_t)candidate,
            context->futex_table_size
        );
        if (actual != expected) return 0;
    }
    return 1;
}

static void glks_try_candidate(struct glks_context *context, uint64_t raw_candidate) {
    atomic_fetch_add(&context->attempted_candidates, 1U);
    if (glks_candidate_matches(context, raw_candidate)) {
        unsigned int expected = 0U;
        if (atomic_compare_exchange_strong(&context->found, &expected, 1U)) {
            atomic_store(&context->found_address, raw_candidate);
            atomic_store(&context->stop, 1U);
        }
        return;
    }
    if ((context->request.flags & GLKS_FLAG_MTE_TAG_SWEEP) == 0U) return;
    for (uint64_t tag = 0U; tag < 16U && atomic_load(&context->found) == 0U; ++tag) {
        uint64_t tagged = (raw_candidate & ~(0xfULL << 56U)) | (tag << 56U);
        if (tagged == raw_candidate) continue;
        atomic_fetch_add(&context->attempted_candidates, 1U);
        if (glks_candidate_matches(context, tagged)) {
            unsigned int expected = 0U;
            if (atomic_compare_exchange_strong(&context->found, &expected, 1U)) {
                atomic_store(&context->found_address, tagged);
                atomic_store(&context->stop, 1U);
            }
        }
    }
}

static void *glks_scan_main(void *opaque) {
#if defined(__ANDROID__)
    (void)pthread_setname_np(pthread_self(), "glks-scanner");
#endif
    struct glks_scan_arg *argument = opaque;
    struct glks_context *context = argument->context;
    atomic_store(argument->tid_slot, (int)syscall(SYS_gettid));
    uint64_t allocation_size = GLKS_PAGE_SIZE << context->request.mm_slab_order;
    uint64_t stride = context->request.mm_struct_slab_size;
    uint64_t coarse = argument->start & ~(GLKS_COARSE_SIZE - 1U);
    for (; coarse < argument->end && atomic_load(&context->stop) == 0U;
         coarse = glks_saturating_add_u64(coarse, GLKS_COARSE_SIZE)) {
        uint64_t coarse_end = glks_min_u64(
            glks_saturating_add_u64(coarse, GLKS_COARSE_SIZE),
            argument->end
        );
        uint64_t slab = coarse - (coarse % allocation_size);
        for (; slab < coarse_end && atomic_load(&context->stop) == 0U;
             slab = glks_saturating_add_u64(slab, allocation_size)) {
            uint64_t object = slab;
            uint64_t slab_end = glks_min_u64(glks_saturating_add_u64(slab, allocation_size), coarse_end);
            if (object < argument->start) {
                uint64_t distance = argument->start - object;
                uint64_t steps = distance / stride + (distance % stride != 0U);
                if (steps > UINT64_MAX / stride) break;
                object += steps * stride;
            }
            for (; object < slab_end && atomic_load(&context->stop) == 0U;
                 object = glks_saturating_add_u64(object, stride)) {
                if (glks_deadline_expired(context)) {
                    atomic_store(&context->stop, 1U);
                    break;
                }
                glks_try_candidate(context, object);
                if (UINT64_MAX - object < stride) break;
            }
            if (UINT64_MAX - slab < allocation_size) break;
        }
        if (UINT64_MAX - coarse < GLKS_COARSE_SIZE) break;
    }
    return NULL;
}

static int glks_scan_direct_map(struct glks_context *context) {
    uint64_t span = context->request.direct_map_end - context->request.direct_map_start;
    uint64_t slice = span / context->request.thread_count;
    if (slice == 0U) slice = span;
    int terminal_error = 0;
    for (uint32_t index = 0U; index < context->request.thread_count; ++index) {
        if (context->scanners.count >= context->scanners.capacity) {
            terminal_error = ENOSPC;
            break;
        }
        struct glks_scan_arg *argument = &context->scan_args[index];
        argument->context = context;
        argument->id = index;
        argument->start = context->request.direct_map_start + slice * index;
        argument->end = index + 1U == context->request.thread_count
            ? context->request.direct_map_end
            : context->request.direct_map_start + slice * (index + 1U);
        argument->tid_slot = &context->scanner_tids[index];
        pthread_t thread;
        int error = pthread_create(&thread, NULL, glks_scan_main, argument);
        if (error != 0) {
            glks_capture_errno(context, error);
            atomic_store(&context->stop, 1U);
            terminal_error = error;
            break;
        }
        context->scanners.threads[context->scanners.count++] = thread;
    }
    int join_error = glks_thread_owner_join_all(&context->scanners, pthread_join);
    glks_capture_errno(context, join_error);
    if (join_error != 0) terminal_error = join_error;
    return terminal_error;
}

static int glks_map_futex_space(struct glks_context *context) {
    void *space = mmap(NULL, GLKS_FUTEX_SPACE_SIZE, PROT_READ | PROT_WRITE,
        MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE, -1, 0);
    if (space == MAP_FAILED) return errno;
    context->futex_space = space;
    void *pile = mmap(NULL, GLKS_PAGE_SIZE, PROT_READ | PROT_WRITE,
        MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (pile == MAP_FAILED) return errno;
    context->pile_word = (uint32_t *)((uint8_t *)pile + 128U);
    return 0;
}

static int glks_initialize_context(struct glks_context *context) {
    uint32_t possible = context->request.possible_cpu_count;
    if (possible == 0U) {
        long detected = sysconf(_SC_NPROCESSORS_CONF);
        possible = detected > 0 && detected <= UINT32_MAX ? (uint32_t)detected : 1U;
    }
    size_t table_size = glks_futex_table_size_for(possible);
    if (table_size == 0U || table_size > UINT32_MAX || !glks_is_power_of_two_u64(table_size)) return EOVERFLOW;
    context->futex_table_size = (uint32_t)table_size;
    context->result->futex_table_size = table_size;
    context->collision_addresses = calloc(context->request.collision_count, sizeof(uint64_t));
    context->waiter_threads = calloc(context->request.waiter_count, sizeof(pthread_t));
    context->waiter_tids = calloc(context->request.waiter_count, sizeof(atomic_int));
    context->scan_threads = calloc(context->request.thread_count, sizeof(pthread_t));
    context->scanner_tids = calloc(context->request.thread_count, sizeof(atomic_int));
    context->scan_args = calloc(context->request.thread_count, sizeof(struct glks_scan_arg));
    if (context->waiter_tids != NULL) {
        for (uint32_t index = 0U; index < context->request.waiter_count; ++index) {
            atomic_init(&context->waiter_tids[index], 0);
        }
    }
    if (context->scanner_tids != NULL) {
        for (uint32_t index = 0U; index < context->request.thread_count; ++index) {
            atomic_init(&context->scanner_tids[index], 0);
        }
    }
    if (context->collision_addresses == NULL || context->waiter_threads == NULL ||
        context->waiter_tids == NULL || context->scan_threads == NULL ||
        context->scanner_tids == NULL || context->scan_args == NULL) return ENOMEM;
    context->waiters = (struct glks_thread_owner) {
        .threads = context->waiter_threads,
        .count = 0U,
        .capacity = context->request.waiter_count,
    };
    context->scanners = (struct glks_thread_owner) {
        .threads = context->scan_threads,
        .count = 0U,
        .capacity = context->request.thread_count,
    };
    int error = glks_map_futex_space(context);
    if (error != 0) return error;
    if (sched_getaffinity(0, sizeof(context->original_affinity), &context->original_affinity) != 0) return errno;
    cpu_set_t selected;
    CPU_ZERO(&selected);
    CPU_SET(context->request.pin_cpu, &selected);
    if (sched_setaffinity(0, sizeof(selected), &selected) != 0) return errno;
    context->affinity_changed = 1;
    return 0;
}

static int glks_cleanup_context(struct glks_context *context) {
    const struct glks_cleanup_ops ops = {
        .stop = glks_cleanup_stop,
        .wake_waiters = glks_wake_waiters,
        .join_waiters = glks_cleanup_join_waiters,
        .join_scanners = glks_cleanup_join_scanners,
        .restore_process_state = glks_cleanup_restore_process_state,
        .release_mappings = glks_cleanup_release_mappings,
        .release_allocations = glks_cleanup_release_allocations,
    };
    return glks_cleanup_coordinate(context, &ops);
}

int glks_find_mm_struct_exact(
    const struct glks_find_request *request,
    struct glks_find_result *result
) {
    if (result == NULL) return -1;
    uint32_t caller_size = result->struct_size;
    uint32_t caller_version = result->abi_version;
    memset(result, 0, sizeof(*result));
    result->struct_size = caller_size;
    result->abi_version = caller_version;
    result->status = GLKS_STATUS_INVALID_REQUEST;
    result->stage = GLKS_STAGE_VALIDATE;
    result->owner_pid = (uint64_t)getpid();
    result->owner_start_time_ticks = glks_process_start_time_ticks();

    int validation = glks_validate_request(request, result);
    if (validation != 0) {
        result->system_errno = validation;
        result->cleanup_complete = 1U;
        if (validation == ETIMEDOUT) result->status = GLKS_STATUS_DEADLINE;
        return 0;
    }

    struct glks_context *context = calloc(1U, sizeof(*context));
    if (context == NULL) {
        result->status = GLKS_STATUS_SYSTEM_ERROR;
        result->stage = GLKS_STAGE_SETUP;
        result->system_errno = ENOMEM;
        result->cleanup_complete = 1U;
        return 0;
    }
    context->request = *request;
    context->result = result;
    context->start_ns = glks_now_ns();
    atomic_init(&context->stop, 0U);
    atomic_init(&context->release_waiters, 0U);
    atomic_init(&context->found, 0U);
    atomic_init(&context->found_address, 0U);
    atomic_init(&context->attempted_candidates, 0U);
    atomic_init(&context->first_errno, 0);

    result->stage = GLKS_STAGE_SETUP;
    int error = glks_initialize_context(context);
    if (error == 0) {
        result->stage = GLKS_STAGE_COLLISIONS;
        error = glks_find_collisions(context);
        int drained = glks_drain_waiters(context);
        if (!drained) result->status = GLKS_STATUS_CLEANUP_UNKNOWN;
        if (error == 0 && drained) {
            result->stage = GLKS_STAGE_SCAN;
            int scan_error = glks_scan_direct_map(context);
            if (scan_error != 0) error = scan_error;
        }
    }

    uint32_t terminal_stage = result->stage;
    result->stage = GLKS_STAGE_CLEANUP;
    int cleanup_complete = glks_cleanup_context(context);
    result->cleanup_complete = cleanup_complete ? 1U : 0U;
    result->attempted_candidates = atomic_load(&context->attempted_candidates);
    result->elapsed_ns = glks_now_ns() - context->start_ns;
    result->system_errno = atomic_load(&context->first_errno);
    if (result->system_errno == 0 && error != 0 && error != ENOENT && error != ETIMEDOUT) result->system_errno = error;

    int found = atomic_load(&context->found) != 0U;
    uint64_t address = found ? atomic_load(&context->found_address) : 0U;
    uint64_t canonical_address = found ? glks_canonicalize_address(
        address,
        request->canonical_address_mask,
        request->canonical_address_value
    ) : 0U;
    int in_bounds = found && glks_address_in_interval(
        canonical_address,
        request->direct_map_start,
        request->direct_map_end
    );
    result->status = glks_terminal_status(
        cleanup_complete,
        result->status == GLKS_STATUS_CLEANUP_UNKNOWN,
        found,
        in_bounds,
        error,
        glks_deadline_expired(context)
    );
    if (found) {
        result->mm_struct_address = address;
        result->canonical_mm_struct_address = canonical_address;
    }
    result->stage = glks_terminal_stage(result->status, terminal_stage);
    if (cleanup_complete) {
        free(context);
    } else {
        context->result = NULL;
    }
    return 0;
}
