# Simple HTTP Proxy TV

An Android application that routes traffic from selected apps through an HTTP proxy using a VPN service and a TUN interface. It is optimized for Android TV and Leanback devices, but also works on standard Android devices.


![Simple HTTP Proxy TV interface](docs/android-tv-ui-mockup.png)

## Features

- **System-level VPN tunnel** — intercepts traffic through a TUN interface without requiring root access
- **Per-app routing** — routes only the selected applications through the proxy
- **Proxy profiles** — supports predefined profiles for quick configuration
- **Manual configuration** — accepts a custom host, port, username, and password
- **Automatic startup** — can restore the proxy tunnel after the device boots
- **Android TV support** — includes a two-column Leanback-friendly interface and remote navigation
- **Foreground service** — keeps the VPN tunnel active with a persistent notification

## Requirements

- Android 5.0 or newer (`minSdk 21`)
- Android SDK 34
- VPN connection permission
- A reachable HTTP proxy server

## Proxy Profiles

Copy the example configuration:

```text
app/src/main/assets/proxy_profiles.example.json
```

to:

```text
app/src/main/assets/proxy_profiles.json
```

Then replace the example values with your proxy settings. The destination file is excluded from Git to avoid committing private proxy credentials.

## Building

Debug APK:

```bash
./gradlew assembleDebug
```

Release APK:

```bash
./gradlew assembleRelease
```

Generated APK files are placed under:

```text
app/build/outputs/apk/
```

On Windows, use `gradlew.bat` instead of `./gradlew`.

## Usage

1. Launch the application.
2. Select a proxy profile or enter the host, port, username, and password manually.
3. Select the applications whose traffic should be routed through the proxy.
4. Enable **Autostart on Boot** if required.
5. Select **Start Proxy Tunnel**.
6. Grant the Android VPN permission when prompted.

Use **Stop Proxy Tunnel** to disconnect the VPN and stop proxy routing.

## Security Notes

- Proxy credentials are stored in the application's private preferences.
- Traffic security depends on the configured proxy and the protocols used by routed applications.
- Avoid committing `proxy_profiles.json` or other files containing private proxy credentials.
