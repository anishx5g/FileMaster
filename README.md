# FileMaster Android

An offline-first Android file manager starter built with Kotlin and Jetpack Compose.

## Current milestone
- Native Android project scaffold
- Dark theme by default and a theme toggle
- Android Storage Access Framework folder picker with persisted access
- Lists items in the selected folder
- Creates folders in the selected root
- No INTERNET permission and no app network calls

## Not yet implemented
Nested navigation, copy/move/rename/delete, archive creation/extraction, password archives, storage analysis, recycle bin, viewers and app management. This is a development starter, not a finished app.

## Build
Requires JDK 17 and Android SDK Platform 35. Run `gradle assembleDebug` in an Android Gradle environment. The first CI run is a build verification step; the APK must not be considered available until the pipeline succeeds.

## Android access limits
File access is controlled by Android's Storage Access Framework. Protected system folders and other apps' private data are not accessible.