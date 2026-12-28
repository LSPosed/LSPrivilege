#ifndef LSPRIVILEGE_RUNTIME_PATHS_H
#define LSPRIVILEGE_RUNTIME_PATHS_H

/* Host-safe runtime path normalization shared by RuntimeConfig.
 *
 * Only <string>/<string_view> are used, so the exact legacy truncation and
 * trailing-slash rules can be locked by host fixed-vector tests
 * (tests/runtime_paths_test.cpp). */

#include <cstddef>
#include <cstring>

#include <string>
#include <string_view>

namespace lsprivilege::config {
    /* Capacities match the historical fixed buffers (content bytes + NUL). */
    inline constexpr size_t kHomeDirCapacity = 256;
    inline constexpr size_t kRootScriptPathCapacity = 300;

    /* Copy at most capacity-1 bytes (the previous snprintf truncation), then drop
 * trailing slashes but never the root slash itself. */
    [[nodiscard]] inline std::string normalize_home_dir(std::string_view home) {
        const size_t limit = kHomeDirCapacity - 1;
        std::string result(
            home.substr(0, home.size() < limit ? home.size() : limit));
        size_t length = result.size();
        while (length > 1 && result[length - 1] == '/') {
            --length;
        }
        result.resize(length);
        return result;
    }

    /* home_dir + "/.lsprivilege_root.sh", truncated to the root-script capacity. */
    [[nodiscard]] inline std::string root_script_file(std::string_view home_dir) {
        std::string result(home_dir);
        result += "/.lsprivilege_root.sh";
        if (result.size() > kRootScriptPathCapacity - 1) {
            result.resize(kRootScriptPathCapacity - 1);
        }
        return result;
    }

    /* Sibling helper resolved from /proc/self/exe, written into caller-owned
     * stack storage. Returns false for a slashless path or a short buffer. */
    [[nodiscard]] inline bool zygote_helper_for_executable(
        std::string_view executable, char *out, size_t capacity) noexcept {
        if (out == nullptr || capacity == 0) return false;
        const size_t slash = executable.rfind('/');
        if (slash == std::string_view::npos) return false;
        constexpr std::string_view name = "libzygote_exec.so";
        const size_t prefix = slash + 1;
        if (prefix + name.size() + 1 > capacity) return false;
        std::memcpy(out, executable.data(), prefix);
        std::memcpy(out + prefix, name.data(), name.size());
        out[prefix + name.size()] = '\0';
        return true;
    }
} // namespace lsprivilege::config

#endif
