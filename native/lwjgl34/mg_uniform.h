// ZPCL local modification to SPIRV-Cross GLSL output. Apache-2.0.
// Keep source positions stable: MobileGlues may parse "uniform" inside an instance name.
#pragma once
static inline bool zpcl_ident(char c) {
    return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') ||
           (c >= '0' && c <= '9') || c == '_';
}

static inline bool zpcl_mobileglues(const char *path) {
    if (!path) return false;
    const char *name = path;
    for (; *path; ++path) if (*path == '/') name = path + 1;
    const char *expected = "libmobileglues.so";
    while (*expected && *expected == *name) { ++expected; ++name; }
    return !*expected && !*name;
}

static inline bool zpcl_fix_instances(char *text, unsigned long size) {
    const char find[] = "uniform_instance_";
    const char replacement[] = "zpclUbo";
    // Never alias an existing variable chosen by a shader pack.
    for (unsigned long i = 0; i + 7 <= size; ++i) {
        if (text[i] != 'z') continue;
        unsigned k = 0;
        while (k < 7 && text[i+k] == replacement[k]) ++k;
        if (k == 7) return false;
    }
    bool changed = false;
    for (unsigned long i = 0; i + sizeof(find) <= size; ++i) {
        if (text[i] != 'u') continue;
        unsigned long start = i;
        while (start && text[start-1] == '_') --start;
        if (start && zpcl_ident(text[start-1])) continue;
        unsigned k = 0;
        while (find[k] && text[i+k] == find[k]) ++k;
        if (find[k] || text[i+k] < '0' || text[i+k] > '9') continue;
        for (unsigned j = 0; j < 7; ++j) text[i+j] = replacement[j];
        changed = true;
        i += k - 1;
    }
    return changed;
}
