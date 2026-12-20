# Comeback Loop (Android MVP)

Single-screen, offline-first habit-restart app. Measures how fast you come back, never streaks.

## Get the APK (no Android Studio needed)

1. Create a new GitHub repository (private is fine).
2. Upload everything in this folder, including the hidden `.github` folder.
   If `.github/workflows/build-apk.yml` did not upload, use "Add file > Create new file" on GitHub,
   type `.github/workflows/build-apk.yml` as the name, and paste the file's contents.
3. Open the repo's **Actions** tab, pick **Build APK**, and wait for it to finish (about 5-8 minutes).
   If it did not start by itself, press **Run workflow**.
4. Open the finished run, scroll to **Artifacts**, download `comeback-loop-debug-apk`, unzip it.
5. Copy `app-debug.apk` to your phone and open it. Allow "Install unknown apps" for your file manager when asked.

If the run fails, open it, copy the red error text, and send it to Claude.

## Notes

- `callModel` is `null` in `MainActivity`, so goal shrinking uses the offline keyword rules.
  To use an LLM, point `callModel` at your own backend proxy (temperature 0.2). Never put an API key in the app.
- On Xiaomi/Redmi (MIUI), set the app's battery saver to "No restrictions" and turn on Autostart,
  otherwise the 48-hour reminder may be delayed.
