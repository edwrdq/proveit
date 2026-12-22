# proveit

A free, open-source iPhone app that records a study or work session as a timelapse. Pick a tag, press the red circle, put the phone down facing you, work. At the end: a short video, the time, something to share. Signing in syncs sessions between devices and shares them with friends and groups.

One complete app, backend included. No MVP split, no placeholder screens, no "coming soon".

Native Swift and SwiftUI, iOS 17 and up. The Mac app (macOS 14 and up) is in `ios/Mac` and takes its model, sync and small parts from `ios/App`. No web views, no cross-platform UI framework. Session logic lives in a Swift package with no UI code. The apps for Android, Linux and Windows are in `kotlin/`, on the same backend: see `kotlin/README.md`.

`PLAN.md` says where the project stands and what is next. Keep it current. Detailed notes go in `PROGRESS.md`, which stays on your own computer and is not committed. The steps and their STOP points are copied at the end of this file.

## How to work

- Work through the steps in order. Commit after each. Keep going unless a step says STOP, which means show the maintainer and wait.
- Check Apple's current docs before using an API. Do not rely on memory.
- You cannot see the phone. Say plainly what only a person with a phone can test, with short steps.
- Comment what somebody new to Swift or Kotlin would not recognise.
- Do not add features nobody asked for. List ideas at the end.
- Never use another timelapse app's name, logo or screenshots.
- Never build with Apple's SDKs on Linux: the Xcode agreement forbids it (sections 2.5 and 2.7). GitHub's macOS runner builds; Linux only signs and installs.
- Nothing may need a paid Apple account before step 11.

## What the app does

- Modes: stopwatch, timer (50 minutes unless changed), pomodoro (25 / 5 unless changed).
- Tags: one per session. Add, rename, delete.
- Filming: one frame every 5 seconds, played at 30 fps, so 1h 24m becomes 34 seconds.
- Pause stops both the clock and the filming.
- Private by default: frames and videos stay on the phone unless that session is shared. Sharing is chosen per session, never automatic. Backup (asked for later) is a switch, off by default, and shows videos to nobody else.
- Sessions and tags sync through a backend anyone can host. Without an account or a connection, everything else still works.
- Friends and groups: share sessions, see who is working now, give kudos, nudge.
- Leave out: leaderboards or any ranking of friends, streaks, app blocking, push notifications.

### Leaving the app

Switching apps or locking the phone never stops the clock. iOS stops the camera then, and that is fine: stop taking frames, keep counting, start filming again by itself on return. The video skips that part. Do not try to keep the camera running in the background.

While away, a Live Activity shows the running time on the lock screen and in the Dynamic Island, with the red dot. Tapping it returns to the app. In the app, keep the screen awake.

### Defaults that are still open (easy to change, list them at the end)

- Filming continues through pomodoro breaks, but breaks do not count toward the time.
- When a timer reaches zero the session ends and the finished screen is waiting, with a local notification if in another app.
- A pause can last as long as you like.
- A session counts for the day it started.
- Friends see that someone is working, their tag and their running time only after that person turns it on. The app asks when they add their first friend.
- A nudge says `proveit???`. One per friend per day. Nudges can be turned off.
- Reminders (asked for later): days and one time, made on the phone, and none on a day with work. They say `proveit???`.
- One video everywhere, 540 x 960 at 1.5 Mbit/s: on the phone, shared and backed up. 500 MB a person on the server.
- If the app was killed during a session, the next launch offers to carry on or to end it at the last moment the app was running. No saved frame is lost.

## Design

`design/screens/` has the approved screens as PNG and HTML. Copy the HTML's values, not the HTML. Drawings, tags and times in them are placeholders. The desktop ones are for Mac, Linux and Windows.

