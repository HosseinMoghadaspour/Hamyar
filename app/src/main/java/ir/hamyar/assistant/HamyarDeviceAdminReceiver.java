package ir.hamyar.assistant;

import android.app.admin.DeviceAdminReceiver;

/**
 * Minimal device-admin receiver. The only policy requested is force-lock, which lets
 * the assistant turn off / lock the screen on Android 8 (where the accessibility
 * GLOBAL_ACTION_LOCK_SCREEN action is not available). No password or data policies
 * are requested.
 */
public class HamyarDeviceAdminReceiver extends DeviceAdminReceiver {
}
