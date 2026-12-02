# Android storage PoC

Minimal Kotlin Activity and instrumentation test exercise only this package's own `filesDir`. It declares no storage permissions and does not request SAF or `MANAGE_EXTERNAL_STORAGE`. The package does not attempt to open another application's files.

The host asset engine suite injects permission denied/revoked, insufficient capacity, failure and interruption cases against a synthetic target. This Android PoC specifically demonstrates app-private directory creation, read, replacement and read-back verification on the connected emulator. It does not verify Android/data access, OEM behavior, SAF revocation dialogs, or game integration.

Reproducible command from this directory using the shared wrapper at `../asset-engine-poc/gradlew.bat`:

```powershell
..\asset-engine-poc\gradlew.bat -p . connectedDebugAndroidTest
```

Toolchain selection: compileSdk/targetSdk 36, minSdk 23, AGP 8.13.2, Gradle 8.14.3, Kotlin plugin 2.2.21. Android developer docs identify AGP 8.13 support through API 36.1 and Gradle 8.13 minimum; sources checked 2026-12-02.
