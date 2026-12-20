// SPDX-License-Identifier: Apache-2.0
#ifndef GLKS_THREAD_OWNER_H
#define GLKS_THREAD_OWNER_H

#include <errno.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>

typedef int (*glks_join_thread_fn)(pthread_t, void **);
typedef int (*glks_wake_threads_fn)(void *);

struct glks_thread_owner {
    pthread_t *threads;
    uint32_t count;
    uint32_t capacity;
};

static inline int glks_thread_owner_record(struct glks_thread_owner *owner, pthread_t thread) {
    if (owner == NULL || owner->threads == NULL || owner->count >= owner->capacity) return ENOSPC;
    owner->threads[owner->count++] = thread;
    return 0;
}

/* Successful joins are removed. Failed joins stay owned so their reachable
 * memory cannot be released while termination is unproven. */
static inline int glks_thread_owner_join_all(
    struct glks_thread_owner *owner,
    glks_join_thread_fn join_thread
) {
    uint32_t remaining = 0U;
    int first_error = 0;
    for (uint32_t index = 0U; index < owner->count; ++index) {
        int error = join_thread(owner->threads[index], NULL);
        if (error != 0) {
            if (first_error == 0) first_error = error;
            owner->threads[remaining++] = owner->threads[index];
        }
    }
    owner->count = remaining;
    return first_error;
}

static inline int glks_thread_owner_release_and_join(
    struct glks_thread_owner *owner,
    atomic_uint *release,
    glks_wake_threads_fn wake_threads,
    void *wake_opaque,
    glks_join_thread_fn join_thread
) {
    atomic_store(release, 1U);
    int wake_error = wake_threads(wake_opaque);
    int join_error = glks_thread_owner_join_all(owner, join_thread);
    return wake_error != 0 ? wake_error : join_error;
}

static inline int glks_thread_owners_can_release(
    const struct glks_thread_owner *waiters,
    const struct glks_thread_owner *scanners
) {
    return waiters->count == 0U && scanners->count == 0U;
}

#endif