- Colours: paper `#F3EDE0`, ink `#17130F`, red `#D6361F`, black behind a running session. Nothing else except the user's footage. Dark mode follows the system: paper and ink change places, red stays. Share cards are always on paper.
- Type: Sofia Sans Extra Condensed 800 for big words and numbers, Sofia Sans 500 and 700 for the rest. Bundle the fonts and their licence.
- Full-strength text only. No grey, faded or see-through text. Rank by size and position.
- No cards, panels, shadows, gradients, pills or badges. Things sit directly on the page.
- Few words, lowercase and short. No taglines, helper sentences or emoji.
- Red means recording: the start circle, the live dot, the dot that ends the wordmark. Nothing else is red.
- Pen circles: what is picked gets a hand-drawn circle that draws itself. Shapes and timings in `design/pen-circles.json`. Neighbours use different shapes.
- Handwriting only in the wordmark, the pen circles and the `???` on empty days. The wordmark writes itself in once per launch, stroke by stroke, red dot last. Paths come from `design/*.svg`, loaded from one place, because they may be redrawn.
- The recording dot blinks on a 1.6 s loop: on for the first 55%, then off, no fade. Paused means solid. Solid in a Live Activity, which cannot blink.
- Reduce Motion: nothing blinks or draws. It is just there.
- Screens are 390 x 844. Support small and large iPhones, the notch, larger text sizes and VoiceOver. Portrait only. Normal iOS behaviour for swiping back, sharing and permissions.

## Steps

### 1. Get an app onto an iPhone

Find the simplest way to build on Linux and install over USB:

- Try `xtool` first. It builds Swift packages into iOS apps on Linux. Check its docs for the Swift and Xcode versions it needs now, whether it supports app extensions (the Live Activity needs one), and what it cannot do. It has had no simulator and no asset catalog support, so load images and fonts as plain files.
- If it falls short, build on a GitHub Actions macOS runner and install the result from Linux.
- Either way, use a macOS runner to run the tests and take simulator screenshots, so you can see your own work.

It has to work with a free Apple ID, whose apps stop opening after 7 days. Make reinstalling one command that keeps the sessions, and do not use anything that needs a paid account before step 11. Check whether Live Activities work without one, and list any Apple licence terms that affect building on Linux.

STOP when a page showing the wordmark on paper runs on a phone.

### 2. Test the risky parts

With debug buttons only: film for 20 minutes, with a visit to another app and a locked phone in the middle, and show a Live Activity. Report whether the time is right, the frame count, battery used and phone temperature.

STOP and report what worked. If something cannot work, propose the closest thing that can.

### 3. Sessions and storage

Build the session logic and storage with tests: modes, pausing, breaks, tags, crash recovery, and totals by day, week, month and all time, including empty days. Save start, pause and end times and work out the elapsed time from them, so it stays right while the app is suspended. Pass the clock in so tests never wait.

Give every session and tag a random ID, a changed time and a deleted marker, because step 9 syncs them.

### 4. Start screen

Reference: `phone-start`. Tapping `50 minutes` or `25 / 5` changes the numbers. Remember the last choices. The reference has no camera preview, so find a way to check the framing before starting. Ask for the camera only when it is needed.

STOP and show this screen before going on, since the rest follow its style.

### 5. Recording

References: `phone-recording` and `phone-recording-dimmed`. Stopwatch counts up, timer and pomodoro count down. Tapping the time switches to thin outlines and lowers the brightness, and tapping again restores it. Always restore the phone's brightness on leaving. Make it hard to end by accident, without a popup. Finish the Live Activity here too.

### 6. Finished and the video

Reference: `phone-finished`. Make an H.264 video from the frames, and delete the frames only once the video is checked. The still image is vertical slices from across the session, earliest on the left, signed with the wordmark. Play the video in place. `save video` goes to Photos.

### 7. Share card

There is no mockup for this. It is the picture people post, so it should be recognisable as proveit when small and make the person look good. Use the real footage, time and tag, with no made-up stats, slogans or QR codes.

STOP and show three clearly different ideas as images, at 1080 x 1920 and 1080 x 1080. After one is picked, `share` offers it as a picture and as a video, through the normal iOS share sheet.

### 8. History

Reference: `phone-history`. Each day is a strip of that day's footage, and a longer strip means more time. Empty days get the handwritten `???`. Days that have not happened yet get nothing. Only the week is drawn, so work out month and all in the same style. Tapping a day opens its sessions to play, save, share, retag or delete.

### 9. Accounts and sync

The backend is PocketBase: one program with accounts and a database. The main one runs on a small cloud server with its own HTTPS address, and others can run their own. Do not use a Cloudflare Tunnel or any other tunnel for anything. Do not write a custom server.

