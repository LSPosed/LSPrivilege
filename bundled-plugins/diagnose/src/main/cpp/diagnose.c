#include "diagnose_api.h"
#include "common/gl_log.h"
#include "common/run_handoff.h"
#include <limits.h>
#include <unistd.h>

int32_t gl_diagnose_run(const gl_diagnose_request *const request, gl_diagnose_result *const result) {
    if (request == NULL || result == NULL || result->handoff_status != INT32_MIN) return 1;
    if ((uintmax_t)getuid() > INT32_MAX || (uintmax_t)getpid() > INT32_MAX) return 2;
    if (gl_log_attach_fd(request->native_log_fd, 0, GL_LOG_INFO) < 0) return 3;
    info("[diagnose] native roundtrip");
    (void)gl_log_attach_fd(-1, 0, GL_LOG_INFO);
    if (gl_log_attach_fd(request->shell_log_fd, 0, GL_LOG_INFO) < 0) return 3;
    const int32_t handoff = run_handoff_at(request->handoff_home);
    (void)gl_log_attach_fd(-1, 0, GL_LOG_INFO);
    result->uid = (int32_t)getuid();
    result->pid = (int32_t)getpid();
    result->echoed_nonce = request->nonce;
    result->handoff_status = handoff;
    return 0;
}
