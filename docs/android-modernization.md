# Android modernization and release-readiness plan

## Current baseline

| Setting | Current value | Notes |
|---|---:|---|
| `minSdk` | 23 | Keeps Android 6+ install support, including the older Galaxy J5 Prime class of devices. |
| `targetSdk` | 28 | Temporary compatibility pin; it is not suitable for a new Google Play submission in December 2026. |
| `compileSdk` | 34 | Must be raised before targeting API 36. |
| Android Gradle Plugin | 8.5.2 | Must be upgraded to a release that supports compiling against API 36. |
| Gradle wrapper | 8.7 | Must be upgraded with AGP. |
| JDK | 17 | Keep JDK 17 for the next AGP line unless the chosen version requires otherwise. |

Do not raise `targetSdk` as a one-line change. The app has an always-on microphone listener, background-triggered dialogs, several foreground services, exact alarms, an SMS receiver, notification access and an Accessibility service. Those are exactly the areas where new target levels change runtime requirements.

## Google Play target API policy

As of 31 August 2026, new Android mobile apps and app updates submitted to Google Play must target Android 16 / API 36 or higher. Existing apps must target API 35 or higher to remain discoverable to new users on newer Android versions. The current target API 28 does not meet either threshold.

Official policy:
- https://support.google.com/googleplay/android-developer/answer/11926878
- https://support.google.com/googleplay/android-developer/answer/16561298

## Compatibility fixes already included in this branch

1. SMS and call-log permissions are considered restricted until Android reports that Hamyar holds the Assistant role. The app requests the Assistant role directly through `RoleManager` on Android 10+ and falls back to the legacy voice-input settings screen on older versions.
2. Runtime permission requests and `Ui.has()` apply the role check, so a previously granted SMS or call-log permission is not used after the Assistant role is removed.
3. `SmsRoutineReceiver` stops processing incoming SMS unless the restricted permission gate still passes.
4. The SMS receiver is protected with the system `BROADCAST_SMS` sender permission.
5. The notification permission is declared for Android 13+. With the present legacy target, Android controls the timing of the initial permission prompt; after moving to target 33+, the app must own the request UX.
6. Text copied by the assistant is marked sensitive so Android 13+ can hide it in the clipboard preview.
7. JVM tests cover the restricted SMS and call-log permission gate.

These app-side controls are necessary safeguards, but they do not guarantee Google Play approval. The SMS/Call Log declaration and core-function eligibility must still be reviewed in Play Console.

## Blocking items before raising targetSdk to 36

### 1. Foreground services

Inventory each service and declare the exact service type, specific permission and runtime preconditions before targeting API 34+.

| Service | Current work | Migration decision |
|---|---|---|
| `WakeWordService` | Continuously reads microphone through `AudioRecord` | `microphone` type; implement a user-visible restart path. Do not start it automatically from boot/background on Android 12+ without a confirmed platform exemption. |
| `ScreenCaptureService` | Uses MediaProjection | `mediaProjection` type; request/obtain the projection token in the foreground and re-check the Android 14+ consent lifecycle. |
| `AlarmRingService` | Plays alarm audio and vibration | Evaluate `mediaPlayback` and the alarm-specific UX; ensure the notification/channel and stop action work if notification permission is denied. |
| `FloatingBubbleService` | Persistent overlay and notification | Determine whether it can be a regular service or needs `specialUse`; do not assign a type merely to silence a build error. |
| `AssistantOverlayService` | Persistent assistant overlay | Determine whether it can be a regular service or needs `specialUse`; document the user-visible purpose for Play review if special use is required. |
| `RoutineService` | Polls routines every 30 seconds in a foreground service | Replace continuous polling with scheduled work/events where possible. If it remains foreground, justify and declare the correct type. |

Android 12 restricts starting foreground services while the app is in the background for apps targeting API 31+. Android 14 requires foreground-service types and matching permissions for apps targeting API 34+. Microphone FGS also has while-in-use permission restrictions.

Official references:
- https://developer.android.com/develop/background-work/services/fgs/changes
- https://developer.android.com/about/versions/14/changes/fgs-types-required

