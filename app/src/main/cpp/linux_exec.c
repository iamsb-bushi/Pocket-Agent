/* APK-installed executable trampoline. App-private PATH entries are symlinks
 * to this read-only binary, never executable code downloaded into filesDir.
 * Linux ELF payloads use the existing bundled musl loader. No privilege change. */
#include <errno.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>
#include <sys/syscall.h>

int main(int argc, char **argv) {
    char installed[PATH_MAX], loader[PATH_MAX], payload[PATH_MAX];
    ssize_t length = readlink("/proc/self/exe", installed, sizeof(installed) - 1);
    if (length <= 0 || length >= (ssize_t)sizeof(installed) - 1) return 126;
    installed[length] = 0;
    char *slash = strrchr(installed, '/'); if (!slash) return 126; *slash = 0;
    const char *name = strrchr(argv[0], '/'); name = name ? name + 1 : argv[0];
    int offset = 1;
    if (!strcmp(name, "liblinux_exec.so")) {
        // Android SELinux forbids app-data hard links. Publish a complete download
        // atomically without replacing any existing destination, under the same UID.
        if (argc == 4 && !strcmp(argv[1], "--publish-download")) {
            if (syscall(__NR_renameat2, AT_FDCWD, argv[2], AT_FDCWD, argv[3], 1 /* RENAME_NOREPLACE */) == 0) return 0;
            fprintf(stderr, "download publish: %s\n", strerror(errno)); return 1;
        }
        if (argc > offset && !strcmp(argv[offset], "--session")) {
            offset++;
            // No setsid helper fork and no Android hidden Process.pid API. The
            // exact APK-owned session leader reports its PID before exec.
            const char *token = getenv("OPENCODE_LINUX_SESSION_TOKEN");
            if (!token || strlen(token) != 32 || strspn(token,"0123456789abcdef") != 32) return 2;
            if (setsid() < 0 && !(errno == EPERM && getpgrp() == getpid())) {
                perror("embedded Linux setsid"); return 126;
            }
            if (dprintf(STDERR_FILENO,"OPENCODE_LINUX_SESSION_%s:%ld\n",token,(long)getpid()) < 0) return 126;
            unsetenv("OPENCODE_LINUX_SESSION_TOKEN");
        }
        if (argc < offset + 2 || strcmp(argv[offset], "--applet")) {
            fputs("usage: liblinux_exec.so [--session] --applet sh|rg|opencode|busybox [args]\n", stderr); return 2;
        }
        name = argv[offset + 1]; offset += 2;
    }
    const char *binary = !strcmp(name, "opencode") ? "libopencode.so" :
                         !strcmp(name, "rg") ? "libripgrep.so" : "libbusybox.so";
    if (snprintf(loader, sizeof(loader), "%s/libopencode_loader.so", installed) >= (int)sizeof(loader) ||
        snprintf(payload, sizeof(payload), "%s/%s", installed, binary) >= (int)sizeof(payload)) return 126;
    char **args = calloc((size_t)argc + 8, sizeof(char *)); if (!args) return 126;
    int n = 0;
    args[n++] = loader; args[n++] = "--library-path"; args[n++] = installed;
    // BusyBox dispatches using argv[0]; the .so packaging basename is not an applet.
    if (!strcmp(binary, "libbusybox.so")) { args[n++] = "--argv0"; args[n++] = "busybox"; }
    args[n++] = payload;
    if (!strcmp(binary, "libbusybox.so") && strcmp(name, "busybox"))
        args[n++] = (char *)(!strcmp(name, "sh") ? "ash" : name);
    for (int i = offset; i < argc; i++) args[n++] = argv[i];
    execv(loader, args);
    fprintf(stderr, "embedded Linux exec: %s\n", strerror(errno)); free(args); return 126;
}
