// Who may see what, in one place. Every route in main.pb.js uses these.
// PocketBase runs each handler on its own, so handlers load this file themselves.
const s3 = require(`${__hooks}/lib/s3.js`)

const number = (name, fallback) => { const n = parseFloat($os.getenv(name)); return n > 0 ? n : fallback }
const limits = {
  videoBytes: number("PROVEIT_MAX_VIDEO_MB", 25) * 1e6,
  stillBytes: 1e6,
  totalBytes: number("PROVEIT_MAX_TOTAL_MB", 500) * 1e6,
  linkSeconds: number("PROVEIT_LINK_MINUTES", 5) * 60,
  uploadSeconds: 3600,
  friends: 500, groups: 50, members: 100,
}

const one = (app, collection, filter, params) => {
  try { return app.findFirstRecordByFilter(collection, filter, params) } catch (_) { return null }
}
const many = (app, collection, filter, params, sort = "", limit = 0) => app.findRecordsByFilter(collection, filter, sort, limit, 0, params)
const byId = (app, collection, id) => { try { return app.findRecordById(collection, id) } catch (_) { return null } }

/** The signed-in person. Tokens outlive a suspension, so check again. */
function me(e) {
  if (!e.auth || e.auth.collection().name !== "users" || e.auth.getBool("suspended")) throw new UnauthorizedError("sign in")
  return e.auth
}
function named(e) {
  const user = me(e)
  if (!user.getString("username")) throw new BadRequestError("pick a username first")
  return user
}

const body = (e) => e.requestInfo().body || {}
const str = (v, max) => (typeof v === "string" ? v.replace(/\s+/g, " ").trim().slice(0, max) : "")

const friendship = (app, a, b) => one(app, "friendships", "(from = {:a} && to = {:b}) || (from = {:b} && to = {:a})", { a, b })
const areFriends = (app, a, b) => { const f = friendship(app, a, b); return !!f && f.getBool("accepted") }
const blocked = (app, a, b) => !!one(app, "blocks", "(by = {:a} && who = {:b}) || (by = {:b} && who = {:a})", { a, b })
const isMember = (app, group, user) => !!one(app, "members", "group = {:group} && user = {:user}", { group, user })

/** The rule for every shared session. Asked again each time a link is handed out. */
function canSee(app, user, share) {
  const owner = share.getString("owner")
  if (owner === user) return true
  if (!share.getBool("ready") || share.getBool("hidden")) return false
  const person = byId(app, "users", owner)
  if (!person || person.getBool("suspended") || blocked(app, user, owner)) return false
  if (share.getStringSlice("friends").includes(user) && areFriends(app, user, owner)) return true
  // In a group both must still be members.
  return share.getStringSlice("groups").some((g) => isMember(app, g, user) && isMember(app, g, owner))
}

function visibleShare(app, user, id) {
  const share = byId(app, "shares", id)
  // The same answer whether it does not exist or is not theirs to see.
  if (!share || !canSee(app, user, share)) throw new NotFoundError("not found")
  return share
}
function ownShare(app, user, id) {
  const share = byId(app, "shares", id)
  if (!share || share.getString("owner") !== user) throw new NotFoundError("not found")
  return share
}

const person = (user) => ({ id: user.id, username: user.getString("username") })

function code(app, collection) {
  for (;;) {
    // No letters that look like others.
    const c = $security.randomStringWithAlphabet(8, "abcdefghjkmnpqrstuvwxyz23456789")
    if (!one(app, collection, "code = {:c}", { c })) return c
  }
}

/** The host's own list of insults and worse, in PROVEIT_BLOCKED_WORDS. */
function isBad(text) {
  const words = ($os.getenv("PROVEIT_BLOCKED_WORDS") || "").toLowerCase().split(/[\s,]+/).filter(Boolean)
  const flat = text.toLowerCase().replace(/[^a-z0-9]/g, "")
  return words.some((w) => flat.includes(w))
}

