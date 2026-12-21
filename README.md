# 🎬 The Thaw Booth

**An icebreaker card game that films itself.** Flip a question card, answer out loud on camera, and get a ready-to-share vertical video with your question and handle already on it.

[![Build APK](https://github.com/werehereph/thaw-booth/actions/workflows/build-apk.yml/badge.svg)](https://github.com/werehereph/thaw-booth/actions/workflows/build-apk.yml)
![Platform](https://img.shields.io/badge/platform-Android%2010%2B-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-CameraX%20%2B%20Media3-7F52FF)

Made for parties, events, classrooms, team nights and content creators. Hand the phone around, pick a card, and let everyone answer. No editing needed.

<!-- Add screenshots here, for example:
<p align="center">
  <img src="docs/cards.png" width="220"> <img src="docs/recording.png" width="220"> <img src="docs/settings.png" width="220">
</p>
-->

---

## ✨ Features

### 🃏 Icebreaker cards
- **Three groups:** Kids (under 12), Teens (12 to 17) and Adults (18 and up), each with its own question bank.
- **Flip and answer:** tap the card to flip to a new random question, then tap **Answer** to record or **Pass** to skip.
- **Edit the question bank:** add, delete or reset questions for each group.

### 🗂️ Your own question categories
- Create a category (for example *Christmas party* or *Office team-building*) by pasting a list of questions separated by commas.
- Assign a category to one age group, then choose **General questions** (the default) or **your category** every time you start.
- Edit or delete categories at any time.

### 🤖 "Ask ChatGPT" question helper
- Type a theme, choose the age group, the language (English or Filipino) and how many questions you want (10, 15, 20 or 30).
- The app builds a ready-made request and opens ChatGPT in your browser. Copy the answer, paste it back into the app, and your category is ready.

### 🎥 Smart video recording
- **Native camera screen** built on CameraX, with the hardware encoder and up to 1080p quality.
- **Front camera is mirrored** in the saved video, so it matches what you saw while recording.
- **Several players and several cards in one video:** 1 to 5 players and 1 to 5 cards per video, all saved as a single clip.
- **Flexible rules:**
  - Recording time per answer: 15 s, 30 s, 45 s or 1 min
  - Pause between players: none, 3 s, 5 s or 10 s, with a **GET READY** countdown ring that shows who is next
  - Turn order: *finish all cards first* or *take turns*
  - Questions: *same for everyone* or *random for each player*
- **Saves in the background:** videos are processed and saved by a background service with a notification, so you can keep playing while the last video finishes.

### 🖋️ Text and branding on the video
- The question appears as a **full-width bar at the top** of the video in the Poppins font.
- Choose the **text color, background color and background opacity** and see a live preview.
- Add your handle once and every video ends with a small **"Follow @yourhandle"** line at the bottom. Leave it empty to show nothing.

### 💄 Beauty effect
- Soft skin smoothing and glow for the saved video, with four levels: **Off, Light, Medium, Strong**.

### 📱 Vlogger mode
- Record freely with your own text on top and your handle at the bottom.
- Keeps recording until you tap Stop and **saves a new part every 3 minutes**. Parts are cut without dropping frames, so long recordings stay safe.
- Vertical 1080 × 1920 video at a high bitrate.

### 💾 Your videos stay yours
- Everything is saved to your phone in **Movies/ThawBooth**.
- No account or sign-in is needed.

---

## 📲 Get the APK (no Android Studio needed)

1. Create a new GitHub repository and upload everything in this folder, **including the hidden `.github` folder**, so `app/`, `build.gradle.kts` and `.github/` sit at the top level.
2. Open the **Actions** tab. The **Build APK** workflow runs on every upload, or press **Run workflow**.
3. When the run finishes (about 5 minutes), open it, go to **Summary** and download the **thaw-booth-apk** artifact.
4. Unzip it, copy `app-debug.apk` to your phone, open it and allow **Install unknown apps** when asked.

### Or build with Android Studio
Open this folder, wait for Gradle to sync, then choose **Build → Build APK(s)**.

---

## ⚙️ Requirements and permissions

| | |
|---|---|
| **Android** | 10 or newer (API 29+) |
| **Orientation** | Portrait |
| **Camera** | Needed to record answers (front or back) |
| **Microphone** | Needed to record your voice |
| **Notifications / foreground service** | Used to show progress while videos are saved |
| **Internet** | Only needed for the optional ChatGPT helper |

---

## 🧱 How it's built

The app is a **hybrid**: the screens (cards, settings, question manager) are a lightweight web UI in a WebView, and everything that touches the camera and video is native.

- **Kotlin** with **CameraX** for recording
- **Media3 Transformer and Effects** for mirroring, text overlays and the beauty filter
- **OpenGL ES, MediaCodec and MediaMuxer** for Vlogger mode
- **HTML, CSS and JavaScript** for the interface, with the Poppins font bundled
- **GitHub Actions** builds the APK automatically

### Project structure

```
ThawBooth/
├── .github/workflows/build-apk.yml     # builds the APK on every push
├── app/src/main/
│   ├── assets/www/index.html           # all screens, questions and settings
│   ├── assets/fonts/                   # Poppins for the video text
│   └── java/com/thawbooth/app/
│       ├── MainActivity.kt             # WebView host and bridge
│       ├── CameraActivity.kt           # card recording session
│       ├── VlogActivity.kt             # Vlogger mode
│       ├── VlogRecorder.kt             # continuous encoder with 3-minute parts
│       ├── Saver.kt                    # background save queue and service
│       ├── ReadyCard.kt                # "GET READY" pause screen
│       └── BeautyEffect.kt             # skin smoothing filter
└── build.gradle.kts
```

---

## 🛠️ Customize

- Edit the screens, built-in questions and texts in `app/src/main/assets/www/index.html`.
- Change the app name and icon in `AndroidManifest.xml` and `res/mipmap-*`.
- Change the build output in `app/build.gradle.kts` (package name `com.thawbooth.app`).

---

## 📄 License

This project is licensed under the **MIT License**. See the [LICENSE](LICENSE) file for details.

The bundled Poppins font is licensed separately under the [SIL Open Font License](https://openfontlicense.org/).
