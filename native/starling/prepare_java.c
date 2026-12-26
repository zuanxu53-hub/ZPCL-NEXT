// SPDX-License-Identifier: GPL-3.0-or-later
// Only the Rust resource converter uses these two entry points. sunrise-prepare
// removes JVM option variables, so pass the compatibility flag in argv.
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#ifdef JAVAC
#define TOOL "javac"
#define OPTION "-J-XX:-UseBlockZeroing"
#else
#define TOOL "java"
#define OPTION "-XX:-UseBlockZeroing"
#endif

int main(int argc, char **argv) {
    char path[PATH_MAX];
    const char target[] = "libstarling_original_" TOOL ".so";
    ssize_t n = readlink("/proc/self/exe", path, sizeof(path) - 1);
    if (argc < 1 || n <= 0 || n >= (ssize_t)sizeof(path) - 1) return 2;
    path[n] = 0;
    char *base = strrchr(path, '/');
    if (!base || (size_t)(base + 1 - path) + sizeof(target) > sizeof(path)) return 2;
    memcpy(base + 1, target, sizeof(target));
    char **args = calloc((size_t)argc + 2, sizeof(*args));
    if (!args) return 2;
    args[0] = argv[0];
    args[1] = OPTION;
    for (int i = 1; i < argc; ++i) args[i + 1] = argv[i];
    execv(path, args);
    perror("ZPCL Rust preparation: " TOOL);
    return 2;
}
