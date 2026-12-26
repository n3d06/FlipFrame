# FlipFrame

A light, smooth photo widget for the Android home screen (Android 9 and later).

- Up to 10 photos per widget; swipe up or down to flip through them
- Tap to view: zoom, rotate, swipe to the next photo, drag vertically to close
- Edit: crop, rotate, delete, drag to reorder, undo step by step
- Manage every widget in the app: pick a size when adding, rename, delete
- No permissions: photos come from Android's picker, and the app only keeps copies of the ones you choose

## Install

Build and install the APK, open the app and tap **Add widget**. You can also touch and hold the home screen, tap Widgets and look for "FlipFrame".

## Source

Kotlin. The home page uses Jetpack Compose and Material 3, the widget uses RemoteViews, and the viewer and crop editor are custom views.

## Build

Requires JDK 17 or later and Android SDK 37.1.

```
./gradlew assembleRelease
```

The APK is in `app/build/outputs/apk/release/`, signed with the build machine's debug key.

## Test

```
./gradlew testDebugUnitTest lintDebug
```

Every push to `main` and every pull request runs the build, the tests and lint.
