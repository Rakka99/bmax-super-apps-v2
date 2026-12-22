> Historical certification note: this document records an earlier SDK baseline. The current source uses compileSdk/targetSdk 37.

# BMAX Super Apps — Phase 34 Production Build Certification

## Objective
Provide a reproducible Android build gate for Debug, unit tests, Release APK and Release AAB while preserving the existing UI exactly.

## UI contract
No theme, color palette, layout, navigation graph, component structure, or visual hierarchy is changed by Phase 34.

## Build matrix
- Kotlin: 2.2.10
- Android Gradle Plugin: 9.1.1
- Gradle: 9.3.1
- JDK: 17
- compileSdk: 36.1
- targetSdk: 36
- minSdk: 26
- Release R8/resource shrinking: enabled

## CI
`.github/workflows/android-production-gate.yml` performs:
1. JDK 17 setup
2. Android SDK setup
3. Gradle 9.3.1 installation without requiring a bundled wrapper JAR
4. static security/build gate
5. Supabase/Maps environment configuration from GitHub Secrets
6. Debug compilation
7. unit tests
8. signed Release APK/AAB when signing secrets are configured

## Required GitHub Secrets
- `SUPABASE_URL`
- `SUPABASE_ANON_KEY`
- `MAPS_API_KEY` (optional if Maps is not used by the build path)
- `KEYSTORE_PATH`
- `STORE_PASSWORD`
- `KEY_PASSWORD`

The Android project must never contain a Supabase service-role/secret key.

## Local build
Use Android Studio with JDK 17 and Android SDK 36 installed. If the Gradle wrapper JAR is unavailable, install Gradle 9.3.1 locally and run:

```text
gradle :app:assembleDebug
gradle :app:testDebugUnitTest
gradle :app:assembleRelease
gradle :app:bundleRelease
```

## Certification status
Source/CI gate prepared. Actual compile and device runtime certification must be performed in an environment with Android SDK, Gradle 9.3.1, and the required build secrets.

## Database baseline at Phase 34
- customers: 145,758
- active billers: 106
- active supervisors: 0
- billings 202608: 26,800
- orphan billing 202608: 0
- orphan payments: 0
- active unassigned tasks: 0

A Supervisor test account must be a real active profile; Phase 34 does not fabricate one.
