#define _GNU_SOURCE

#include <asm/ptrace.h>
#include <dirent.h>
#include <elf.h>
#include <errno.h>
#include <inttypes.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ptrace.h>
#include <sys/uio.h>
#include <sys/wait.h>
#include <unistd.h>

static const long kSyscallClone = 220;
static const long kSyscallExecve = 221;

static pid_t find_zygote64(void) {
    DIR *proc = opendir("/proc");
    if (!proc) return -1;
    struct dirent *entry = NULL;
    pid_t result = -1;
    while ((entry = readdir(proc)) != NULL) {
        char *end = NULL;
        long value = strtol(entry->d_name, &end, 10);
        if (!entry->d_name[0] || !end || *end != '\0' || value <= 0) continue;
        char path[64];
        char cmdline[64] = {};
        snprintf(path, sizeof(path), "/proc/%ld/cmdline", value);
        FILE *file = fopen(path, "re");
        if (!file) continue;
        size_t count = fread(cmdline, 1, sizeof(cmdline) - 1, file);
        fclose(file);
        if (count > 0 && strcmp(cmdline, "zygote64") == 0) {
            result = (pid_t)value;
            break;
        }
    }
    closedir(proc);
    return result;
}

static uint64_t libc_base(pid_t pid) {
    char path[64];
    snprintf(path, sizeof(path), "/proc/%d/maps", pid);
    FILE *maps = fopen(path, "re");
    if (!maps) return 0;

    uint64_t base = 0;
    char *line = NULL;
    size_t capacity = 0;
    while (getline(&line, &capacity, maps) >= 0) {
        uint64_t start = 0;
        uint64_t end = 0;
        uint64_t offset = 0;
        char permissions[5] = {};
        char mapped_path[512] = {};
        if (sscanf(line, "%" SCNx64 "-%" SCNx64 " %4s %" SCNx64
                         " %*s %*s %511s",
                   &start, &end, permissions, &offset, mapped_path) < 4) {
            continue;
        }
        if (strstr(mapped_path, "/libc.so") == NULL) continue;
        base = start - offset;
        break;
    }
    free(line);
    fclose(maps);
    return base;
}

static uint64_t syscall_wrapper_offset(void) {
    static uint64_t cached = 0;
    if (cached != 0) return cached;

    uint64_t base = libc_base(getpid());
    uint64_t wrapper = (uint64_t)(uintptr_t)&syscall;
    if (base != 0 && wrapper >= base) cached = wrapper - base;
    return cached;
}

static int wait_stopped(pid_t pid, int *status) {
    if (waitpid(pid, status, __WALL) != pid) return -1;
    return WIFSTOPPED(*status) ? 0 : -1;
}

static int poke(pid_t pid, uint64_t address, const void *data, size_t size) {
    const uint8_t *bytes = data;
    for (size_t offset = 0; offset < size; offset += sizeof(long)) {
        long word = 0;
        size_t remain = size - offset;
        size_t chunk = remain < sizeof(word) ? remain : sizeof(word);
        errno = 0;
        long current = ptrace(
            PTRACE_PEEKDATA, pid,
            (void *)(uintptr_t)(address + offset), NULL);
        if (current == -1 && errno != 0) return -1;
        word = current;
        memcpy(&word, bytes + offset, chunk);
        if (ptrace(PTRACE_POKEDATA, pid,
                   (void *)(uintptr_t)(address + offset),
                   (void *)(uintptr_t)(unsigned long)word) == -1) {
            return -1;
        }
    }
    return 0;
}

static long get_regs(pid_t pid, struct user_pt_regs *regs) {
    struct iovec iov = {
        .iov_base = regs,
        .iov_len = sizeof(*regs),
    };
    return ptrace(PTRACE_GETREGSET, pid, (void *)NT_PRSTATUS, &iov);
}

static long set_regs(pid_t pid, const struct user_pt_regs *regs) {
    struct user_pt_regs copy = *regs;
    struct iovec iov = {
        .iov_base = &copy,
        .iov_len = sizeof(copy),
    };
    return ptrace(PTRACE_SETREGSET, pid, (void *)NT_PRSTATUS, &iov);
}

