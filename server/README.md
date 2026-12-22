# proveit server

[PocketBase](https://pocketbase.io) 0.43.3 with a schema (`pb_migrations/`), access rules and a few routes (`pb_hooks/`), and Caddy in front for HTTPS. The database lives on the server's disk. Shared videos and the daily backups live in S3-compatible storage. Videos never pass through this server.

## Host it

Anyone may run a server. If you change the code, the AGPL asks you to offer your source to the people who use it: put your own link in `pages/index.html`. If you charge, you cannot call it proveit: see [LICENSE-ADDITIONS.md](../LICENSE-ADDITIONS.md).

You need a small Linux server with Docker, a domain name, S3-compatible storage and an SMTP service.

1. Point the domain's DNS `A` (and `AAAA`) record at the server. Open ports 80 and 443.
2. Make two private buckets, one for videos and one for backups. With Cloudflare R2: *R2 > Create bucket*, twice, then *Manage API tokens > Create*, with **Object Read & Write** on those two buckets only. The endpoint is `https://<ACCOUNT_ID>.r2.cloudflarestorage.com` and the region is `auto`.
3. On the server:

        git clone https://github.com/edwrdq/proveit && cd proveit/server
        cp .env.example .env && chmod 600 .env && nano .env
        docker compose up -d --build
        docker compose exec proveit pocketbase --dir=/data superuser upsert you@example.com 'a long password'

4. `CONTACT_EMAIL`, `HOST_NAME` and `MAIL_SERVICE` in `.env` appear on the privacy and rules pages.
5. Open `https://<domain>/api/health`. The dashboard is at `https://<domain>/_/`.

In the app: friends > server > your address.

### On Google Cloud

An `e2-micro` in `us-east1`, `us-central1` or `us-west1` with a standard disk of up to 30 GB is in the free tier. Its public address is not: $0.005 an hour, about $3.65 a month. In [Cloud Shell](https://shell.cloud.google.com), with your project picked:

    gcloud services enable compute.googleapis.com
    gcloud compute addresses create proveit --region=us-east1
    gcloud compute firewall-rules create proveit-web --allow=tcp:80,tcp:443,udp:443 --target-tags=proveit
    gcloud compute instances create proveit --zone=us-east1-b --machine-type=e2-micro \
      --image-family=debian-13 --image-project=debian-cloud \
      --boot-disk-size=30GB --boot-disk-type=pd-standard --address=proveit --tags=proveit
    gcloud compute addresses describe proveit --region=us-east1 --format='value(address)'

The last line prints the address for the DNS record. If the DNS is at Cloudflare, set the record to *DNS only*. Then `gcloud compute ssh proveit --zone=us-east1-b` and:

    sudo apt-get update && sudo apt-get install -y docker.io docker-cli docker-compose docker-buildx ca-certificates git nano

Go on with step 3 above, with `sudo` before `docker`. Google blocks outgoing port 25, so use 587 for email.

**Update:** read PocketBase's `CHANGELOG.md` first, because it is not at 1.0 yet. Change the version and checksums in `Dockerfile`, run the tests, then `git pull && docker compose up -d --build`.

**Reports** arrive by email and in the dashboard under `reports`. Pick an `action` there and save: `remove video` deletes the share, `suspend person` signs them out for good. Answer within 24 hours: the App Store requires it.

**Voice chat** goes straight between phones. Without the relay (coturn) that only works on the same network, and with it anywhere. It only runs with `COMPOSE_PROFILES=voice`, `TURN_IP` and `TURN_SECRET` in `.env`, and these ports open: 3478 TCP and UDP, and 49160 to 49659 UDP. On Google Cloud:

    gcloud compute firewall-rules create proveit-voice --allow=tcp:3478,udp:3478,udp:49160-49659 --target-tags=proveit

It passes sound on without storing it, refuses addresses inside the host's network, and is too slow to be useful as a free proxy.

**What R2 costs for a hundred active people.** If each shares one 34 second video a day, that is about 20 GB more every month. When everybody has filled their 500 MB it stops at 50 GB. The first 10 GB are free, then it is $0.015 per GB a month ($0.0185 for newer subscriptions, checked December 2026): **between $0.15 and $0.75 a month**. Watching costs nothing, because R2 does not charge for traffic, and the number of requests stays far inside the free allowance.

`PROVEIT_BLOCKED_WORDS` is the filter for usernames, group names and shared tags. The App Store requires one, so add to it as reports come in.

## Back up and restore

PocketBase writes a zip of the database to the backup bucket every night at 03:17 and keeps 14. To restore on an empty server, steps 1 to 3 above and then:

    # Download the newest zip from the backup bucket, in Cloudflare's dashboard or with any S3 tool.
    docker compose stop proveit
    docker compose run --rm --entrypoint sh -v "$PWD/backup.zip:/backup.zip" proveit \
      -c 'rm -rf /data/* && unzip -q /backup.zip -d /data'
    docker compose start proveit

`test/sync.test.mjs` does this on every test run.

## Limits

| in `.env` | default | |
|---|---|---|
| `PROVEIT_MAX_VIDEO_MB` | 25 | one video. 34 seconds are about 6 MB. |
| `PROVEIT_MAX_TOTAL_MB` | 500 | everything one person shares and backs up. About 110 hours of work. |
| `PROVEIT_LINK_MINUTES` | 5 | how long a link to a video works |

## For other apps

Everything is JSON over HTTPS. Send the token as `Authorization`. Errors have a short `message`.

### Sign in

1. `POST /api/collections/users/request-otp` `{email}` gives `{otpId}` and sends 8 digits by email. An unknown address gets an account.
2. `POST /api/collections/users/auth-with-otp` `{otpId, password: "12345678"}` gives `{token, record: {id}}`.
3. `POST /api/collections/users/auth-refresh` gives a new token. One lasts 90 days.

A code works once, for 10 minutes and 5 tries. One address gets 5 codes an hour.

### Sync

The collection `records` holds sessions and tags. Only their owner can read or write them.

| field | |
|---|---|
| `id` | 15 characters of `a-z0-9`, random, made by the device |
| `owner` | your user id |
| `kind` | `session` or `tag` |
| `body` | the record, below |
| `changedAt` | the device's clock in milliseconds. For information, never for deciding. |
| `deleted` | true for a deleted record. Rows are never removed. |
| `updated` | set by the server when it receives a change |

A tag: `{id, name, createdAt}`. A session: `{id, tagID?, plan: {mode, workMinutes, breakMinutes}, startedAt, day, pauses: [{from, to?}], endedAt?, lastSeenAt}`. Moments are milliseconds since 1970, `mode` is `stopwatch`, `timer` or `pomodoro`, `day` is the local day it started, such as `2026-12-21`. Time is always worked out from the moments: end minus start minus pauses, and for a pomodoro only the work blocks count. Keep fields you do not know.

The rules:

1. **Send first.** `PATCH /api/collections/records/records/<id>` for every record changed since it was last sent, or `POST` to `/api/collections/records/records` if that says 404. Send a session once it has ended.
2. **Then fetch.** `GET` the same collection with `sort=updated,id` and `filter=updated>='<cursor minus one minute>'`, page by page. The cursor is the largest `updated` seen. It is the server's time, so a wrong clock does no harm, and the minute of overlap catches records that two devices sent at once.
3. **The last change to reach the server wins.** Take what you fetch, except for a record with a change you have not sent yet.
4. **Deletes are changes.** Set `deleted`.
5. If two tags have the same name in any case, keep the one with the smallest `(createdAt, id)`, move sessions over, and delete the other.
6. With a new account or server, send everything and start with no cursor.

### People

All under `/api/proveit`, all for signed-in people. Friends and groups exist on one server only.

| | |
|---|---|
| `GET /me`, `POST /me` | profile; `{username?, showsWorking?, refusesNudges?, newCode?}` |
| `GET /export`, `DELETE /me` | all my data; delete the account and everything it shared |
| `GET /feed` | friends, requests, groups, who is working, sessions shared with me and by me, new nudges and kudos |
| `POST /seen` `{ids}` | nudges and kudos that were shown |
| `POST /friends` `{code}` | ask somebody. `POST /friends/<user>/accept`, `DELETE /friends/<user>` |
| `POST /blocks` `{user}` | `DELETE /blocks/<user>` |
| `POST /groups` `{name}` | `POST /groups/join` `{code}`, `PATCH /groups/<id>` `{name?, owner?}`, `DELETE /groups/<id>`, `DELETE /groups/<id>/members/<user>` |
| `POST /groups/<id>/room` `{mode, work, rest}` | study together: opens a room (`stopwatch`, `timer` or `pomodoro`, minutes), or sits down in the one there is. `PATCH` with the same fields changes it until it starts. |
| `GET /groups/<id>/room` | `{room}` or `{room: null}`. Ask every 2 seconds while waiting: after 20 seconds of silence your seat is empty. `startsIn` is in milliseconds. In a timer that has begun, `left` is the seconds left. In a pomodoro that has begun, `startsIn` is the next block of work, and in a stopwatch it is 0. |
| `POST /groups/<id>/room/start` | anybody in the room, once. Everybody starts 5 seconds later. `DELETE /groups/<id>/room` leaves: call it when the session ends too, because a room is over when everybody left. |
| `POST /groups/<id>/room/voice` `{call, muted, notes, relay}` | voice chat, see below. `DELETE` turns it off. |
| `POST /shares` | `{session, friends, groups, tag, length, startedAt, day, videoBytes, stillBytes}`. Gives links to `PUT` the two files to, with the given headers. Then `POST /shares/<id>/ready`. Sent again, it changes who sees it. With `backup: true` it is kept as a backup too. Without `friends` and `groups` it is only that, and who sees it stays as it was. 507 means that the space is full. |
| `GET /backups` | `{saved: [{id, session}], refused: [session]}`. Refused ones were taken down after a report. Fetch a backup with `GET /shares/<id>/links`. |
| `DELETE /backups` | deletes up to 50 and gives `{left}`: repeat until 0. What is also shared stays shared. |
| `GET /shares/<id>/links` | links to the video and still, checked and signed anew each time |
| `DELETE /shares/<id>` | unshare: the files are deleted, unless they are a backup too |
| `POST`, `DELETE /shares/<id>/kudos` | |
| `POST /nudges` `{to}` | one per friend in 24 hours |
| `PUT /presence` `{running, paused, left?, tag}` | at the start, a pause, and on return. `DELETE` at the end. Expires by itself: when the timer ends (`left` seconds), after 4 hours, or after 1 hour paused. |
| `POST /reports` `{user or share, reason}` | |

A video is a session's own: H.264, 540 pixels wide, at 30 frames per second, one frame for every 5 seconds.

**Who sees a shared session:** its owner (a backup: nobody else); a friend it was shared with, while they are friends; a member of a group it was shared with, while both are members. Never somebody who blocked the owner or was blocked by them. This is asked anew for every link, so ending any of it stops new links at once, and links already given out stop within minutes.

### Voice chat

Sound goes from phone to phone with WebRTC, encrypted between them, also through the relay. Everybody connects to everybody, six at most. The server only passes notes, and there is no socket: whoever has voice on asks `POST /groups/<id>/room/voice` every 3 seconds, or every second while connecting. After 20 seconds of silence they are out.

- `call` is a random word, new each time somebody turns voice on. `muted` is shown to the others.
- `notes` maps a user id to the note for them, all of them each time. Left out, the old ones stay.
- The answer has `people: [{id, username, call, muted, note}]`, where `note` is theirs for you, or null.
- With `relay: true` it also has `relay: {urls, username, password}` for 12 hours, or null if this server has none.
- 404 means that you left the room or that it is over: hang up.

A note is text with JSON: `{"id", "call", "offer", "sdp", "candidates": [{"sdp", "mid", "line"}]}`. For each pair, the one whose user id sorts first makes the offer, with a random `id` and in `call` the other's `call`. The other answers with the same `id`. Candidates are added to the note as they are found, and are never taken out. A connection that has been down for 20 seconds is thrown away and offered again with a new `id`. `ios/ProveitCore/Sources/ProveitCore/Switchboard.swift` does this.

## Test

    POCKETBASE=/path/to/pocketbase test/run

Needs Node 22 and Docker. It uses its own servers and storage and leaves nothing behind. `node test/swift.mjs` runs the iPhone app's sync code against a real server. `node test/kotlin.mjs` does that for the other apps.
