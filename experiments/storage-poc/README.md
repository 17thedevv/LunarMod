# Android storage PoC

Minimal Kotlin Activity and instrumentation test exercise only this package's own `filesDir`. It declares no storage permissions and does not request SAF or `MANAGE_EXTERNAL_STORAGE`. The package does not attempt to open another application's files. The instrumentation target now compiles and runs the **same** Asset Engine source as the JVM PoC. The engine uses `java.nio.file` APIs, so this PoC sets `minSdk 26` (Android 8.0); compatibility on API 23–25 remains unverified and would need a Java I/O implementation or supported desugaring before claiming support.

The host asset engine suite injects permission denied/revoked, insufficient capacity and operation failures against a synthetic target. Android instrumentation invokes the real engine on synthetic ZIP packages under the app private directory; the large-package test covers 10, 50 and 100 MiB inputs on the connected emulator. It does not verify physical-device memory/performance, Android/data access, OEM behavior, SAF revocation dialogs, publisher authorization, or game integration.

Reproducible command from this directory using the shared wrapper at `../asset-engine-poc/gradlew.bat`:

```powershell
..\asset-engine-poc\gradlew.bat -p . connectedDebugAndroidTest
```

Toolchain selection: compileSdk/targetSdk 36, minSdk 26, AGP 8.13.2, Gradle 8.14.3, Kotlin plugin 2.2.21. API 23–25 compatibility for the shared engine is unverified. Android developer docs identify AGP 8.13 support through API 36.1 and Gradle 8.13 minimum; sources checked 2026-12-02.
