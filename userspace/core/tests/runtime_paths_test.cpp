/* Host fixed-vector test for runtime path normalization. Locks the legacy
 * snprintf truncation and trailing-slash rules used by RuntimeConfig. */

#include "../session/runtime_paths.h"

#include <cassert>
#include <cstdint>
#include <cstdio>

#include <string>

using namespace lsprivilege;

int32_t main(void) {
    assert(config::normalize_home_dir("/data/local/tmp") == "/data/local/tmp");
    assert(config::normalize_home_dir("/data/local/tmp/") == "/data/local/tmp");
    assert(config::normalize_home_dir("/data//tmp///") == "/data//tmp");
    assert(config::normalize_home_dir("/") == "/");
    assert(config::normalize_home_dir("") == "");
    assert(config::normalize_home_dir("///") == "/");

    assert(config::root_script_file("/data/local/tmp") ==
           "/data/local/tmp/.lsprivilege_root.sh");
    assert(config::root_script_file("") == "/.lsprivilege_root.sh");

    char zygote_path[256] = {};
    assert(config::zygote_helper_for_executable(
               "/data/app/~~abc/org.lsposed.lsprivilege/lib/arm64/liblsprivilege.so",
               zygote_path, sizeof(zygote_path)));
    assert(std::string(zygote_path) ==
           "/data/app/~~abc/org.lsposed.lsprivilege/lib/arm64/libzygote_exec.so");
    assert(config::zygote_helper_for_executable(
               "/system/bin/lsprivilege", zygote_path, sizeof(zygote_path)));
    assert(std::string(zygote_path) == "/system/bin/libzygote_exec.so");
    assert(!config::zygote_helper_for_executable(
               "lsprivilege", zygote_path, sizeof(zygote_path)));
    assert(!config::zygote_helper_for_executable("", zygote_path, sizeof(zygote_path)));
    char short_path[8] = {};
    assert(!config::zygote_helper_for_executable(
               "/system/bin/lsprivilege", short_path, sizeof(short_path)));

    const std::string long_home(config::kHomeDirCapacity + 200, 'a');
    const std::string normalized = config::normalize_home_dir(long_home);
    assert(normalized.size() == config::kHomeDirCapacity - 1);
    const std::string script = config::root_script_file(normalized);
    assert(script.size() == normalized.size() + 21);
    assert(script.size() <=
           config::kRootScriptPathCapacity - 1);

    puts("runtime_paths_test: ok");
    return 0;
}
