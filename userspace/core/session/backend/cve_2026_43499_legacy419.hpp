#ifndef LSPRIVILEGE_CVE2026_43499_LEGACY419_HPP
#define LSPRIVILEGE_CVE2026_43499_LEGACY419_HPP

#include "profile/model.h"
#include "session/exploit_session.hpp"
#include "session/stage_types.hpp"

namespace lsprivilege::session::backend {
    /* Linux 4.19.157-perf+ legacy backend (Motorola Moto G32 / devon).
     * The 4.19 kernel has no BTF and a different PI-futex race shape from the
     * 5.x/6.x backend, so this is a separate execution path selected by the
     * exact release + kernel_major == 4 profile. */
    [[nodiscard]] bool legacy419_profile_supported(const profile::kernel_offsets &decoded) noexcept;

    [[nodiscard]] StageResult run_legacy_419(
        ExploitSession &session,
        const profile::kernel_offsets &decoded,
        const char *debug_dir,
        bool force_attack);
} // namespace lsprivilege::session::backend

#endif
