#ifndef LSPRIVILEGE_DIAGNOSE_API_H
#define LSPRIVILEGE_DIAGNOSE_API_H
#include <stdint.h>

typedef struct {
    uint64_t nonce;
    int32_t native_log_fd;
    int32_t shell_log_fd;
    const char *handoff_home;
} gl_diagnose_request;

typedef struct {
    int32_t uid;
    int32_t pid;
    uint64_t echoed_nonce;
    int32_t handoff_status;
} gl_diagnose_result;

/** Borrowed inputs live through this synchronous call; the handoff child is reaped before return. */
__attribute__((visibility("default"))) int32_t gl_diagnose_run(
    const gl_diagnose_request *request, gl_diagnose_result *result);
#endif
