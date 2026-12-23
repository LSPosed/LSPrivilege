#include "futex_hash.h"
#include "glks_api.h"
#include "glks_bounds.h"
#include "glks_cleanup.h"
#include "glks_thread_owner.h"
#include "glks_terminal.h"

#include <assert.h>
#include <stddef.h>
#include <stdint.h>

static int events[16];
static size_t event_count;
static int fail_thread_two;
static int cleanup_error_event;
static int cleanup_invocation_count;

static int fake_wake(void *opaque) {
    (void)opaque;
    events[event_count++] = 1;
    return 0;
}

static int fake_join(pthread_t thread, void **value) {
    (void)value;
    uintptr_t id = (uintptr_t)thread;
    events[event_count++] = (int)(10U + id);
    return fail_thread_two && id == 2U ? EBUSY : 0;
}

static void fake_cleanup_stop(void *opaque) {
    (void)opaque;
    cleanup_invocation_count++;
    events[event_count++] = 20;
}

static int fake_cleanup_step(void *opaque) {
    (void)opaque;
    int event = (int)(21U + event_count - 1U);
    events[event_count++] = event;
    return event == cleanup_error_event ? EBUSY : 0;
}

static void fake_cleanup_release(void *opaque) {
    (void)opaque;
    events[event_count++] = 26;
}

static void assert_cleanup_sequence(int failing_event, int expected_complete, size_t expected_count) {
    const struct glks_cleanup_ops ops = {
        .stop = fake_cleanup_stop,
        .wake_waiters = fake_cleanup_step,
        .join_waiters = fake_cleanup_step,
        .join_scanners = fake_cleanup_step,
        .restore_process_state = fake_cleanup_step,
        .release_mappings = fake_cleanup_step,
        .release_allocations = fake_cleanup_release,
    };
    event_count = 0U;
    cleanup_error_event = failing_event;
    cleanup_invocation_count = 0;
    int complete = glks_cleanup_coordinate(NULL, &ops);
    events[event_count++] = 27;
    assert(complete == expected_complete);
    assert(cleanup_invocation_count == 1);
    assert(event_count == expected_count);
    assert(events[0] == 20 && events[1] == 21 && events[2] == 22 && events[3] == 23);
    assert(events[4] == 24);
    if (expected_complete) {
        assert(events[5] == 25 && events[6] == 26 && events[7] == 27);
    } else if (failing_event == 25) {
        assert(events[5] == 25 && events[6] == 27);
    } else {
        assert(events[5] == 27);
    }
}

