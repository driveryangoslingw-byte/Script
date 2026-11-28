# Family Control

Native WPF dashboard and Kotlin Android client for legitimate, visible parental device management. This is an initial source implementation, not a certified production product. No cloud application server, root, accessibility automation, hidden capture, remote input or permission bypass.

## Build

GitHub Actions workflow **Build Family Control** compiles a self-contained Windows x64 application and a debug-signed Android APK. Open Actions > the workflow run > Artifacts. The APK is for evaluation; for distribution use your own stable release signing key stored outside the repository. Debug keys generated on separate CI runners may differ, so later APKs may not install as updates.

Local build:
- Windows: .NET 8 SDK. Run dotnet publish windows/FamilyControl.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true
- Android: JDK 17, Gradle 8.11.1, Android SDK 36 and build-tools 35.0.0. From android/ run gradle :app:assembleDebug.

## Setup

1. Install official Tailscale on Windows and Android. Authorize both devices in the same private tailnet. Restrict access to the intended tablet and computer using tailnet ACLs/grants. The PC is the listener; it must be on, and the app must remain open. No public port forwarding.
2. Start FamilyControl.exe. In Settings, enter the Windows Tailscale IPv4 (100.64.0.0/10) if automatic detection did not find it. Start the listener. If Windows Firewall blocks inbound connections, create a narrow inbound TCP 47831 rule for the Tailscale interface and tablet Tailscale IP only.
3. Install APK on an Android 12–16 test tablet. Open Family Control. Generate a fresh QR on Windows (valid for five minutes), scan from the tablet and approve pairing. Do not share the QR with others.
4. Enable notifications and Usage Access from the tablet UI. Enable Device Admin for lockNow. Start/reconnect. A screen-sharing session starts only from the visible Android UI with Android's consent dialog. The notification and Android's system controls stop the session.
5. To evaluate app suspension on a dedicated authorized device, use Android Enterprise Device Owner provisioning. For development, Android supports adb shell dpm set-device-owner org.familycontrol.tablet/.Admin on an eligible test device with no incompatible accounts or existing owner. Use a spare test tablet. Do not wipe a personal device merely to try this. If provisioning fails, basic admin mode can lock but cannot suspend apps. A profile owner variant is not implemented.

## Security design

Tailscale provides encrypted transport with direct connections where possible, or encrypted relays when necessary. The application additionally uses pinned TLS to a locally generated certificate, a one-time QR enrollment secret and random 256-bit bearer credential. Windows protects credentials/certificate using current-user DPAPI; Android stores pairing data with AES-GCM and Android Keystore. No default passwords. No credentials in this repository. The QR must be exchanged in person. The listener only binds a Tailscale-range IPv4; use a firewall rule and tailnet access policy for additional isolation. The computer certificate is valid for five years; rotation requires re-pairing. Do not expose the server to the public internet.

Windows accepts one tablet. Android polls for commands and reports acknowledgements; connectivity recovers after ordinary network changes using Tailscale's stable IP. A new tailnet address requires re-pairing. Revoking on Windows immediately invalidates the credential; the tablet stops sharing and releases policy when it next receives authenticated HTTP 401. Local revoke also clears restrictions and stops services. Offline policies remain effective until contact or local revoke. No remote commands are accepted when unpaired. Frames are kept in RAM, not recorded.

## Supported behavior and limits

- Dashboard: battery, visible launcher apps, permission and connection status.
- Applications: suspend non-system, launchable third-party apps only, on Device Owner. Controller and Tailscale are excluded. Android may reject individual packages. System/hidden packages are deliberately not enumerated.
- Device Lock: active administrator with force-lock policy. Unlock is local using the device credential. Set a screen PIN on the tablet.
- Screen Time: daily foreground-use estimate from UsageEvents and one recurring daily blocked window per app, including overnight. Manual and timed rules are combined with OR; removing a time rule does not remove a manual block. Device-local timezone. Multi-window/usage-event accounting is approximate, not billing-grade.
- Schedule: the visible link service checks every four seconds, even when internet is down (a network timeout may delay checks). WorkManager checks approximately every 15 minutes as a fallback, subject to OS scheduling/Doze. Rules persist across reboot. Boot recovery is best-effort for a Device Owner; normal mode may need the app opened after reboot. No automatic screen capture after reboot.
- Live Screen: consented MediaProjection, JPEG frames at roughly 2.5 FPS maximum, with no recording/audio/remote input. Protected content may be black. Rotation and single-app capture sizing are not fully optimized. Streaming stops after repeated network failures.
- Activity: queued/acknowledged commands, time, success/failure; local log. Pending commands are in memory only and lost if Windows exits. Last Android acknowledgement is persisted for retry.
- No silent capture, remote PIN reset, location tracking, file/message access, or prevention of uninstall. Device Owner provisioning/removal is handled through official administration tools.

## Verification checklist (requires real devices)

- Install on Android API 31, 32, 33, 34, 35, 36; pair with Windows 10/11 x64.
- Wrong/expired QR rejected; wrong certificate and revoked token rejected.
- Confirm battery/app list updates, lockNow prompts local PIN, suspend/un-suspend eligible app.
- With usage access enabled, set a one-minute limit; test midnight rollover and a blocked window crossing midnight.
- Disconnect Wi-Fi and confirm rule enforcement; reconnect on another Wi-Fi and confirm polling returns.
- Reboot device with an active schedule; check policy enforcement and connection restoration in Device Owner mode; confirm screen projection remains off.
- Start sharing with consent, stop via notification and via Windows, revoke while active. Test protected apps and network loss.
- Test Windows restart and pairing persistence; test Android permission revocation and OS battery restrictions.

The workflow compiles and lints the source; it does not establish physical device test results. Do not use on a child’s primary tablet until the checklist passes on a spare device.
