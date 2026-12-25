package ir.hamyar.assistant;

/**
 * Play-policy gate for the restricted SMS and call-log permission groups.
 *
 * Kept independent of Android framework classes so the rule can be covered by
 * ordinary JVM unit tests and reused by runtime permission flows.
 */
final class RestrictedPermissionPolicy {

    private RestrictedPermissionPolicy() {
    }

    static boolean requiresAssistantRole(String permission) {
        return "android.permission.SEND_SMS".equals(permission)
                || "android.permission.READ_SMS".equals(permission)
                || "android.permission.RECEIVE_SMS".equals(permission)
                || "android.permission.READ_CALL_LOG".equals(permission);
    }

    static boolean canRequest(String permission, boolean assistantRoleHeld) {
        return !requiresAssistantRole(permission) || assistantRoleHeld;
    }
}
