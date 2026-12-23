// SPDX-License-Identifier: Apache-2.0
#ifndef KS_TERMINAL_H
#define KS_TERMINAL_H

#include "kernel_snitch_api.h"

#include <errno.h>

static inline uint32_t ks_terminal_status(
    int cleanup_complete,
    int cleanup_was_unknown,
    int found,
    int canonical_address_in_bounds,
    int operation_error,
    int deadline_expired
) {
    if (!cleanup_complete || cleanup_was_unknown) return KS_STATUS_CLEANUP_UNKNOWN;
    if (operation_error != 0 && operation_error != ENOENT && operation_error != ETIMEDOUT) {
        return KS_STATUS_SYSTEM_ERROR;
    }
    if (deadline_expired || operation_error == ETIMEDOUT) return KS_STATUS_DEADLINE;
    if (found && canonical_address_in_bounds) return KS_STATUS_FOUND;
    if (found) return KS_STATUS_INVALID_ADDRESS;
    return KS_STATUS_NOT_FOUND;
}

static inline uint32_t ks_terminal_stage(uint32_t status, uint32_t functional_stage) {
    if (status == KS_STATUS_FOUND) return KS_STAGE_COMPLETE;
    if (status == KS_STATUS_CLEANUP_UNKNOWN) return KS_STAGE_CLEANUP;
    return functional_stage;
}

#endif
