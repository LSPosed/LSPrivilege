// SPDX-License-Identifier: Apache-2.0
#ifndef GLKS_TERMINAL_H
#define GLKS_TERMINAL_H

#include "glks_api.h"

#include <errno.h>

static inline uint32_t glks_terminal_status(
    int cleanup_complete,
    int cleanup_was_unknown,
    int found,
    int canonical_address_in_bounds,
    int operation_error,
    int deadline_expired
) {
    if (!cleanup_complete || cleanup_was_unknown) return GLKS_STATUS_CLEANUP_UNKNOWN;
    if (operation_error != 0 && operation_error != ENOENT && operation_error != ETIMEDOUT) {
        return GLKS_STATUS_SYSTEM_ERROR;
    }
    if (deadline_expired || operation_error == ETIMEDOUT) return GLKS_STATUS_DEADLINE;
    if (found && canonical_address_in_bounds) return GLKS_STATUS_FOUND;
    if (found) return GLKS_STATUS_INVALID_ADDRESS;
    return GLKS_STATUS_NOT_FOUND;
}

static inline uint32_t glks_terminal_stage(uint32_t status, uint32_t functional_stage) {
    if (status == GLKS_STATUS_FOUND) return GLKS_STAGE_COMPLETE;
    if (status == GLKS_STATUS_CLEANUP_UNKNOWN) return GLKS_STAGE_CLEANUP;
    return functional_stage;
}

#endif
