# Horizon Browser

A standalone Android browser (`com.horizon.browser`) powered by **GeckoView** (`162.0.20261214154921`) and **Jetpack Compose**.

## Quickstart: Push to GitHub & Download the APK

1. **Create a GitHub repository** and push this project to `main` (or `master`):
   ```bash
   git init
   git add .
   git commit -m "Initial Horizon Browser setup"
   git branch -M main
   git remote add origin https://github.com/<your-username>/<your-repo>.git
   git push -u origin main
   ```
2. **Wait for GitHub Actions to finish** — the workflow (`.github/workflows/build.yml`) automatically runs unit tests, compiles the release APK, and publishes a GitHub Release.
3. **Download the APK**:
   - **Releases tab**: Open the latest `Horizon Browser #<run>` release and download the `.apk` asset (the newest 5 releases are kept).
   - **Actions tab**: Open the workflow run and download the `horizon-release-apk` artifact (the newest 5 artifacts are kept).
4. **Install on Android**: Copy or download the APK onto your `arm64-v8a` device (Android 8.0 / API 26+) and install it.

> **No signing secrets required on first push:** If `RELEASE_KEYSTORE_B64` is not set in repository secrets, CI falls back to debug signing so builds succeed immediately. To sign with your own release key later, add `RELEASE_KEYSTORE_B64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` under **Settings → Secrets and variables → Actions**.

## Architecture Overview

- **Engine**: Mozilla GeckoView (`org.mozilla.geckoview:geckoview:162.0.20261214154921`) fetched from `https://maven.mozilla.org/maven2/`.
- **UI**: Jetpack Compose (BOM `2024.06.00`) with Material 3 and `material-icons-extended`.
- **Target & ABI**: `minSdk = 26`, `compileSdk = 36`, `targetSdk = 36`, Java 17, Kotlin `1.9.24`, AGP `8.5.2`, Gradle `8.7`. Defaults to `arm64-v8a` ABI filtering to keep APK size lean (override with `HORIZON_ABI_FILTERS`, e.g., `arm64-v8a,armeabi-v7a`).
- **Security**: HTTPS-only network policy by default (`usesCleartextTraffic="false"`), allowing cleartext traffic strictly for `localhost`, `127.0.0.1`, and `10.0.2.2` for local development.
- **Entry Point**: `MainActivity` handles launcher launches and external `http`/`https` `ACTION_VIEW` intents with config-change handling for smooth orientation and screen-size transitions.

## Local Build Commands

```bash
gradle testReleaseUnitTest --no-daemon --stacktrace
gradle assembleRelease --no-daemon --stacktrace
```
