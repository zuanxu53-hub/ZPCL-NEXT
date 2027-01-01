#include "mg_uniform.h"
extern "C" int run(char *s, unsigned n, char *path) {
    return zpcl_mobileglues(path) && zpcl_fix_instances(s,n);
}
