# Family Control Legacy (0.2)

Separate Android package org.familycontrol.legacy, source namespace org.familycontrol.tablet. Minimum API 21, compiled/target SDK 36; no lowered target to bypass current security. Separate Windows credentials/data. Primary test target API 30.

## Install
Use GitHub Actions artifacts. Android APK debug signed; Windows x64 self-contained. Install Tailscale on both devices (Android 8+). For older tablets use a private routed network/VPN gateway or same LAN, restrict TCP 47831 to the intended device and never forward publicly. No guaranteed current Tailscale app for Android 5–7. On Windows choose its private IPv4 and start listener. Scan one-time QR on tablet, approve pairing, grant usage access and device admin. For app restrictions use legitimate Device Owner provisioning on an eligible test device: adb shell dpm set-device-owner org.familycontrol.legacy/org.familycontrol.tablet.Admin . Existing accounts/owners may prevent provisioning. Never reset a personal tablet just for testing. Screen share always initiated locally, with system confirmation and visible notification.

## API compatibility
| API | App control (Device Owner) | Screen | Foreground connection | Usage |
|---|---|---|---|---|
|21–22|Application hidden|MediaProjection + visible notification|startService then foreground; JobScheduler|UsageEvents; RSA-wrapped AES key|
|23|Application hidden|same|same; Doze can delay jobs|UsageEvents; Keystore AES|
|24–25|Package suspension|same|same; Doze|UsageEvents|
|26–27|Package suspension|same, notification channels|startForegroundService + JobScheduler|UsageEvents|
|28|Package suspension|same; foreground permission|same|UsageEvents|
|29–30|Package suspension|mediaProjection foreground type|same; boot after unlock|UsageEvents; query can return null before unlock|

All listed API levels support active administrator lockNow, launcher-visible app inventory, battery and persistent local rules. Device-wide schedule suspends/hides eligible third-party apps and locks once on entry; system apps, settings and controller remain accessible. Per-app limits approximate foreground time. Reboot recovery is best effort, not a guarantee against OEM process killing or explicit force-stop. No remote unlock or bypass. MediaProjection sessions require consent and never resume automatically after reboot.

## Streaming
480/720/1080 short-side cap, no upscaling, selectable JPEG quality, orientation resize, visible stop notification and projection callback. JPEG software compression at up to 2.5 fps. Optional MediaCodec AVC surface hardware encoder (12 fps target); on API 29+ use the official hardware-accelerated flag, on older versions filter known software encoder names (heuristic, not guaranteed). Install a trusted FFmpeg build on Windows and put ffmpeg.exe alongside the application or on PATH, then restart. The Windows app decodes authenticated H.264 packets with FFmpeg into live preview frames; JPEG fallback is used if the hardware encoder or decoder is unavailable. H.264 path needs real device testing. No recording or input injection. Old OS and TLS provider compatibility need device tests.

## Tests
CI compiles/lints and uploads APK, EXE and lint report. Physical device verification not performed; separate emulator workflow checks installation, initial launch, force-stop/relaunch and post-reboot launch on API 30 first, followed by API 29–21. The smoke test does not exercise remote commands or prove that an authenticated connection survives reboot. Actual pairing, device-owner provisioning, screen sharing, reboot, scheduling and real networks require hands-on tests. Android 5/6 partial support is experimental.

Official references: https://developer.android.com/reference/android/app/admin/DevicePolicyManager ; https://developer.android.com/reference/android/media/projection/MediaProjection ; https://developer.android.com/reference/android/app/usage/UsageStatsManager ; https://developer.android.com/about/versions/oreo/background ; https://tailscale.com/docs/install/android .
