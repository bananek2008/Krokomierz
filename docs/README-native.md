# A Few More Steps — Android Native App

This project is the native Android application. The app UI, navigation, step counter, location, map, diary, saved places, settings and walking-route tracker are implemented in Android Java; it does not use a WebView or depend on the old website.

## Project

- Application ID: `pl.afewmoresteps.app`
- App name: `A Few More Steps 🌍`
- Version: `2.0.0` (versionCode `4`)
- Minimum Android version: Android 8.0 (API 26)
- Compile / target SDK: 35
- Main UI: Java native views
- Map: OSMDroid / OpenStreetMap tiles
- Backend: Neon PostgreSQL + Neon Functions

## Build

Use JDK 17, Android SDK Platform 35, build-tools 35.0.0 and Gradle 8.9.

```bash
cd android
gradle assembleDebug
```

Release signing uses the original A Few More Steps Android keystore. The keystore and its password are intentionally not included in this source archive. To build an installable release, configure Gradle signing with the original keystore and alias `afmsrelease`; never commit the keystore or password to a repository.

## Native services

- `StepCounterService`: Android hardware step detector/counter, with a filtered accelerometer fallback.
- `RouteTrackingService`: foreground location tracking while a walk is in progress.
- `NativeApi`: Neon native-app API (diary, places, routes, settings and achievements).
- `Api`: existing account/session, daily activity, visited cities and admin trip API.

## Privacy and data

User data lives in the existing Neon database. Tokens are held in Android private app storage; API requests use bearer sessions. No user passwords, signing keys or private tokens are included in this archive.
