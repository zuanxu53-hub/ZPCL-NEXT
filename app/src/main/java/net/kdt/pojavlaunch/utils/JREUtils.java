package net.kdt.pojavlaunch.utils;

/** PojavLauncher JREUtils 无界面子集；对应实现由锁定的上游 utils.c 原样提取。 */
public final class JREUtils {
    private JREUtils() {}
    public static native boolean dlopen(String absolutePath);
    public static native int chdir(String absolutePath);
}
