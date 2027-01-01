from pathlib import Path
import shutil,sys
src = Path(sys.argv[1])
cpp = src / "spirv_cross_c.cpp"
text = cpp.read_text(encoding="utf8")
key = "auto result = compiler->compiler->compile();"
assert text.count(key) == 1 and "zpcl_fix_instances" not in text
shutil.copyfile(Path(__file__).with_name("mg_uniform.h"), src / "mg_uniform.h")
cpp.write_text(text.replace('#include "spirv_cross_c.h"', '#include "spirv_cross_c.h"\n#include <cstdlib>\n#include "mg_uniform.h"').replace(key, key + """
        // ZPCL: avoid MobileGlues splitting uniform instance identifiers.
        if (compiler->backend == SPVC_BACKEND_GLSL && !result.empty() &&
            zpcl_mobileglues(std::getenv("POJAVEXEC_EGL")))
            zpcl_fix_instances(&result[0], result.size());"""), encoding="utf8")