function cleanName(text) {
  if (isBad(text)) throw new BadRequestError("pick another name")
  return text
}

/** A tag is private until it is shown to others. Then a bad one is left out. */
const cleanTag = (text) => isBad(text) ? "" : text

function usedBytes(app, owner) {
  return many(app, "shares", "owner = {:owner}", { owner }).reduce((n, s) => n + s.getInt("videoBytes") + s.getInt("stillBytes"), 0)
}

const hasAudience = (share) => share.getStringSlice("friends").length + share.getStringSlice("groups").length > 0

function makePrivate(app, share) {
  share.set("friends", [])
  share.set("groups", [])
  app.save(share)
  for (const k of many(app, "kudos", "share = {:s}", { s: share.id })) app.delete(k)
}

/** The files go. The row stays, so that a phone with backup on cannot send the video again. */
function takeDown(app, share) {
  share.set("hidden", true)
  share.set("ready", true)
  share.set("backup", false)
  share.set("videoBytes", 0)
  share.set("stillBytes", 0)
  makePrivate(app, share)
  dropFiles(app, share.getString("key"))
}

/** Deletes a share's files now, and later if storage does not answer. */
function dropFiles(app, folder) {
  for (const name of ["video.mp4", "still.jpg"]) {
    const key = `${folder}/${name}`
    let gone = false
    try { gone = s3.remove(key) } catch (_) {}
    if (!gone) {
      const t = new Record(app.findCollectionByNameOrId("trash"))
      t.set("key", key)
      app.save(t)
    }
  }
}

function unfriend(app, a, b) {
  const f = friendship(app, a, b)
  if (f) app.delete(f)
  // So that becoming friends again does not bring back old shares.
  for (const [owner, other] of [[a, b], [b, a]]) {
    for (const s of many(app, "shares", "owner = {:owner} && friends ~ {:other}", { owner, other })) {
      s.set("friends-", other)
      app.save(s)
    }
  }
}

function leave(app, group, user) {
  const m = one(app, "members", "group = {:group} && user = {:user}", { group, user })
  if (m) app.delete(m)
  for (const s of many(app, "seats", "user = {:user} && room.group = {:group}", { user, group })) app.delete(s)
  // The same for groups: what they shared goes with them.
  for (const s of many(app, "shares", "owner = {:user} && groups ~ {:group}", { user, group })) {
    s.set("groups-", group)
    app.save(s)
  }
}

// ---- studying together ----

const waitSeconds = 20 // without a word from a phone, its owner has left the waiting room
const countdown = 5000 // long enough for every phone to hear of it

/** When a room is over at the latest: the end of the timer. The others take newcomers for 4 hours. */
const roomEnds = (r) => r.getInt("startsAt") + (r.getString("mode") === "timer" ? r.getInt("work") * 60e3 : 4 * 3600e3)

/** The group's room, or null. One that is over or that everybody left is deleted here,
    but not while somebody still talks in it: a pause makes a session end later than its room. */
function room(app, group, now) {
  const r = one(app, "rooms", "group = {:group}", { group })
  if (!r) return null
  const started = r.getInt("startsAt") > 0
  if (seats(app, r, now).length > 0 && (!started || now < roomEnds(r))) return r
  if (!talking(app, r, now).length) app.delete(r)
  return null
}

const voices = 6 // everybody is connected to everybody else, which gets heavy for a phone
/** The seats with voice on. */
function talking(app, r, now) {
  return many(app, "seats", "room = {:r} && call != ''", { r: r.id }, "created").filter((s) => now - s.getInt("heard") < waitSeconds * 1000)
}

