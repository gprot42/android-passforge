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

### Browser Setup (Brave, Chrome, Firefox)

After enabling PassForge as a provider:

1. **Brave/Chrome**: Navigate to a login page → tap username/password field → PassForge suggestions appear above keyboard
2. **Firefox**: May require enabling autofill in Firefox settings: Menu → Settings → Logins and passwords → Autofill
3. If no suggestions appear, ensure the database is **unlocked** in PassForge app first

**Troubleshooting:**
- If credentials don't appear, open PassForge and verify "Unlocked X entries" is shown
- Some apps require Autofill Service; others work with Credential Manager only
- Try enabling both services for maximum compatibility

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
