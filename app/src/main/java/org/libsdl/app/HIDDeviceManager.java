package org.libsdl.app;

/**
 * SDL 3.4.14 HIDAPI 契约（src/hidapi/android/hid.cpp 的 HIDDeviceManager_tab）。本构建关闭了 HIDAPI，
 * 但 JNI_OnLoad 仍会为这个类 RegisterNatives，类不存在会留下待处理的 ClassNotFoundException。
 */
public final class HIDDeviceManager {
    private HIDDeviceManager() {}

    public static native void HIDDeviceRegisterCallback();
    public static native void HIDDeviceReleaseCallback();
    public static native void HIDDeviceConnected(int deviceID, String identifier, int vendorId, int productId,
                                                 String serialNumber, int releaseNumber, String manufacturer, String product,
                                                 int interfaceNumber, int interfaceClass, int interfaceSubclass, int interfaceProtocol,
                                                 boolean bluetooth, int busType);
    public static native void HIDDeviceOpenPending(int deviceID);
    public static native void HIDDeviceOpenResult(int deviceID, boolean opened);
    public static native void HIDDeviceDisconnected(int deviceID);
    public static native void HIDDeviceInputReport(int deviceID, byte[] report);
    public static native void HIDDeviceReportResponse(int deviceID, byte[] report);
}