static int remote_clone(pid_t pid, const struct user_pt_regs *regs,
                        uint64_t syscall_address, pid_t *child_out) {
    struct user_pt_regs injected = *regs;
    injected.regs[0] = (uint64_t)kSyscallClone;
    injected.regs[1] = SIGCHLD;
    injected.regs[2] = 0;
    injected.regs[3] = 0;
    injected.regs[4] = 0;
    injected.regs[5] = 0;
    injected.pc = syscall_address;
    if (set_regs(pid, &injected) != 0) return -1;

    if (ptrace(PTRACE_SYSCALL, pid, NULL, NULL) == -1) return -1;
    int status = 0;
    if (wait_stopped(pid, &status) != 0 || WSTOPSIG(status) != SIGTRAP) {
        return -1;
    }
    if (ptrace(PTRACE_SYSCALL, pid, NULL, NULL) == -1) return -1;

    for (;;) {
        if (wait_stopped(pid, &status) != 0) return -1;
        int event = status >> 16;
        if (event == PTRACE_EVENT_FORK) {
            unsigned long message = 0;
            if (ptrace(PTRACE_GETEVENTMSG, pid,
                       NULL, &message) == -1) {
                return -1;
            }
            *child_out = (pid_t)message;
            /* The parent is stopped at the fork event, before the clone
             * syscall returns. Complete that syscall before restoring the
             * interrupted zygote frame. */
            for (;;) {
                if (ptrace(PTRACE_SYSCALL, pid, NULL, NULL) == -1) return -1;
                if (wait_stopped(pid, &status) != 0) return -1;
                event = status >> 16;
                if (WSTOPSIG(status) == SIGTRAP && event == 0) return 0;
            }
        }
        if (WSTOPSIG(status) == SIGTRAP && event == 0) break;
        if (ptrace(PTRACE_SYSCALL, pid, NULL, NULL) == -1) return -1;
    }

    if (get_regs(pid, &injected) != 0) return -1;
    pid_t child = (pid_t)injected.regs[0];
    if (child <= 0) return -1;
    *child_out = child;
    return 0;
}

static int remote_exec(pid_t child, const struct user_pt_regs *regs,
                       uint64_t syscall_address, int argc, char **argv) {
    uint64_t scratch = (regs->sp - 0x5000) & ~7ULL;
    uint64_t string = scratch + 0x100;
    uint64_t pointers = scratch + 0x1000;
    uint64_t env_pointers = scratch + 0x1100;

    char environment[3][96] = {
        "PATH=/product/bin:/apex/com.android.runtime/bin:/system/bin:/system/xbin",
        "ANDROID_ROOT=/system",
        "ANDROID_DATA=/data",
    };
    uint64_t args[16] = {};
    uint64_t envs[4] = {};

    for (int i = 0; i < argc && i < 15; i++) {
        size_t length = strlen(argv[i]) + 1;
        if (poke(child, string, argv[i], length) != 0) return -1;
        args[i] = string;
        string = (string + length + 7) & ~7ULL;
    }
    for (int i = 0; i < 3; i++) {
        size_t length = strlen(environment[i]) + 1;
        if (poke(child, string, environment[i], length) != 0) return -1;
        envs[i] = string;
        string = (string + length + 7) & ~7ULL;
    }
    if (poke(child, pointers, args, (size_t)(argc + 1) * sizeof(args[0])) != 0) {
        return -1;
    }
    if (poke(child, env_pointers, envs, sizeof(envs)) != 0) return -1;

    struct user_pt_regs injected = *regs;
    injected.regs[0] = (uint64_t)kSyscallExecve;
    injected.regs[1] = args[0];
    injected.regs[2] = pointers;
    injected.regs[3] = env_pointers;
    injected.pc = syscall_address;
    if (set_regs(child, &injected) != 0) return -1;

    if (ptrace(PTRACE_SYSCALL, child, NULL, NULL) == -1) return -1;
    int status = 0;
    if (wait_stopped(child, &status) != 0 || WSTOPSIG(status) != SIGTRAP) {
        return -1;
    }
    if (ptrace(PTRACE_SYSCALL, child, NULL, NULL) == -1) return -1;
    if (wait_stopped(child, &status) != 0) return -1;
    if (!WIFSTOPPED(status)) return -1;
    int event = status >> 16;
    if (event != PTRACE_EVENT_EXEC) {
        struct user_pt_regs result;
        if (get_regs(child, &result) != 0) return -1;
        fprintf(stderr, "execve result=%ld errno=%ld stop=%d event=%d\n",
                (long)result.regs[0],
                -(long)result.regs[0], WSTOPSIG(status), event);
        return -1;
    }
    return 0;
}