int main(void) {
    assert(GLKS_ABI_VERSION == 1U);
    assert(sizeof(struct glks_find_request) == 88U);
    assert(offsetof(struct glks_find_request, mm_struct_slab_size) == 8U);
    assert(offsetof(struct glks_find_request, canonical_address_mask) == 64U);
    assert(offsetof(struct glks_find_request, canonical_address_value) == 72U);
    assert(offsetof(struct glks_find_result, mm_struct_address) == 24U);
    assert(offsetof(struct glks_find_result, canonical_mm_struct_address) == 32U);
    assert(glks_futex_table_size_for(1U) == 256U);
    assert(glks_futex_table_size_for(8U) == 2048U);
    assert(glks_futex_table_size_for(9U) == 4096U);
    assert(glks_is_power_of_two_u64(glks_futex_table_size_for(8U)));
    assert(glks_saturating_add_u64(UINT64_MAX - 1U, 3U) == UINT64_MAX);
    const uint64_t canonical_mm = 0xffffff892e3df800ULL;
    const uint64_t tagged_mm = (canonical_mm & ~(0xfULL << 56U)) | (0x1ULL << 56U);
    assert(tagged_mm != canonical_mm);
    const uint64_t canonical_mask = 0xfULL << 56U;
    assert(glks_canonicalize_address(tagged_mm, canonical_mask, canonical_mask) == canonical_mm);
    assert(glks_address_in_interval(
        glks_canonicalize_address(tagged_mm, canonical_mask, canonical_mask),
        0xffffff8000000000ULL,
        0xffffff9000000000ULL
    ));
    assert(!glks_address_in_interval(canonical_mm, 0xffffff9000000000ULL, 0xffffffa000000000ULL));
    assert(glks_terminal_status(1, 0, 1, 1, 0, 0) == GLKS_STATUS_FOUND);
    assert(glks_terminal_status(1, 0, 0, 0, ENOENT, 0) == GLKS_STATUS_NOT_FOUND);
    assert(glks_terminal_status(1, 0, 1, 1, EIO, 0) == GLKS_STATUS_SYSTEM_ERROR);
    assert(glks_terminal_status(1, 0, 0, 0, ETIMEDOUT, 1) == GLKS_STATUS_DEADLINE);
    assert(glks_terminal_status(1, 0, 1, 0, 0, 0) == GLKS_STATUS_INVALID_ADDRESS);
    assert(glks_terminal_status(0, 0, 1, 1, 0, 0) == GLKS_STATUS_CLEANUP_UNKNOWN);
    assert(glks_terminal_stage(GLKS_STATUS_FOUND, GLKS_STAGE_SCAN) == GLKS_STAGE_COMPLETE);
    assert(glks_terminal_stage(GLKS_STATUS_NOT_FOUND, GLKS_STAGE_COLLISIONS) == GLKS_STAGE_COLLISIONS);
    assert(glks_terminal_stage(GLKS_STATUS_NOT_FOUND, GLKS_STAGE_SCAN) == GLKS_STAGE_SCAN);
    assert(glks_terminal_stage(GLKS_STATUS_INVALID_ADDRESS, GLKS_STAGE_SCAN) == GLKS_STAGE_SCAN);
    assert(glks_terminal_stage(GLKS_STATUS_CLEANUP_UNKNOWN, GLKS_STAGE_SCAN) == GLKS_STAGE_CLEANUP);

    assert_cleanup_sequence(0, 1, 8U);
    assert_cleanup_sequence(22, 0, 6U);
    assert_cleanup_sequence(25, 0, 7U);
    const uint32_t terminal_inputs[] = {
        GLKS_STATUS_FOUND,
        GLKS_STATUS_NOT_FOUND,
        GLKS_STATUS_SYSTEM_ERROR,
        GLKS_STATUS_DEADLINE,
    };
    for (size_t index = 0U; index < sizeof(terminal_inputs) / sizeof(terminal_inputs[0]); ++index) {
        (void)terminal_inputs[index];
        assert_cleanup_sequence(0, 1, 8U);
    }

    const size_t mm = 0xffff888000000000ULL;
    int distinguished = 0;
    for (size_t left = 0x100000000ULL; left < 0x100200000ULL && !distinguished; left += 0x1000U) {
        uint32_t bucket_2048 = glks_futex_bucket(left, mm, 2048U);
        uint32_t bucket_4096 = glks_futex_bucket(left, mm, 4096U);
        for (size_t right = left + 0x1000U; right < 0x100200000ULL; right += 0x1000U) {
            if (glks_futex_bucket(right, mm, 2048U) == bucket_2048 &&
                glks_futex_bucket(right, mm, 4096U) != bucket_4096) {
                distinguished = 1;
                break;
            }
        }
    }
    assert(distinguished);

    event_count = 0U;
    pthread_t threads[3];
    struct glks_thread_owner owner = {.threads = threads, .count = 0U, .capacity = 3U};
    assert(glks_thread_owner_record(&owner, (pthread_t)(uintptr_t)1U) == 0);
    assert(glks_thread_owner_record(&owner, (pthread_t)(uintptr_t)2U) == 0);
    assert(glks_thread_owner_record(&owner, (pthread_t)(uintptr_t)3U) == 0);
    assert(glks_thread_owner_record(&owner, (pthread_t)(uintptr_t)4U) == ENOSPC);
    atomic_uint release;
    atomic_init(&release, 0U);
    fail_thread_two = 1;
    assert(glks_thread_owner_release_and_join(&owner, &release, fake_wake, NULL, fake_join) == EBUSY);
    assert(atomic_load(&release) == 1U);
    assert(event_count == 4U);
    assert(events[0] == 1 && events[1] == 11 && events[2] == 12 && events[3] == 13);
    assert(owner.count == 1U && (uintptr_t)owner.threads[0] == 2U);
    struct glks_thread_owner empty = {.threads = threads, .count = 0U, .capacity = 3U};
    assert(!glks_thread_owners_can_release(&owner, &empty));
    fail_thread_two = 0;
    assert(glks_thread_owner_join_all(&owner, fake_join) == 0);
    assert(glks_thread_owners_can_release(&owner, &empty));
    return 0;
}
