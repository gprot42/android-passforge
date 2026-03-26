# PassForge

Android autofill provider for KeePass databases. Supports both `.kdbx` and `.csv` formats with Credential Manager and Autofill Service integration.

## Features

- Read `.kdbx` (KeePass) databases with master password
- Read `.csv` exports from KeePass and other password managers
- Android Credential Manager provider (Android 14+)
- Autofill Service for app and browser compatibility
- Minimal dark UI
- Targets Android 16 (API 36), compatible with GrapheneOS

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

## Why Both Autofill Service and Credential Manager?

PassForge is a one-time import tool: load your passwords from a `.kdbx` or `.csv` file, and Android handles filling them into apps. The Autofill Service alone covers this use case for apps that use standard text fields.

However, major apps (Google, Microsoft, etc.) are increasingly adopting the Credential Manager API exclusively and no longer trigger the Autofill Service. Without Credential Manager support, PassForge would silently fail to appear in those apps, and there would be no indication why.

Both services share the same password store and require no extra user interaction beyond enabling a toggle during setup. Keeping both ensures maximum app compatibility at no additional cost.

## Setup

1. Install the app
2. Open PassForge and select your `.kdbx` or `.csv` file
3. For `.kdbx`: enter master password to unlock
4. Enable PassForge as a provider (one or both):

### Enable Credential Manager (Android 14+)

1. Open Android **Settings**
2. Go to **Passwords & accounts** (or "Passwords & autofill")
3. Tap **Passwords** or **Credential providers**
4. Enable **PassForge**

### Enable Autofill Service (broader app support)

1. Open Android **Settings**
2. Go to **System** → **Languages & input** → **Autofill service**
   - Or: **Settings** → **Passwords & autofill** → **Autofill service**
3. Select **PassForge**

### Enable Display Over Other Apps

PassForge needs the "Display over other apps" permission to show autofill suggestion popups above other apps. On first launch, PassForge will automatically prompt you to grant this permission.

If you skipped it:
1. Open Android **Settings**
2. Go to **Apps** → **PassForge** → **Display over other apps**
3. Toggle **Allow**

Without this permission, the autofill popup may not appear when you tap into login fields.

### Browser Setup (Brave, Chrome, Firefox)

After enabling PassForge as a provider:

