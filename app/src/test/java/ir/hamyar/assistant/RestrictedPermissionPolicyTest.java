package ir.hamyar.assistant;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RestrictedPermissionPolicyTest {

    @Test
    public void smsAndCallLogPermissionsRequireAssistantRole() {
        String[] permissions = {
                "android.permission.SEND_SMS",
                "android.permission.READ_SMS",
                "android.permission.RECEIVE_SMS",
                "android.permission.READ_CALL_LOG"
        };
        for (String permission : permissions) {
            assertTrue(permission, RestrictedPermissionPolicy.requiresAssistantRole(permission));
            assertFalse(permission, RestrictedPermissionPolicy.canRequest(permission, false));
            assertTrue(permission, RestrictedPermissionPolicy.canRequest(permission, true));
        }
    }

    @Test
    public void ordinaryPhonePermissionsAreNotBlockedByAssistantRole() {
        assertFalse(RestrictedPermissionPolicy.requiresAssistantRole("android.permission.CALL_PHONE"));
        assertFalse(RestrictedPermissionPolicy.requiresAssistantRole("android.permission.ANSWER_PHONE_CALLS"));
        assertTrue(RestrictedPermissionPolicy.canRequest("android.permission.CALL_PHONE", false));
        assertTrue(RestrictedPermissionPolicy.canRequest("android.permission.ANSWER_PHONE_CALLS", false));
    }

    @Test
    public void unrelatedPermissionsAreNotBlocked() {
        assertTrue(RestrictedPermissionPolicy.canRequest("android.permission.RECORD_AUDIO", false));
        assertTrue(RestrictedPermissionPolicy.canRequest("android.permission.CAMERA", false));
        assertTrue(RestrictedPermissionPolicy.canRequest("android.permission.READ_CONTACTS", false));
    }
}
