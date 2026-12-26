#ifndef NEXTPROBE_H
#define NEXTPROBE_H

#include <stddef.h>
#include <stdint.h>

enum { NEXTPROBE_RELEASE_LIMIT = 65536, NEXTPROBE_RESULT_CAPACITY = 80 + 1 + 80 + 1 };

/* 成功时写入 version、换行、arch 和 NUL，返回不含 NUL 的长度；失败返回 0。 */
size_t nextprobe_inspect_release(const uint8_t *data, size_t len, uint8_t *out, size_t capacity);

#endif
