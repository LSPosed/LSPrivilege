#ifndef LSPRIVILEGE_SESSION_BACKEND_STEPS_HPP
#define LSPRIVILEGE_SESSION_BACKEND_STEPS_HPP

#include "profile/model.h"
#include "session/stage_types.hpp"

namespace lsprivilege::session {
    struct ExploitSession;
}

namespace lsprivilege::session::backend {
    /* Backend-specific parts of the shared setup stage. */
    struct CommonSetupOptions final {
        bool init_heap;
        bool write_root_script;
    };

    /* Process setup, runtime configuration, profile installation, the
     * already-rooted guard and the CPU pin. The three available backends share
     * this order; only the option-driven steps differ. */
    [[nodiscard]] StageResult run_common_setup(
        ExploitSession &session, const profile::kernel_offsets &decoded,
        const char *debug_dir, bool force_attack, CommonSetupOptions options);
} // namespace lsprivilege::session::backend

#endif