/** One request does it all: I am here, my notes for the others, and theirs for me. */
function voice(app, me, group, b, now) {
  const r = isMember(app, group, me) && one(app, "rooms", "group = {:group}", { group })
  const seat = r && one(app, "seats", "room = {:r} && user = {:u}", { r: r.id, u: me })
  if (!seat) throw new NotFoundError("not found")
  const call = str(b.call, 40)
  if (!call) throw new BadRequestError("call is missing")
  const others = talking(app, r, now).filter((s) => s.getString("user") !== me)
  // Only for somebody new, or a full call would throw people out.
  if (seat.getString("call") !== call) {
    if (others.length >= voices) throw new BadRequestError("voice is full")
    seat.set("notes", {})
  }
  seat.set("call", call)
  seat.set("muted", b.muted === true)
  seat.set("heard", now)
  if (b.notes && typeof b.notes === "object") {
    const notes = {}
    for (const s of others) {
      const u = s.getString("user"), note = b.notes[u]
      if (typeof note === "string" && note.length <= 60000) notes[u] = note
    }
    seat.set("notes", notes)
  }
  app.save(seat)
  return {
    people: others.filter((s) => !blocked(app, me, s.getString("user"))).map((s) => {
      const notes = JSON.parse(s.getString("notes") || "{}") || {}
      return { ...person(byId(app, "users", s.getString("user"))), call: s.getString("call"), muted: s.getBool("muted"), note: notes[me] || null }
    }),
  }
}

function seats(app, r, now) {
  const started = r.getInt("startsAt") > 0
  return many(app, "seats", "room = {:r}", { r: r.id }, "created").filter((s) => started || now - s.getInt("seen") < waitSeconds * 1000)
}

/** What kind of session it is, as asked for. */
function setMode(r, b) {
  const minutes = (n) => Math.min(Math.max(Math.floor(n) || 0, 1), 999)
  if (!["stopwatch", "timer", "pomodoro"].includes(b.mode)) throw new BadRequestError("stopwatch, timer or pomodoro")
  r.set("mode", b.mode)
  r.set("work", b.mode === "stopwatch" ? 0 : minutes(b.work))
  r.set("rest", b.mode === "pomodoro" ? minutes(b.rest) : 0)
}

/** Sits down, or says that one is still there. */
function sit(app, r, user, now) {
  const s = one(app, "seats", "room = {:r} && user = {:u}", { r: r.id, u: user }) || new Record(app.findCollectionByNameOrId("seats"))
  s.set("room", r.id)
  s.set("user", user)
  s.set("seen", now)
  app.save(s)
}

/** What a phone needs to know. All times are relative, so a wrong clock does no harm. */
function describeRoom(app, r, me, now) {
  const start = r.getInt("startsAt"), work = r.getInt("work"), rest = r.getInt("rest"), mode = r.getString("mode")
  let startsIn = null, left = null
  if (start) {
    startsIn = start - now
    if (startsIn < 0) {
      if (mode === "stopwatch") startsIn = 0 // nothing to wait for
      else if (mode === "timer") left = Math.ceil((roomEnds(r) - now) / 1000) // somebody late gets what is left
      else { // and in a pomodoro waits for the next block of work
        const cycle = (work + rest) * 60e3
        startsIn = cycle - ((now - start) % cycle)
      }
    }
  }
  const people = seats(app, r, now).map((s) => s.getString("user")), voice = {}
  for (const s of talking(app, r, now)) if (!blocked(app, me, s.getString("user"))) voice[s.getString("user")] = s.getBool("muted") ? "muted" : "on"
  return {
    id: r.id, mode, work, rest, started: start > 0 && start <= now, startsIn, left, here: people.includes(me), voice,
    people: people.filter((id) => id === me || !blocked(app, me, id)).map((id) => person(byId(app, "users", id))),
  }
}

module.exports = {
  countdown, room, setMode, sit, describeRoom, voice,
  s3, limits, one, many, byId, me, named, body, str, friendship, areFriends, blocked, isMember, canSee,
  visibleShare, ownShare, person, code, cleanName, cleanTag, usedBytes, hasAudience, makePrivate, takeDown, dropFiles, unfriend, leave,
}
