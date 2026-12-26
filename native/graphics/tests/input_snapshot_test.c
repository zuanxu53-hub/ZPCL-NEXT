#include "../port/input_snapshot.h"

#define CHECK(condition) do { if (!(condition)) return __LINE__; } while (0)

int main(void) {
    static KeyWord keys[KEY_WORDS(512)];
    static bool driver[512], out[512];
    int w, h;
    unpack_surface_size(pack_surface_size(2400, 1080), &w, &h);
    CHECK(w == 2400 && h == 1080);
    unpack_surface_size(pack_surface_size(720, 1600), &w, &h);
    CHECK(w == 720 && h == 1600);
    unpack_surface_size(pack_surface_size(0, 1080), &w, &h);
    CHECK(w == 0 && h == 0);
    for (unsigned i = 0; i < 512; ++i) {
        set_pressed(keys, i, true);
        merge_pressed(out, 512, 0, 0, keys);
        for (unsigned j = 0; j < 512; ++j) CHECK(out[j] == (i == j));
        set_pressed(keys, i, false);
    }
    driver[26] = driver[225] = true;
    set_pressed(keys, 26, true);
    set_pressed(keys, 224, true);
    merge_pressed(out, 512, driver, 512, keys);
    CHECK(out[26] && out[224] && out[225]);
    set_pressed(keys, 26, false);
    merge_pressed(out, 512, driver, 128, keys);
    CHECK(out[26] && out[224] && !out[225]);
    set_pressed(keys, 224, false);
    merge_pressed(out, 512, 0, 0, keys);
    for (unsigned j = 0; j < 512; ++j) CHECK(!out[j]);
    return 0;
}
