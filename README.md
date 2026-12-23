# proveit

A free, open-source iPhone app that records a study or work session as a timelapse. Pick a tag, press the red circle, put the phone down facing you, work. At the end there is a short video, the time, and something to share.

- Stopwatch, timer or pomodoro. One picture every 5 seconds, played at 30 a second: 1h 24m becomes 34 seconds.
- Reminders on the days and at the time you pick, and only if you have not worked that day.
- Leaving the app or locking the phone never stops the clock. The video skips that part.
- Everything stays on the phone unless you share that session. No ads, no tracking.
- With an account, sessions sync between devices and can be shared with friends and groups. The app works fully without one.

Native Swift and SwiftUI, iOS 17 and up. Not on the App Store yet. There is a Mac app too (macOS 14 and up), and apps for Linux, Windows and Android in Kotlin, all on the same server.

What is next, and where help is welcome: [PLAN.md](PLAN.md).

## What is where

| | |
|---|---|
| `ios/ProveitCore` | sessions, storage and sync, without any UI |
| `ios/App`, `ios/LiveActivity` | the app and its Live Activity |
| `ios/Mac` | the windows and the camera of the Mac app. The rest it takes from `ios/App` |
| `kotlin` | the apps for Linux, Windows and Android: [how to build them](kotlin/README.md) |
| `server` | the backend: [how to host it, and how other apps can use it](server/README.md) |
| `design` | the approved screens and the drawn shapes |

## Build it on a Mac

Needs Xcode 26.

    brew install xcodegen
    xcodegen --spec ios/project.yml
    open ios/proveit.xcodeproj    # scheme proveit for the iPhone, proveitMac for the Mac

Set `ProveitServer` in `ios/project.yml` to your server's address, or leave it empty and the app asks.

GitHub Actions builds the Mac app as well: open the newest [mac run](../../actions/workflows/mac.yml) and take `proveit-mac`. It is not signed by a paid Apple account, so macOS blocks it the first time. To open it anyway: System Settings > Privacy & Security > Open Anyway.

## Put it on your iPhone from Linux

Apple's SDKs may only be used on Apple computers, so GitHub Actions builds the app and Linux only signs and installs it. Needs `gh` (signed in), `zip`, `unzip`, `usbmuxd` and [xtool](https://github.com/xtool-org/xtool) 1.26.0.

    scripts/phone

With a free Apple ID the app stops opening after 7 days. Run the script again, and do not delete the app first: that would delete the sessions too.

## Test

    scripts/test-core     # sessions, storage and sync. Needs Docker.
    server/test/run       # the server. Needs Node 22, Docker and PocketBase.

GitHub Actions runs the server's tests and the app's tests, and takes a picture of every screen.

## Licence

[AGPL 3.0 or later](LICENSE). In short: use it, change it and run your own server. If you change it and let others use it, share your changes.

Voice chat uses [WebRTC](ios/App/WebRTC-LICENSE.txt), on Linux and Windows through [webrtc-java](https://github.com/devopvoid/webrtc-java) (Apache 2.0) and on Android through [stream-webrtc-android](https://github.com/GetStream/webrtc-android) (Apache 2.0), and the fonts are [Sofia Sans](ios/Fonts/OFL.txt). The Windows app comes with [ffmpeg](https://ffmpeg.org) as a program of its own (GPL 3), [built by gyan.dev](https://github.com/GyanD/codexffmpeg/releases/tag/9.1). Its licence and the address of its source are next to it.

**If you charge for it, you cannot call it proveit.** The rules for the name, and a permission for app stores, are in [LICENSE-ADDITIONS.md](LICENSE-ADDITIONS.md).
