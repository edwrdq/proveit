# proveit for Android, Linux and Windows

`core` has sessions, storage and syncing, with no screens. It is the counterpart of `ios/ProveitCore`, follows `server/README.md` and has the same tests. Change a rule in both.

`desktop` is the app for Linux and later Windows. Its tests draw the screens into `desktop/build/pictures`, to compare with `design/screens`.

    ./gradlew :core:test :desktop:test

Needs Java 17 or later, and ffmpeg. `node ../server/test/kotlin.mjs` runs its sync code against a real server.