1. **Brave (required setting change)**:
   - Open **Brave Settings** → **Passwords and autofill**
   - Set Brave to use the **other/system autofill service** (not Brave's built-in password manager)
   - On login pages, tap and **hold** the email/username field, then tap **Autofill** to open PassForge suggestions
2. **Chrome**: Navigate to a login page → tap username/password field → PassForge suggestions appear above keyboard
2. **Firefox**: May require enabling autofill in Firefox settings: Menu → Settings → Logins and passwords → Autofill
3. If no suggestions appear, ensure the database is **unlocked** in PassForge app first

**Troubleshooting:**
- If credentials don't appear, open PassForge and verify "Unlocked X entries" is shown
- Some apps require Autofill Service; others work with Credential Manager only
- Try enabling both services for maximum compatibility

### Known Limitations

**Brave Browser — autofill may not insert credentials on some sites:**

PassForge correctly detects login pages, matches stored credentials, and returns them to the Android system. However, in Brave, selecting an autofill suggestion may leave the field empty — the value is never inserted into the page.

This happens because Brave still uses Android's older **compatibility mode** for third-party autofill. In compatibility mode, the browser renders web content in a WebView and relies on Android's `setValue()` API to push text into input fields. Modern login pages (React, Angular, single-page apps) use JavaScript-controlled inputs that intercept or ignore this API call, so the field stays blank even though PassForge returned the correct data.

**Why Chrome works better:**

Starting with Chrome 131 (late 2024), Google added **native third-party autofill support** directly into Chrome's rendering engine. Instead of relying on the Android framework to inject values into the WebView from the outside, Chrome's native integration fills form fields from within the browser process itself — the same way Chrome fills its own saved passwords. This means JavaScript-controlled inputs, shadow DOM fields, and SPA login forms all work correctly because the fill happens at the browser level, not the Android platform level.

To enable this in Chrome: **Chrome Settings → Autofill Services → Autofill using another service → select PassForge**.

Brave adopted the same "use another service" setting but has not yet implemented Chrome's native fill path, so it falls back to the unreliable compatibility mode. This is a [known issue across third-party autofill providers](https://www.reddit.com/r/Bitwarden/comments/1nt1huh/the_autofill_feature_in_brave_for_android_is/) (Bitwarden, 1Password, etc.), not specific to PassForge.

**Workarounds for Brave:**
1. **Use Chrome** for sites where autofill insertion fails in Brave
2. **Force-stop Brave** and reopen it — this can temporarily fix insertion failures
3. **Copy-paste**: Open PassForge, find the entry, and copy username/password to clipboard
4. **Use native apps**: Native Android apps use standard text fields and work reliably with both Autofill and Credential Manager

### Vanadium and Discord (tested behavior)

- **Vanadium**: Autofill works using Android's context menu flow:
  1. Tap and hold in username/password field
  2. Tap **Autofill**
  3. If prompted, tap **Unlock PassForge**
  4. Credentials are filled after successful unlock
- **Discord app**: If you see **Unlock PassForge**, unlock and PassForge fills username/password directly.
- If a field does not fill on first attempt, tap the field again and repeat **Autofill**.

### Domain matching behavior (URL field flexibility)

PassForge normalizes entry URLs before matching against browser `webDomain`, so matching is not strict on scheme, trailing slash, or `www` prefix.

For `webDomain=swiss.miles-and-more.com`, all of these entry URL values match:

- `swiss.miles-and-more.com` (no scheme)
- `http://swiss.miles-and-more.com`
- `https://swiss.miles-and-more.com/` (trailing slash)
- `www.swiss.miles-and-more.com`

This means there is no hard dependency on storing `http://` or `https://` in the KeePass URL field.

## CSV Format

Supports standard KeePass CSV exports with headers:

| Supported Headers |
|-------------------|
| `Title`, `Name`, `Account` |
| `Username`, `User`, `Login`, `Email` |
| `Password`, `Pass` |
| `URL`, `Website`, `Web Site`, `Login_URI` |
| `Notes`, `Comments` |
| `Group`, `Folder` |

### Creating a CSV Password File

You can create a password CSV file using any spreadsheet application or text editor.

**Option 1: Using a Spreadsheet (Excel, Google Sheets, LibreOffice)**

1. Create a new spreadsheet with these column headers in row 1:
   ```
   Title | Username | Password | URL | Notes | Group
   ```
2. Add your passwords in subsequent rows
3. Export/Save As CSV format

**Option 2: Using a Text Editor**

Create a file with `.csv` extension:

```csv
"Title","Username","Password","URL","Notes","Group"
"GitHub","johndoe","MyP@ssword123","https://github.com/login","Work account","Development"
"Gmail","john@gmail.com","GmailPass!","https://mail.google.com","Personal","Email"
```

**Option 3: Export from Other Password Managers**

- **KeePass/KeePassXC**: File > Export > CSV
- **Bitwarden**: Tools > Export Vault > CSV
- **1Password**: File > Export > CSV
- **LastPass**: Account Options > Advanced > Export

### Sample CSV

See `sample.csv` in this repository for a working example:

```csv
"Title","Username","Password","URL","Notes","Group"
"GitHub","johndoe","MyS3cur3P@ss!","https://github.com/login","Personal account","Development"
"Gmail","john.doe@gmail.com","Gm@ilP@ssw0rd","https://mail.google.com","Main email","Email"
```

**Important Notes:**
- CSV files can have headers in row 1, or start directly with data
- If no headers: columns must be in order: `Title, Username, Password, URL, Notes, Group`
- Use quotes around fields containing commas or special characters
- CSV files are not encrypted - store securely and consider deleting after use

## Project Structure

```
app/src/main/java/com/passforge/
├── PassForgeApplication.kt
├── data/
│   ├── KeeEntry.kt              # Entry model
│   └── KeePassRepository.kt     # Database parsing
├── service/
│   ├── PassForgeCredentialService.kt  # Credential Manager
│   └── PassForgeAutofillService.kt    # Autofill Service
└── ui/
    ├── MainActivity.kt          # Main screen
    ├── UnlockActivity.kt        # Unlock prompt
    └── CredentialPickerActivity.kt
```

## Dependencies

- [kotpass](https://github.com/AugustCL/kotpass) - KeePass database parsing
- AndroidX Credentials API
- Jetpack Compose

## License

MIT
