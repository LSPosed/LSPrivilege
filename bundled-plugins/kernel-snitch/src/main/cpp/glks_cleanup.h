// SPDX-License-Identifier: Apache-2.0
#ifndef GLKS_CLEANUP_H
#define GLKS_CLEANUP_H

struct glks_cleanup_ops {
    void (*stop)(void *opaque);
    int (*wake_waiters)(void *opaque);
    int (*join_waiters)(void *opaque);
    int (*join_scanners)(void *opaque);
    int (*restore_process_state)(void *opaque);
    int (*release_mappings)(void *opaque);
    void (*release_allocations)(void *opaque);
};

/*
 * This coordinator is the production cleanup order and the host-test seam.
 * A failed wake/join/restore keeps every mapping and allocation reachable by
 * an unproven thread; the one-shot RunHost process remains the final owner.
 */
static inline int glks_cleanup_coordinate(
    void *opaque,
    const struct glks_cleanup_ops *ops
) {
    ops->stop(opaque);
    int wake_error = ops->wake_waiters(opaque);
    int waiter_join_error = ops->join_waiters(opaque);
    int scanner_join_error = ops->join_scanners(opaque);
    int restore_error = ops->restore_process_state(opaque);
    if (wake_error != 0 || waiter_join_error != 0 || scanner_join_error != 0 || restore_error != 0) {
        return 0;
    }
    if (ops->release_mappings(opaque) != 0) return 0;
    ops->release_allocations(opaque);
    return 1;
}

#endif
