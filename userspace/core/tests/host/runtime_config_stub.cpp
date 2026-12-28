#include "host_attack_script.hpp"
#include "session/runtime_config.h"

namespace lsprivilege::config {
    int32_t RuntimeConfig::init() {
        main_cpu = 0;
        consumer_cpu = 1;
        home_dir = "/data/local/tmp";
        root_script_path = "/data/local/tmp/.lsprivilege_root.sh";
        ksu_log_path = "/data/local/tmp/.lsprivilege_ksu.log";
        ksud_path.clear();
        debug_dir.clear();
        return 0;
    }

    int32_t RuntimeConfig::apply_profile(const profile::TargetProfile *profile) {
        (void) profile;
        return 0;
    }

    void RuntimeConfig::log() const {}

    bool RuntimeConfig::zygote_exec_path(char *out, size_t capacity) const noexcept {
        if (!host::script().zygote_helper_available || out == nullptr || capacity == 0) {
            return false;
        }
        constexpr const char path[] = "/host/libzygote_exec.so";
        if (sizeof(path) > capacity) return false;
        for (size_t i = 0; i < sizeof(path); i++) out[i] = path[i];
        return true;
    }

    bool RuntimeConfig::zygote_exec_available() const noexcept {
        char path[64] = {};
        return zygote_exec_path(path, sizeof(path));
    }
} // namespace lsprivilege::config
