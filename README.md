# FileMaster Android

FileMaster is an offline-first Android file manager built with Kotlin and Jetpack Compose.

## Implemented in the current debug build

- Android Storage Access Framework folder picker with persisted folder access.
- Remembers the last selected folder and Dark/Light theme.
- Nested folder navigation with List and Grid views.
- Search within the current folder or recursively through subfolders.
- Sort by name, date, size, or type; switch ascending/descending.
- Save favorite files for quick access.
- Open files through Android's compatible apps.
- Create folders, multi-select, copy, cut, paste, and rename.
- Recycle Bin stored inside the selected root folder; restore items to the selected root or permanently delete them from the bin.
- Create ZIP archives from selected files/folders.
- Extract ZIP archives; unsafe absolute and parent-directory paths are skipped, with a 2 GB expanded-data safety limit.
- Storage Analyzer that counts files, folders, and total bytes (including Recycle Bin contents).

## Current limitations

- Recycle Bin restore returns items to the selected root folder, not their original subfolder.
- ZIP support only: encrypted ZIP, 7z, and RAR are not implemented yet.
- Recursive search is available with a 10,000-item scan cap and up to 1,000 displayed matches.
- Favorites currently saves files (not folders) using their SAF document URIs.
- No runtime testing on a physical Android phone has been completed yet. A successful CI build confirms compilation and APK packaging, not every file-provider operation.
- Android controls folder access through the Storage Access Framework. Protected system folders and other apps' private data are not accessible.

## Build

The GitHub Actions workflow builds a debug APK using JDK 17 and Android SDK Platform 35. Open the repository's **Actions** tab, select **Build FileMaster APK**, open a successful run, then download the **FileMaster-debug-APK** artifact.

The debug APK is for testing. Do not treat it as a signed release build.

## Planned next stages

1. Restore files to their original folders and improve partial-operation recovery.
2. Add sorting, recursive search, favourites, and recent files.
3. Add text/image/document previews.
4. Evaluate license-compatible 7z/RAR libraries and password-protected archive support.
5. Add advanced network/cloud connections only after the offline core is stable.
6. Complete physical-device testing, accessibility polish, and a release build/signing setup.
