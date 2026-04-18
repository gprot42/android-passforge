# PassForge — Developer Notes

## Requirements

- Android SDK 35+ (Android 15+)
- Java 17+
- Gradle 8.9+

## Building

```bash
# Debug build
./build.sh

# Clean and build
./build.sh -c

# Build and install to device
./build.sh -i

# Start emulator and install
./build.sh -e

# Use specific emulator
./build.sh -e --emulator-name Pixel_7_API_35
```

### Build Script Options

| Option | Description |
|--------|-------------|
| `-h, --help` | Show help |
| `-c, --clean` | Clean before building |
| `-i, --install` | Install to connected device/emulator |
| `-e, --emulator` | Start emulator and install |
| `--emulator-name NAME` | Specify AVD name |

## Project Structure

```
app/src/main/java/com/passforge/
├── PassForgeApplication.kt
├── data/
│   ├── KeeEntry.kt                    # Entry model
│   └── KeePassRepository.kt           # Database parsing
├── service/
│   ├── PassForgeCredentialService.kt  # Credential Manager
│   └── PassForgeAutofillService.kt    # Autofill Service
└── ui/
    ├── MainActivity.kt                # Main screen
    ├── UnlockActivity.kt              # Unlock prompt + autofill result builder
    ├── AutofillAuthActivity.kt        # Autofill auth callback activity
    └── CredentialPickerActivity.kt    # Credential Manager picker
```

## Dependencies

- [kotpass](https://github.com/AugustCL/kotpass) — KeePass database parsing
- AndroidX Credentials API
- Jetpack Compose

## Architecture: Why Both Autofill Service and Credential Manager?

PassForge is a one-time import tool: load your passwords from a `.kdbx` or `.csv` file, and Android handles filling them into apps. The Autofill Service alone covers this use case for apps that use standard text fields.

However, major apps (Google, Microsoft, etc.) are increasingly adopting the Credential Manager API exclusively and no longer trigger the Autofill Service. Without Credential Manager support, PassForge would silently fail to appear in those apps, and there would be no indication why.

Both services share the same password store and require no extra user interaction beyond enabling a toggle during setup. Keeping both ensures maximum app compatibility at no additional cost.

## Domain Matching Behavior

PassForge normalizes entry URLs before matching against browser `webDomain`, so matching is not strict on scheme, trailing slash, or `www` prefix.

For `webDomain=swiss.miles-and-more.com`, all of these entry URL values match:

- `swiss.miles-and-more.com` (no scheme)
- `http://swiss.miles-and-more.com`
- `https://swiss.miles-and-more.com/` (trailing slash)
- `www.swiss.miles-and-more.com`

This means there is no hard dependency on storing `http://` or `https://` in the KeePass URL field.

## Known Platform Behaviors

### Brave Browser — autofill may not insert credentials on some sites

PassForge correctly detects login pages, matches stored credentials, and returns them to the Android system. However, in Brave, selecting an autofill suggestion may leave the field empty — the value is never inserted into the page.

This happens because Brave still uses Android's older **compatibility mode** for third-party autofill. In compatibility mode, the browser renders web content in a WebView and relies on Android's `setValue()` API to push text into input fields. Modern login pages (React, Angular, single-page apps) use JavaScript-controlled inputs that intercept or ignore this API call, so the field stays blank even though PassForge returned the correct data.

**Why Chrome works better:**

Starting with Chrome 131 (late 2024), Google added **native third-party autofill support** directly into Chrome's rendering engine. Instead of relying on the Android framework to inject values into the WebView from the outside, Chrome's native integration fills form fields from within the browser process itself — the same way Chrome fills its own saved passwords. This means JavaScript-controlled inputs, shadow DOM fields, and SPA login forms all work correctly because the fill happens at the browser level, not the Android platform level.

To enable this in Chrome: **Chrome Settings → Autofill Services → Autofill using another service → select PassForge**.

Brave adopted the same "use another service" setting but has not yet implemented Chrome's native fill path, so it falls back to the unreliable compatibility mode. This is a [known issue across third-party autofill providers](https://www.reddit.com/r/Bitwarden/comments/1nt1huh/the_autofill_feature_in_brave_for_android_is/) (Bitwarden, 1Password, etc.), not specific to PassForge.

### Vanadium and Discord (tested behavior)

- **Vanadium**: Autofill works using Android's context menu flow:
  1. Tap and hold in username/password field
  2. Tap **Autofill**
  3. If prompted, tap **Unlock PassForge**
  4. Credentials are filled after successful unlock
- **Discord app**: If you see **Unlock PassForge**, unlock and PassForge fills username/password directly.
- If a field does not fill on first attempt, tap the field again and repeat **Autofill**.

### X (Twitter) — `LoginError.AttestationDenied`

This error is **not caused by PassForge**. The autofill service correctly fills the username and password fields using `AutofillValue.forText()` — the framework delivers these to the views identically to any programmatic `setText()` call. X cannot detect that values came from an autofill provider.

The `AttestationDenied` error is X's **server-side rejection** via Google's Play Integrity API. After the user taps "Log in", the X client requests a device-integrity attestation token from Play Integrity and forwards it to X's backend. If the device does not pass, login is blocked regardless of whether credentials were typed, pasted, or autofilled.

**Common triggers:**

- GrapheneOS, CalyxOS, LineageOS, or other custom/de-Googled ROMs — Play Integrity hardware attestation may fail or be limited
- Rooted device / Magisk without hiding
- Missing, outdated, or sandboxed Google Play Services
- Outdated X app version
- Some VPN or Tor exit node ASNs blocked at the attestation step

**User workarounds (outside PassForge scope):**

1. Log in via `x.com` in a browser; the resulting session cookie often bypasses the attestation check when the app is subsequently opened
2. Install X from Google Play Store (not sideloaded/patched), so it can bind to Play Integrity properly
3. Update Google Play Services and Play Store, clear X app data, reboot, retry
4. On GrapheneOS: install Play Store in the same user profile via the Apps installer, grant Play Services network access, and enable "Exploit protection compatibility mode" for the X app
5. Disable any active VPN for the login flow
6. Create a passkey for the X account on desktop web — passkey login bypasses the attestation gate in many cases