### 2. Background Activity launches

Several receivers/services currently call `startActivity()` while running in the background:
- `WakeWordService`
- `AlarmReceiver`
- `MorningBriefingReceiver`
- `LocationReminderReceiver`
- `SmsRoutineReceiver`
- `RoutineService`
- `CommandReceiver`
- parts of `FloatingBubbleService` and `AssistantOverlayService`

Replace system-triggered background launches with notifications and explicit user taps. For alarm use cases, review the platform's alarm/full-screen-intent rules rather than assuming every assistant prompt qualifies for a full-screen notification.

### 3. Notifications

- Add an in-app runtime request and rationale for `POST_NOTIFICATIONS` when targeting API 33+.
- Check permission before relying on notifications for wake, routine, alarm and backup state.
- Keep foreground-service notification requirements separate from ordinary notification permission; denial must not crash or silently stop service lifecycle code.
- Test notification channels created on Android 8+ and behavior after a user disables a channel.

Official reference:
- https://developer.android.com/develop/ui/views/notifications/notification-permission

### 4. Exact alarms

Audit `AlarmScheduler`, `MorningRoutine` and `BackupScheduler` before targeting API 31+:
- Decide which user-created alarms truly need exact timing.
- Add the appropriate exact-alarm access flow only if the feature qualifies.
- Fall back to inexact scheduling for backup and non-critical reminders when exact timing is not essential.
- Reconcile schedules after reboot, time-zone changes, permission changes and app updates.

Official reference:
- https://developer.android.com/about/versions/12/behavior-changes-12#exact-alarm-permission

### 5. SMS, call log and Assistant role

- Keep runtime request paths behind the active Assistant role.
- Stop using restricted data immediately when the role is lost.
- Review whether each SMS and call-log feature is core and eligible for the Play policy.
- Complete the Play Console permissions declaration and provide a clear in-app and store-listing explanation.
- Consider a system SMS Composer / dialer intent alternative for features that do not strictly need direct restricted permissions.

Official policy:
- https://support.google.com/googleplay/android-developer/answer/16558241

### 6. Other target-level changes

Before publishing an API 36-targeted build:
- The current code now declares `BLUETOOTH_CONNECT` and requests it only when both Android and the app target require it. For target 33+, enabling Bluetooth uses `BluetoothAdapter.ACTION_REQUEST_ENABLE`; disabling opens Bluetooth Settings because ordinary apps can no longer call `BluetoothAdapter.enable()` / `disable()`. After raising target to 31+, cap the legacy `BLUETOOTH` and `BLUETOOTH_ADMIN` permissions at API 30 and keep the modern runtime permission.
- Review `PendingIntent` mutability, especially any RemoteInput reply path; immutable is correct for most notification intents, but RemoteInput reply intents must remain mutable.
- Test edge-to-edge/window inset handling and large-screen/resizability behavior on Android 15/16.
- Review dynamic receiver registration flags and exported component boundaries.
- Keep the Accessibility service's declared purpose, user disclosure and actual behavior aligned with Play policy.

## Recommended implementation order

1. Keep this branch's current `minSdk 23`; do not drop Android 6+ support.
2. Upgrade AGP / Gradle / compileSdk to API 36 while keeping `targetSdk 28`; verify build and lint first.
3. Add a dedicated API 36 compatibility test job and run it against emulators for API 31, 33, 34, 35 and 36.
4. Move background Activity launches to notification-based entry points.
5. Migrate each foreground service with correct types, permissions and user-visible start flows.
6. Implement notification runtime permission, exact-alarm access handling and Android 12+ Bluetooth behavior.
7. Only then change `targetSdk` to 36 and validate install/upgrade on API 23, 26/28, 31, 33, 34, 35 and 36.
8. Test the final candidate on a real Android 8 device and at least one current Android device before removing Draft status or merging.

## Release status

The current branch is still a compatibility-hardening build with `targetSdk 28`. It must not be described as Google Play-ready. The purpose of keeping target 28 temporarily is to avoid breaking the always-on microphone and background-dialog workflows before their replacements are implemented and tested.