int main(int argc, char **argv) {
    if (argc < 3) {
        fprintf(stderr, "usage: %s ZYGOTE_PID PROGRAM [ARGS...]\n", argv[0]);
        return 2;
    }
    pid_t zygote = (pid_t)strtol(argv[1], NULL, 10);
    if (zygote == 0) zygote = find_zygote64();
    if (zygote <= 0) {
        fprintf(stderr, "zygote64 not found\n");
        return 1;
    }
    uint64_t base = libc_base(zygote);
    if (base == 0) return 1;
    uint64_t wrapper_offset = syscall_wrapper_offset();
    if (wrapper_offset == 0) {
        fprintf(stderr, "cannot locate libc syscall wrapper\n");
        return 1;
    }
    uint64_t syscall_address = base + wrapper_offset;

    int exit_code = 1;
    int attached = 0;
    int have_original = 0;
    pid_t child = 0;
    struct user_pt_regs original = {};

    if (ptrace(PTRACE_ATTACH, zygote, NULL, NULL) == -1) {
        fprintf(stderr, "attach: %s\n", strerror(errno));
        return 1;
    }
    attached = 1;
    int status = 0;
    if (wait_stopped(zygote, &status) != 0) goto cleanup;
    if (ptrace(PTRACE_SETOPTIONS, zygote, NULL,
               (void *)(uintptr_t)(PTRACE_O_TRACEFORK |
                                   PTRACE_O_TRACECLONE |
                                   PTRACE_O_TRACEEXEC)) == -1) {
        fprintf(stderr, "set options: %s\n", strerror(errno));
        goto cleanup;
    }
    if (get_regs(zygote, &original) != 0) {
        fprintf(stderr, "get zygote registers: %s\n", strerror(errno));
        goto cleanup;
    }
    have_original = 1;

    if (remote_clone(zygote, &original, syscall_address, &child) != 0) {
        fprintf(stderr, "remote clone: %s\n", strerror(errno));
        goto cleanup;
    }
    int child_status = 0;
    if (wait_stopped(child, &child_status) != 0) {
        fprintf(stderr, "wait child: %s\n", strerror(errno));
        goto cleanup;
    }
    struct user_pt_regs child_regs;
    if (get_regs(child, &child_regs) != 0) {
        fprintf(stderr, "get child registers: %s\n", strerror(errno));
        goto cleanup;
    }
    if (remote_exec(child, &child_regs, syscall_address,
                    argc - 2, argv + 2) != 0) {
        fprintf(stderr, "remote exec: %s\n", strerror(errno));
        goto cleanup;
    }

    printf("zygote child=%d exec submitted\n", child);
    exit_code = 0;

cleanup:
    if (child > 0) {
        if (exit_code == 0) {
            if (ptrace(PTRACE_DETACH, child, NULL, NULL) == -1) {
                fprintf(stderr, "detach child: %s\n", strerror(errno));
                exit_code = 1;
            }
        } else {
            (void)ptrace(PTRACE_DETACH, child, NULL,
                         (void *)(uintptr_t)SIGKILL);
            (void)waitpid(child, NULL, __WALL);
        }
    }
    if (attached) {
        if (have_original && set_regs(zygote, &original) != 0) {
            fprintf(stderr, "restore zygote registers: %s\n", strerror(errno));
            exit_code = 1;
        }
        if (ptrace(PTRACE_DETACH, zygote, NULL, NULL) == -1) {
            fprintf(stderr, "detach zygote: %s\n", strerror(errno));
            exit_code = 1;
        }
    }
    return exit_code;
}
