# proveit

A free, open-source iPhone app that records a study or work session as a timelapse. In early development.

## Put it on your iPhone from Linux

Needs `gh` (signed in), `usbmuxd` and [xtool](https://github.com/xtool-org/xtool) 1.26.0.

    scripts/phone

GitHub Actions builds the app. The script downloads the newest build from `main`, signs it with your Apple ID and installs it over USB. With a free Apple ID the app stops opening after 7 days: run the script again, and do not delete the app first.

## Work on it from a Mac

    brew install xcodegen
    xcodegen --spec ios/project.yml
    open ios/proveit.xcodeproj
