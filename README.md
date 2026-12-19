# Personal HRMS

Offline, private HR + payroll app for a single company. Data lives on-device (localStorage / SQLite-equivalent) — **no server, no login**. Ships as a signed Android APK wrapping a single-page web app in a WebView.

**Current release: v1.9** (Astryx design + Google Drive backup)

---

## Features

- Employees, departments, designations (controlled master lists), attendance
- Payroll engine with importable custom formulas (PF/ESI/PT/Net defaults for India)
- India/TN statutory calendar (EPF, ESI, TDS, PT due dates)
- Dashboard with **dynamic** compliance count
- Excel/CSV export, PDF payslips, WhatsApp/SMS share
- Optional device lock (phone PIN/fingerprint, default OFF)
- First-run walkthrough (replayable from Settings)
- Bottom navigation fully visible above system nav
- Double-back-to-exit; brand splash (no white flash)
- **Google Drive backup/restore** via Android system file picker (on-demand account connect)
- Astryx design language (Meta open-source tokens) — visual only, zero data changes

---

## Project layout

```
index.html              # Entire web app (UI + logic + styles) — single source of truth
android-src/            # Android WebView shell
  AndroidManifest.xml
  src/com/personalhrms/app/
    MainActivity.java   # Bridge, lock, SAF Drive save/open, back handling
    ShareFileProvider.java
  assets/index.html     # Copy packaged into the APK (synced by build.sh)
  res/                  # Icons, splash, themes
keys/hrms.keystore      # Signing key (NOT for git — see .gitignore)
build.sh                # Reproducible APK build
PersonalHRMS-v1.9.apk   # Latest signed release
app_icon_512.png        # Source icon
```

---

## Run the web app locally

```bash
cd hrms-personal-app
python3 -m http.server 8000
# open http://localhost:8000/index.html
```

---

## Build the APK

Prerequisites: JDK 8+, Android SDK with `platforms;android-34` and `build-tools;34.0.0`.

```bash
export ANDROID_HOME=/path/to/android-sdk
export KEYSTORE_PASSWORD='your-keystore-password'  # supply locally; never commit it
chmod +x build.sh
./build.sh 1.9
# → PersonalHRMS-v1.9.apk
```

Manual pipeline (same as build.sh):

1. `aapt2 compile --dir android-src/res -o res.zip`
2. `aapt2 link … --java gen` (generates R.java)
3. zip `assets/` into the APK
4. `javac --release 8` (sources + R.java)
5. `d8 --min-api 24` → `classes.dex` → zip into APK
6. `zipalign -f 4` → `apksigner sign` with `keys/hrms.keystore`

**Keystore:** keep the signing key and its credentials outside GitHub. Do not regenerate the original key if you need to publish upgrade-compatible APKs; store it securely and provide its alias/password locally when building.

---

## Google Drive backup (in-app)

- **More → Backup & Restore → Backup to Drive / Restore from Drive**
- Uses `ACTION_CREATE_DOCUMENT` / `ACTION_OPEN_DOCUMENT` (Storage Access Framework)
- Google Drive appears in the system picker when a Google account is signed in on the phone
- No OAuth app, no server, no credentials stored in the app

---

## Push to GitHub

This project is already in its GitHub repository. For future changes, use the repository's existing branch and remote; do not initialize a second repository or replace its remote.

`keys/`, `build/`, `test-shots/`, and older APKs are gitignored. Never commit `keys/hrms.keystore` or signing credentials, even to a private repo. Back up the key securely outside this repository. The signing password is read from the local `KEYSTORE_PASSWORD` environment variable and is not stored here.

---

## Data

- Storage key: `personal_hrms_db_v1` (localStorage)
- Backup format: JSON with `employees`, `payroll`, `formulas`, `masters`
- Restore replaces current data after explicit confirmation
