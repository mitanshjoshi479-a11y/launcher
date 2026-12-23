# Launcher (iOS 16 style) for Android

An Android home-screen launcher built from your iOS 16 web mockup. The UI is the mockup itself
(`app/src/main/assets/index.html`) running inside a WebView, wired to real Android data.
The original, unchanged mockup is in `mockup/index.html`.

## Build the APK from Termux (GitHub Actions does the compiling)

```sh
pkg update -y && pkg install -y git gh unzip
termux-setup-storage                      # allow storage access once
cd ~ && unzip -o ~/storage/downloads/launcher.zip && cd launcher

git config --global user.name  "YOUR NAME"
git config --global user.email "you@example.com"
git init -b main && git add -A && git commit -m "iOS 16 launcher"

gh auth login                             # GitHub.com > HTTPS > log in with a web browser (or paste a token)
gh repo create launcher --public --source=. --remote=origin --push

sleep 15
RUN=$(gh run list --limit 1 --json databaseId -q '.[0].databaseId')
gh run watch "$RUN" --exit-status         # about 5 minutes
gh run download "$RUN" --name launcher-apk --dir ~/storage/downloads
termux-open ~/storage/downloads/launcher-release.apk     # or open it from your file manager
```

You can also re-run the build from the repository's Actions tab (Run workflow) and download the
`launcher-apk` artifact there.

## First start

1. Press Home and choose **Launcher** > Always.
2. Open the notification shade (swipe down at the top left or centre) and tap **Allow**; enable *Launcher*
   under notification access. This is what makes real notifications appear.
3. Open Control Center (swipe down at the top right). The first time you move the brightness slider or tap
   the rotation lock, Android asks for *Modify system settings*; allow it for Launcher.
4. Optional: tap the Focus tile once to grant Do Not Disturb access, and open Recents once and tap
   *Allow usage access* so Recents lists every recently used app.

## What is real

| Feature | Behaviour |
|---|---|
| Apps | Home screen and App Library show the apps actually installed. Installing or removing an app updates the launcher by itself. New apps are added at the end; pages grow as needed. |
| Icons | Your mockup icons for apps it has a match for (phone, browser, messages, mail, camera, gallery, maps, music, calendar, clock, calculator, settings, files, recorder...). Every other app shows its own icon. |
| Play Store | Shown as **App Store**. |
| Opening / closing | Same morph as the mockup: the tapped icon expands to full screen while the real app starts, and shrinks back into the icon when you return home. |
| Notifications | Real notifications. Tap to open, x to dismiss, Clear all. |
| Control Center | Bluetooth, flashlight, rotation lock, Do Not Disturb, brightness slider, volume slider and media buttons act directly. Wi-Fi, mobile data and airplane mode open Android's own switch (Android 10+ does not let apps flip them). Cast, timer, camera and calculator open the matching app. |
| Recents | Swipe up from the dock area on the home screen. Cards show the apps you used last; tap to reopen, swipe a card up (or tap x) to close that app. |
| Widgets, wallpaper, drag and drop, App Library search | As in the mockup. The battery, clock and calendar-date widgets are live. |

## What is not real (be aware before you post)

- The **Weather** and **Notes** widgets are the mockup's sample content; nothing is fetched.
- Android does not give third-party launchers app screenshots, so Recents cards show the app icon and
  name rather than a live preview. The system's own Overview button still opens the system Recents.
- Status bar icons come from Android's own status bar.

## Project layout

- `app/src/main/assets/index.html` the launcher UI
- `app/src/main/java/com/ios16/launcher/` MainActivity (WebView + bridge), AppIndex (apps and icons),
  Controls (quick settings), NotifService (notifications)
- `.github/workflows/build.yml` GitHub build; `gradle :app:assembleRelease`
