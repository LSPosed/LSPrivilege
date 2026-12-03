#ifndef LSPRIVILEGE_ZYGOTE_HANDOFF_H
#define LSPRIVILEGE_ZYGOTE_HANDOFF_H

namespace lsprivilege::session::zygote {
    /* True when the current UI choice, the process' remaining seccomp filter
     * and an executable helper all select the zygote handoff. The parent and
     * the victim child recompute this from the same immutable facts. */
    [[nodiscard]] bool selected() noexcept;
} // namespace lsprivilege::session::zygote

#endif
