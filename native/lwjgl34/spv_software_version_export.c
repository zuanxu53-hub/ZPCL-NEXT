/*
 * SPDX-License-Identifier: Apache-2.0
 * LWJGL SPV$Functions requests the SPIRV-Tools version API dynamically.
 * The pinned SPIRV-Tools implementation remains statically linked into shaderc.
 */
static const char *const zpcl_spv_build_versions[] = {
#include "build-version.inc"
};
__attribute__((visibility("default"))) const char *spvSoftwareVersionString(void) {
    return zpcl_spv_build_versions[0];
}
__attribute__((visibility("default"))) const char *spvSoftwareVersionDetailsString(void) {
    return zpcl_spv_build_versions[1];
}