- It moved off GitHub, so get it through pocketbase.io, pin the version, and read the changelog before updating, because it is not at 1.0 yet.
- Put its setup in `server/`: migrations, access rules and a Docker compose file that also handles HTTPS.
- Keep every file in S3-compatible storage, Cloudflare R2 for the main server: shared videos, still images and database backups. The cloud server's own disk holds only the live database.
- Suggest two or three places to host it, free or cheap, with current prices and limits. STOP for a choice before setting anything up.
- Sync sessions and tags here. Videos are uploaded only by sharing, in step 10. A session from another device therefore has no footage, so give it a plain ink strip in history.
- Sign in with a code sent by email, not a password. Limit how often codes can be tried.
- The phone's copy is the real one. The app never waits for the server, and being offline is not an error.
- Pull a person's own changes using the time the server sets, not the phone's clock, with some overlap so nothing is missed. The last change to reach the server wins. Deletes sync too.
- The app uses the main server unless someone enters their own address in settings.
- Back up the database to storage every day, and write and test the steps to restore it.
- People can export their data and delete their account in the app.
- Describe the collections and sync rules in `server/README.md`, so other apps can follow them.

Test it with two simulated phones: offline edits, conflicts, deletes and a wrong clock. Prove that one account cannot read another's data.

STOP and show where sign-in goes before building that screen. Leave room for friends and groups, and do not crowd the start screen.

### 10. Friends and groups

There are no mockups for these screens, so design them in the same style. A feed of cards is exactly what this should not be.

STOP and show pictures of every new screen, and how to get to them from the start screen, before building.

- **People:** everyone picks a username. Add a friend with a short code or a link, and they have to accept. No contact upload and no public search.
- **Groups:** make one, invite with a code, leave, rename, remove someone. The person who made it can delete it or hand it over.
- **Sharing:** from the finished screen or history, pick friends, a group or both. It sends the video, still image, time and tag. Unsharing or deleting removes the video from the server.
- **Seeing sessions:** play a friend's video, give kudos, and save nothing to the phone unless asked.
- **Working now:** show who has a session running and their time. The app is asleep in the background, so send the start, pause and end, and let the server's copy expire instead of relying on regular updates.
- **Nudges and kudos:** they appear when the app is opened. No push notifications.
- **Safety:** remove, block and report people, and report a session. Check Apple's current rules for apps where people share content, and build what they require, including a way for whoever runs the server to handle reports.

On the server:

- Shrink videos for sharing and upload them in the background, carrying on after a lost connection. Set limits on size and total storage per person that a host can change, and suggest numbers.
- The app uploads and loads videos straight from storage through short-lived links, so they never pass through the server. Someone hosting their own copy can use any S3-compatible storage. Check R2's current terms, free allowance and price first, and work out what a hundred active people would cost.
- Check permission every time the app asks for a video link, and make links expire within minutes.
- Friends and groups work between people on the same server. Say so where someone enters their own server address.
- Deleting an account deletes everything it shared.

Test with three accounts: a friend, a group member and a stranger. Prove that the stranger sees nothing, and that unfriending, blocking, leaving a group and unsharing each stop new video links at once, and old ones within minutes.

### 11. Release

Make it ready for the App Store: app icon, first launch, permission wording, privacy details, account deletion, a privacy policy page, rules for shared content, store screenshots and text. Check Apple's current rules and which SDK uploads must use. Build and upload from a GitHub Actions macOS runner, with signing keys stored as secrets that the maintainer adds.

Write a README that says what proveit is, how to build it and how to host the server. Pick an open-source licence, and check that it is compatible with the App Store.

Run a full session on a phone from start to share, then list what only a person can test and the defaults that are still open.

STOP before uploading anything to Apple. The maintainer does the final submission.

## Done means

- A full session works on a real iPhone, including a trip to Spotify, and the time is right.
- Every screen matches its PNG.
- The tests pass on a clean checkout.
- A session made on one device shows up on another with the same account.
- A friend can watch a shared session, and a stranger cannot.
- With the server switched off, recording, history and saving videos still work.
- Nothing is left between the app and an App Store submission except the parts only the maintainer can do.
