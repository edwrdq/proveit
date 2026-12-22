# proveit for Android, Linux and Windows

`core` has sessions, storage and syncing, with no screens. It is the counterpart of `ios/ProveitCore`, follows `server/README.md` and has the same tests. Change a rule in both.

    ./gradlew :core:test

Needs Java 17 or later. `node ../server/test/kotlin.mjs` runs its sync code against a real server.
