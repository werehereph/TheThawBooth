# The Thaw Booth - Android app

Hybrid app: your Thaw Booth screens and settings run inside the app, and every answer is
recorded by a native Android camera screen (CameraX, hardware encoder, up to 1080p).
Videos are saved to Movies/ThawBooth: one continuous video for all cards and players, front camera mirrored, question and "Follow @handle" added.

## Get the APK (no Android Studio needed)
1. Create a new GitHub repository and upload everything in this folder
   (including the hidden `.github` folder), so `app/`, `build.gradle.kts` and `.github/` sit at the top level.
2. Open the repo's **Actions** tab. The "Build APK" workflow runs on every upload (or press "Run workflow").
3. When it finishes (about 5 minutes), open the run and download the **thaw-booth-apk** artifact. Unzip it.
4. Copy `app-debug.apk` to the phone, open it and allow "install unknown apps" when asked.

## Or with Android Studio
Open this folder, wait for the sync, then Build > Build APK(s).

## Notes
- Android 10 or newer. First recording asks for camera and microphone permission.
- Edit the screens in `app/src/main/assets/www/index.html`.
