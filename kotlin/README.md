# proveit for Android, Linux and Windows

`core` has sessions, storage and syncing, with no screens. It is the counterpart of `ios/ProveitCore`, follows `server/README.md` and has the same tests. Change a rule in both.

`desktop` is the app for Linux and Windows. What they do differently is in `Linux.kt` and `Windows.kt`. Its tests draw the screens into `desktop/build/pictures`, to compare with `design/screens`.

    ./gradlew :core:test :desktop:test

`ui` is what the apps share: colours, type, pen circles, and the code behind the people screens.

`android` is the Android app. It is left out unless `ANDROID_HOME` is set or `local.properties` names the SDK.

    ./gradlew :android:installDebug                  # onto a phone or emulator
    ./gradlew :android:connectedDebugAndroidTest     # makes and checks videos there
    ../scripts/android-screenshots FOLDER            # every screen, light and dark

`:android:installTrial` is the shrunken release build with a test key, that may also talk to a server on this computer.

`scripts/linux` builds the Linux app and puts it in your app menu. Run it again to update. `scripts/linux remove` takes it out and leaves the sessions.

To try the app without a webcam or your own sessions, set `PROVEIT_CAMERA` to any ffmpeg input, such as `-re -f lavfi -i testsrc=size=1280x720:rate=10`, and `PROVEIT_HOME` to another folder.

On Windows, `gradlew.bat :desktop:packageMsi` makes an installer, with ffmpeg in it. GitHub does it on every push, installs it and clicks through it with `desktop/windows/tour.ps1`. The installer and the pictures are kept with each run, as `windows` and `windows-tour`.

Needs Java 17 or later, and on Linux ffmpeg. Filming the screen also needs GStreamer with its PipeWire plugin, and a desktop portal. Without them the app does not offer it. `node ../server/test/kotlin.mjs` runs its sync, sharing and room code against a real server.
