#include "session/backend/cve_2026_43499_legacy419.hpp"

#include <cstdio>
#include <cstring>

using namespace lsprivilege;

int32_t main(void) {
    profile::kernel_offsets p{};
    p.uname_r = "4.19.157-perf+";
    p.meta.kernel_major = 4;
    p.route = profile::kRouteMulticastWaiter;
    p.task.cred = 0x7c8;
    p.offsets.init_cred = 0x1dcb0d0;
    p.offsets.selinux_enforcing = 0x20f2001;
    if (!session::backend::legacy419_profile_supported(p)) {
        std::fputs("legacy419: valid profile rejected\n", stderr);
        return 1;
    }
    p.uname_r = "4.19.157-perf-gother";
    if (session::backend::legacy419_profile_supported(p)) {
        std::fputs("legacy419: non-exact release accepted\n", stderr);
        return 1;
    }
    p.uname_r = "4.19.157-perf+";
    p.meta.kernel_major = 5;
    if (session::backend::legacy419_profile_supported(p)) {
        std::fputs("legacy419: kernel_major 5 accepted\n", stderr);
        return 1;
    }
    p.meta.kernel_major = 4;
    p.route = profile::kRouteSelectStack;
    if (session::backend::legacy419_profile_supported(p)) {
        std::fputs("legacy419: non-multicast route accepted\n", stderr);
        return 1;
    }
    std::puts("legacy419_test: ok");
    return 0;
}
