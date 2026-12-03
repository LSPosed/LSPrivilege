#include "session/zygote_handoff.h"

#include "attack/ops.hpp"
#include "session/exploit_session.hpp"
#include "session/runtime_config.h"

namespace lsprivilege::session::zygote {
    bool selected() noexcept {
        return g_exploit_session.profile.zygote_enabled() &&
               attack::process_has_seccomp() &&
               config::runtime_config_snapshot().zygote_exec_available();
    }
} // namespace lsprivilege::session::zygote
