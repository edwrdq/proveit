/// <reference path="../pb_data/types.d.ts" />
// The routes and events proveit adds to PocketBase. Described in README.md.

// ---- settings, from the environment, on every start ----

onBootstrap((e) => {
  e.next()
  const env = (n) => $os.getenv(n), s = $app.settings()
  s.meta.appName = "proveit"
  s.meta.appURL = env("PROVEIT_URL") || "http://127.0.0.1:8090"
  s.meta.senderName = "proveit"
  s.meta.senderAddress = env("SMTP_FROM") || "proveit@example.com"
  s.meta.hideControls = true // the collections come from pb_migrations, not from clicking
  if (env("SMTP_HOST")) {
    s.smtp.enabled = true
    s.smtp.host = env("SMTP_HOST")
    s.smtp.port = parseInt(env("SMTP_PORT") || "587")
    s.smtp.username = env("SMTP_USERNAME")
    s.smtp.password = env("SMTP_PASSWORD")
    s.smtp.tls = env("SMTP_PORT") === "465"
  }
  if (env("S3_ENDPOINT")) {
    for (const [where, bucket] of [[s.s3, env("S3_BUCKET")], [s.backups.s3, env("S3_BACKUP_BUCKET") || env("S3_BUCKET")]]) {
      where.enabled = true
      where.endpoint = env("S3_ENDPOINT")
      where.region = env("S3_REGION") || "auto"
      where.accessKey = env("S3_ACCESS_KEY")
      where.secret = env("S3_SECRET_KEY")
      where.bucket = bucket
      where.forcePathStyle = true
    }
    s.backups.cron = env("BACKUP_CRON") || "17 3 * * *"
    s.backups.cronMaxKeep = parseInt(env("BACKUP_KEEP") || "14")
  }
  // Caddy is the only way in, and tells us who is asking.
  if (env("PROVEIT_BEHIND_PROXY")) s.trustedProxy.headers = ["X-Forwarded-For"]
  s.rateLimits.enabled = true
  const tries = parseInt(env("PROVEIT_SIGNIN_TRIES") || "10")
  s.rateLimits.rules = [
    { label: "users:requestOTP", audience: "", duration: 600, maxRequests: tries },
    { label: "users:authWithOTP", audience: "", duration: 600, maxRequests: tries },
    { label: "/api/proveit/friends", audience: "", duration: 60, maxRequests: 30 }, // no guessing codes
    { label: "/api/proveit/groups/join", audience: "", duration: 60, maxRequests: 30 },
    { label: "/api/", audience: "", duration: 60, maxRequests: 600 },
  ]
  $app.save(s)
})

// ---- signing in with a code by email ----

// Signing up and in are the same: a new address gets an account. Until a code has
// been used it is an empty one, and it is removed after a day.
onRecordRequestOTPRequest((e) => {
  const email = String(e.requestInfo().body.email || "").trim().toLowerCase()
  if (!e.record) {
    const user = new Record(e.collection)
    user.setEmail(email)
    user.setRandomPassword()
    e.app.save(user) // refuses what is not an email address
    e.record = user
  }
  // At most 5 codes an hour to one address, whoever asks.
  const key = "codes:" + e.record.id, now = Date.now()
  const sent = (e.app.store().get(key) || []).filter((t) => now - t < 3600e3)
  if (sent.length >= 5) throw new TooManyRequestsError("too many codes, try again in an hour")
  e.app.store().set(key, sent.concat([now]))
  return e.next()
}, "users")

// A code is 8 digits. After 5 wrong tries it is worthless, from any address.
onRecordAuthWithOTPRequest((e) => {
  const key = "tries:" + e.otp.id
  const tries = (e.app.store().get(key) || 0) + 1
  e.app.store().set(key, tries)
  if (tries > 5) {
    e.app.delete(e.otp)
    throw new BadRequestError("too many tries, ask for a new code")
  }
  return e.next()
}, "users")

onRecordCreate((e) => {
  const p = require(`${__hooks}/lib/proveit.js`)
  if (!e.record.getString("code")) e.record.set("code", p.code(e.app, "users"))
  return e.next()
}, "users")

// ---- me ----

routerAdd("GET", "/api/proveit/me", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e)
  return e.json(200, {
    ...p.person(me), email: me.email(), code: me.getString("code"),
    showsWorking: me.getBool("showsWorking"), refusesNudges: me.getBool("refusesNudges"),
    usedBytes: p.usedBytes(e.app, me.id), totalBytes: p.limits.totalBytes, videoBytes: p.limits.videoBytes,
    blocked: p.many(e.app, "blocks", "by = {:id}", { id: me.id }).map((b) => p.byId(e.app, "users", b.getString("who"))).filter(Boolean).map(p.person),
  })
})

routerAdd("POST", "/api/proveit/me", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e), b = p.body(e)
  if (b.username !== undefined) {
    const name = p.cleanName(p.str(b.username, 40).toLowerCase())
    if (!/^[a-z0-9_]{3,20}$/.test(name)) throw new BadRequestError("3 to 20 letters, digits or _")
    const other = p.one(e.app, "users", "username = {:name}", { name })
    if (other && other.id !== me.id) throw new BadRequestError("taken")
    me.set("username", name)
  }
  if (typeof b.showsWorking === "boolean") me.set("showsWorking", b.showsWorking)
  if (typeof b.refusesNudges === "boolean") me.set("refusesNudges", b.refusesNudges)
  if (b.newCode === true) me.set("code", p.code(e.app, "users"))
  e.app.save(me)
  if (!me.getBool("showsWorking")) {
    const now = p.one(e.app, "presence", "user = {:id}", { id: me.id })
    if (now) e.app.delete(now)
  }
  return e.json(200, { ...p.person(me), code: me.getString("code") })
})

routerAdd("DELETE", "/api/proveit/me", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e)
  e.app.runInTransaction((tx) => {
    // Groups go with their owner, unless there is somebody to take over.
    for (const g of p.many(tx, "groups", "owner = {:id}", { id: me.id })) {
      const next = p.many(tx, "members", "group = {:g} && user != {:id}", { g: g.id, id: me.id }, "created", 1)[0]
      if (!next) continue
      g.set("owner", next.getString("user"))
      tx.save(g)
    }
    tx.delete(tx.findRecordById("users", me.id)) // everything else cascades
  })
  return e.noContent(204)
})

routerAdd("GET", "/api/proveit/export", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e), id = me.id
  const plain = (r) => JSON.parse(JSON.stringify(r))
  const list = (c, f) => p.many(e.app, c, f, { id }).map(plain)
  return e.json(200, {
    me: { ...p.person(me), email: me.email(), showsWorking: me.getBool("showsWorking"), refusesNudges: me.getBool("refusesNudges") },
    records: list("records", "owner = {:id}"), shares: list("shares", "owner = {:id}"),
    friendships: list("friendships", "from = {:id} || to = {:id}"), groups: list("members", "user = {:id}"),
    kudosGiven: list("kudos", "from = {:id}"), nudgesSent: list("nudges", "from = {:id}"),
    blocks: list("blocks", "by = {:id}"), reports: list("reports", "by = {:id}"),
  })
})

// ---- everything the friends pages show, in one answer ----

routerAdd("GET", "/api/proveit/feed", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e), app = e.app, now = Date.now()
  const cache = {}
  const who = (id) => cache[id] || (cache[id] = p.byId(app, "users", id))
  const fine = (id) => { const u = who(id); return u && !u.getBool("suspended") && !p.blocked(app, me.id, id) }

  const friends = [], asking = [], asked = []
  for (const f of p.many(app, "friendships", "from = {:id} || to = {:id}", { id: me.id }, "created")) {
    const mine = f.getString("from") === me.id, other = f.getString(mine ? "to" : "from")
    if (!fine(other)) continue
    ;(f.getBool("accepted") ? friends : mine ? asked : asking).push(p.person(who(other)))
  }

  const groups = p.many(app, "members", "user = {:id}", { id: me.id }, "created").map((m) => {
    const g = p.byId(app, "groups", m.getString("group")), room = p.room(app, g.id, now)
    return {
      room: room && p.describeRoom(app, room, me.id, now),
      id: g.id, name: g.getString("name"), owner: g.getString("owner"), code: g.getString("code"),
      members: p.many(app, "members", "group = {:g}", { g: g.id }, "created").map((x) => x.getString("user"))
        .filter((id) => id === me.id || fine(id)).map((id) => p.person(who(id))),
    }
  })

  const share = (s) => {
    const kudos = p.many(app, "kudos", "share = {:s}", { s: s.id })
    return {
      id: s.id, by: p.person(who(s.getString("owner"))), session: s.getString("owner") === me.id ? s.getString("session") : null,
      startedAt: s.getInt("startedAt"), day: s.getString("day"), length: s.getInt("length"), tag: s.getString("tag"),
      ready: s.getBool("ready"), hidden: s.getBool("hidden"), kudos: kudos.length, gaveKudos: kudos.some((k) => k.getString("from") === me.id),
      friends: s.getString("owner") === me.id ? s.getStringSlice("friends") : [],
      groups: s.getStringSlice("groups").filter((g) => groups.some((x) => x.id === g)),
    }
  }
  const owners = {}
  for (const f of friends) owners[f.id] = true
  for (const g of groups) for (const m of g.members) owners[m.id] = true
  delete owners[me.id]
  const shares = []
  for (const owner of Object.keys(owners)) {
    for (const s of p.many(app, "shares", "owner = {:owner} && ready = true", { owner }, "-startedAt", 30)) if (p.canSee(app, me.id, s)) shares.push(share(s))
  }
  shares.sort((a, b) => b.startedAt - a.startedAt)

  // Only friends see that somebody is working, and only if that person wants it.
  const working = []
  for (const f of friends) {
    const w = p.one(app, "presence", "user = {:u} && expires > {:now}", { u: f.id, now })
    if (!w || !who(f.id).getBool("showsWorking")) continue
    const paused = w.getInt("pausedAt")
    working.push({ by: f, tag: w.getString("tag"), paused: paused >= 0, running: paused >= 0 ? paused : Math.floor((now - w.getInt("zero")) / 1000) })
  }

  const news = (collection, filter, more) => p.many(app, collection, `seen = false && ${filter}`, { id: me.id }, "created", 50)
    .filter((n) => fine(n.getString("from"))).map((n) => ({ id: n.id, from: p.person(who(n.getString("from"))), ...more(n) }))
  return e.json(200, {
    friends, asking, asked, groups, working, shares: shares.slice(0, 100),
    mine: p.many(app, "shares", "owner = {:id} && hidden = false", { id: me.id }, "-startedAt")
      .filter((s) => !s.getBool("backup") || p.hasAudience(s)).slice(0, 200).map(share),
    nudges: news("nudges", "to = {:id}", () => ({})),
    kudos: news("kudos", "share.owner = {:id}", (n) => ({ share: n.getString("share") })),
  })
})

/** The app has shown these nudges and kudos. */
routerAdd("POST", "/api/proveit/seen", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e)
  for (const id of [].concat(p.body(e).ids || []).slice(0, 100)) {
    const nudge = p.byId(e.app, "nudges", String(id)), kudo = nudge ? null : p.byId(e.app, "kudos", String(id))
    const mine = nudge ? nudge.getString("to") === me.id : kudo && p.byId(e.app, "shares", kudo.getString("share")).getString("owner") === me.id
    if (!mine) continue
    const r = nudge || kudo
    r.set("seen", true)
    e.app.save(r)
  }
  return e.noContent(204)
})

// ---- friends ----

routerAdd("POST", "/api/proveit/friends", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.named(e), code = p.str(p.body(e).code, 20).toLowerCase()
  const other = code && p.one(e.app, "users", "code = {:code}", { code })
  if (!other || other.id === me.id || other.getBool("suspended")) throw new NotFoundError("no such code")
  // Somebody who was blocked is not told.
  if (p.blocked(e.app, me.id, other.id)) return e.json(200, { state: "asked" })
  const f = p.friendship(e.app, me.id, other.id)
  if (f && !f.getBool("accepted") && f.getString("to") === me.id) { // both asked: that is a yes
    f.set("accepted", true)
    e.app.save(f)
  } else if (!f) {
    if (p.many(e.app, "friendships", "from = {:id} || to = {:id}", { id: me.id }).length >= p.limits.friends) throw new BadRequestError("too many friends")
    const n = new Record(e.app.findCollectionByNameOrId("friendships"))
    n.set("from", me.id)
    n.set("to", other.id)
    e.app.save(n)
    return e.json(200, { state: "asked" })
  }
  return e.json(200, { state: f.getBool("accepted") ? "friends" : "asked" })
})

routerAdd("POST", "/api/proveit/friends/{id}/accept", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.named(e)
  const f = p.friendship(e.app, me.id, e.request.pathValue("id"))
  if (!f || f.getString("to") !== me.id) throw new NotFoundError("not found") // cannot accept for the other one
  f.set("accepted", true)
  e.app.save(f)
  return e.noContent(204)
})

routerAdd("DELETE", "/api/proveit/friends/{id}", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e), id = e.request.pathValue("id")
  e.app.runInTransaction((tx) => p.unfriend(tx, me.id, id))
  return e.noContent(204)
})

routerAdd("POST", "/api/proveit/blocks", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e), other = p.byId(e.app, "users", p.str(p.body(e).user, 15))
  if (!other || other.id === me.id) throw new NotFoundError("not found")
  e.app.runInTransaction((tx) => {
    p.unfriend(tx, me.id, other.id)
    if (p.one(tx, "blocks", "by = {:a} && who = {:b}", { a: me.id, b: other.id })) return
    const b = new Record(tx.findCollectionByNameOrId("blocks"))
    b.set("by", me.id)
    b.set("who", other.id)
    tx.save(b)
  })
  return e.noContent(204)
})

routerAdd("DELETE", "/api/proveit/blocks/{id}", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e)
  const b = p.one(e.app, "blocks", "by = {:a} && who = {:b}", { a: me.id, b: e.request.pathValue("id") })
  if (b) e.app.delete(b)
  return e.noContent(204)
})

// ---- groups ----

routerAdd("POST", "/api/proveit/groups", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.named(e), name = p.cleanName(p.str(p.body(e).name, 40))
  if (!name) throw new BadRequestError("a group needs a name")
  if (p.many(e.app, "members", "user = {:id}", { id: me.id }).length >= p.limits.groups) throw new BadRequestError("too many groups")
  let id
  e.app.runInTransaction((tx) => {
    const g = new Record(tx.findCollectionByNameOrId("groups"))
    g.set("name", name)
    g.set("owner", me.id)
    g.set("code", p.code(tx, "groups"))
    tx.save(g)
    const m = new Record(tx.findCollectionByNameOrId("members"))
    m.set("group", g.id)
    m.set("user", me.id)
    tx.save(m)
    id = g.id
  })
  return e.json(200, { id })
})

routerAdd("POST", "/api/proveit/groups/join", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.named(e), code = p.str(p.body(e).code, 20).toLowerCase()
  const g = code && p.one(e.app, "groups", "code = {:code}", { code })
  // A person the owner has blocked cannot walk back in with an old code.
  if (!g || p.blocked(e.app, me.id, g.getString("owner"))) throw new NotFoundError("no such code")
  if (!p.isMember(e.app, g.id, me.id)) {
    if (p.many(e.app, "members", "group = {:g}", { g: g.id }).length >= p.limits.members) throw new BadRequestError("the group is full")
    if (p.many(e.app, "members", "user = {:id}", { id: me.id }).length >= p.limits.groups) throw new BadRequestError("too many groups")
    const m = new Record(e.app.findCollectionByNameOrId("members"))
    m.set("group", g.id)
    m.set("user", me.id)
    e.app.save(m)
  }
  return e.json(200, { id: g.id, name: g.getString("name") })
})

routerAdd("PATCH", "/api/proveit/groups/{id}", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e), b = p.body(e), g = p.byId(e.app, "groups", e.request.pathValue("id"))
  if (!g || g.getString("owner") !== me.id) throw new NotFoundError("not found")
  if (b.name !== undefined) {
    const name = p.cleanName(p.str(b.name, 40))
    if (!name) throw new BadRequestError("a group needs a name")
    g.set("name", name)
  }
  if (b.owner !== undefined) {
    if (!p.isMember(e.app, g.id, String(b.owner))) throw new BadRequestError("not in the group")
    g.set("owner", String(b.owner))
  }
  e.app.save(g)
  return e.noContent(204)
})

routerAdd("DELETE", "/api/proveit/groups/{id}", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e), g = p.byId(e.app, "groups", e.request.pathValue("id"))
  if (!g || g.getString("owner") !== me.id) throw new NotFoundError("not found")
  e.app.delete(g)
  return e.noContent(204)
})

/** Leaving, or the owner removing somebody. */
routerAdd("DELETE", "/api/proveit/groups/{id}/members/{user}", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e), user = e.request.pathValue("user")
  const g = p.byId(e.app, "groups", e.request.pathValue("id"))
  if (!g || !p.isMember(e.app, g.id, me.id) || (user !== me.id && g.getString("owner") !== me.id)) throw new NotFoundError("not found")
  if (user === g.getString("owner")) throw new BadRequestError("hand the group over or delete it")
  e.app.runInTransaction((tx) => {
    p.leave(tx, g.id, user)
    if (user !== me.id) { // the person removed knows the old code
      const fresh = p.byId(tx, "groups", g.id)
      fresh.set("code", p.code(tx, "groups"))
      tx.save(fresh)
    }
  })
  return e.noContent(204)
})

// ---- studying together ----

/** Opens a room for the group and sits down in it. If there is one already, joins that. */
routerAdd("POST", "/api/proveit/groups/{id}/room", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.named(e), b = p.body(e), group = e.request.pathValue("id"), now = Date.now()
  if (!p.isMember(e.app, group, me.id)) throw new NotFoundError("not found")
  let answer
  e.app.runInTransaction((tx) => {
    let r = p.room(tx, group, now)
    if (!r) {
      const old = p.one(tx, "rooms", "group = {:group}", { group }) // over, but somebody was still talking
      if (old) tx.delete(old)
      r = new Record(tx.findCollectionByNameOrId("rooms"))
      r.set("group", group)
      p.setMode(r, b)
      tx.save(r)
    }
    p.sit(tx, r, me.id, now)
    answer = p.describeRoom(tx, r, me.id, now)
  })
  return e.json(200, answer)
})

/** Asked every 2 seconds while waiting, which also says that one is still there. */
routerAdd("GET", "/api/proveit/groups/{id}/room", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e), group = e.request.pathValue("id"), now = Date.now()
  if (!p.isMember(e.app, group, me.id)) throw new NotFoundError("not found")
  let answer = null
  // In a transaction, so that saving the seat cannot undo a voice note that comes in meanwhile.
  e.app.runInTransaction((tx) => {
    const r = p.room(tx, group, now)
    if (!r) return
    if (p.one(tx, "seats", "room = {:r} && user = {:u}", { r: r.id, u: me.id })) p.sit(tx, r, me.id, now)
    answer = p.describeRoom(tx, r, me.id, now)
  })
  return e.json(200, { room: answer })
})

/** Anybody in the room can change what it will be, until it starts. */
routerAdd("PATCH", "/api/proveit/groups/{id}/room", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.named(e), b = p.body(e), group = e.request.pathValue("id"), now = Date.now()
  let answer
  e.app.runInTransaction((tx) => {
    const r = p.isMember(tx, group, me.id) && p.room(tx, group, now)
    if (!r || !p.describeRoom(tx, r, me.id, now).here) throw new NotFoundError("not found")
    if (r.getInt("startsAt")) throw new BadRequestError("it has started")
    p.setMode(r, b)
    tx.save(r)
    answer = p.describeRoom(tx, r, me.id, now)
  })
  return e.json(200, answer)
})

/** Anybody in the room can start it, once. */
routerAdd("POST", "/api/proveit/groups/{id}/room/start", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.named(e), group = e.request.pathValue("id"), now = Date.now()
  let answer
  e.app.runInTransaction((tx) => {
    const r = p.isMember(tx, group, me.id) && p.room(tx, group, now)
    if (!r || !p.describeRoom(tx, r, me.id, now).here) throw new NotFoundError("not found")
    if (!r.getInt("startsAt")) {
      r.set("startsAt", now + p.countdown)
      tx.save(r)
    }
    answer = p.describeRoom(tx, r, me.id, now)
  })
  return e.json(200, answer)
})

routerAdd("DELETE", "/api/proveit/groups/{id}/room", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e)
  for (const s of p.many(e.app, "seats", "user = {:u} && room.group = {:g}", { u: me.id, g: e.request.pathValue("id") })) e.app.delete(s)
  return e.noContent(204)
})

/** Voice chat, asked every few seconds by whoever has it on. The first time with
    `relay: true`, for the way around networks that do not let phones connect. */
routerAdd("POST", "/api/proveit/groups/{id}/room/voice", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.named(e), b = p.body(e), group = e.request.pathValue("id"), now = Date.now()
  let answer
  e.app.runInTransaction((tx) => { answer = p.voice(tx, me.id, group, b, now) })
  if (b.relay === true) answer.relay = require(`${__hooks}/lib/relay.js`).relay(me.id, $os.getenv("TURN_SECRET"), $os.getenv("DOMAIN"), now)
  return e.json(200, answer)
})

routerAdd("DELETE", "/api/proveit/groups/{id}/room/voice", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e)
  for (const s of p.many(e.app, "seats", "user = {:u} && room.group = {:g}", { u: me.id, g: e.request.pathValue("id") })) {
    s.set("call", "")
    s.set("notes", {})
    e.app.save(s) // the notes are thrown away anyway, so no transaction
  }
  return e.noContent(204)
})

// ---- shared sessions ----

/**
 * Share a session, back it up, or change who sees it. What is left out stays as
 * it is: a backup says nothing about friends, and sharing nothing about the
 * backup. Answers with links to upload to, if the files are not there yet.
 */
routerAdd("POST", "/api/proveit/shares", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), b = p.body(e)
  const sharing = b.friends !== undefined || b.groups !== undefined || b.backup !== true
  const me = sharing ? p.named(e) : p.me(e)
  const session = p.str(b.session, 15)
  if (!/^[a-z0-9]{15}$/.test(session)) throw new BadRequestError("no session")
  const friends = [...new Set([].concat(b.friends || []).map(String))].filter((id) => p.areFriends(e.app, me.id, id))
  const groups = [...new Set([].concat(b.groups || []).map(String))].filter((id) => p.isMember(e.app, id, me.id))
  if (sharing && !friends.length && !groups.length) throw new BadRequestError("pick somebody")

  let share = p.one(e.app, "shares", "owner = {:o} && session = {:session}", { o: me.id, session })
  if (share && share.getBool("hidden")) throw new BadRequestError("this video was taken down")
  if (!share) {
    share = new Record(e.app.findCollectionByNameOrId("shares"))
    share.set("owner", me.id)
    share.set("session", session)
    share.set("key", `shares/${me.id}/${$security.randomString(32)}`)
  }
  if (sharing) {
    share.set("friends", friends)
    share.set("groups", groups)
    share.set("tag", p.cleanTag(p.str(b.tag, 40)))
  }
  if (b.backup === true) share.set("backup", true)
  if (!share.getBool("ready")) {
    const video = Math.floor(b.videoBytes), still = Math.floor(b.stillBytes)
    if (!(video > 0) || video > p.limits.videoBytes) throw new BadRequestError("the video is too large")
    if (!(still > 0) || still > p.limits.stillBytes) throw new BadRequestError("the picture is too large")
    const before = share.getInt("videoBytes") + share.getInt("stillBytes")
    if (p.usedBytes(e.app, me.id) - before + video + still > p.limits.totalBytes) throw new ApiError(507, "your space is full")
    share.set("videoBytes", video)
    share.set("stillBytes", still)
    share.set("startedAt", Math.floor(b.startedAt) || 0)
    share.set("day", p.str(b.day, 10))
    share.set("length", Math.max(0, Math.floor(b.length) || 0))
  }
  e.app.save(share)
  if (share.getBool("ready")) return e.json(200, { id: share.id, ready: true })
  const put = (name, type, bytes) => {
    // Storage refuses anything that is not exactly this long.
    const headers = { "Content-Type": type, "Content-Length": String(bytes) }
    return { url: p.s3.link("PUT", `${share.getString("key")}/${name}`, p.limits.uploadSeconds, headers), headers }
  }
  return e.json(200, {
    id: share.id, ready: false,
    video: put("video.mp4", "video/mp4", share.getInt("videoBytes")), still: put("still.jpg", "image/jpeg", share.getInt("stillBytes")),
  })
})

/** The uploads are done. Friends see the session from now on. */
routerAdd("POST", "/api/proveit/shares/{id}/ready", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e), s = p.ownShare(e.app, me.id, e.request.pathValue("id"))
  const key = s.getString("key")
  if (p.s3.size(`${key}/video.mp4`) !== s.getInt("videoBytes") || p.s3.size(`${key}/still.jpg`) !== s.getInt("stillBytes")) {
    throw new BadRequestError("the files have not arrived")
  }
  s.set("ready", true)
  e.app.save(s)
  return e.noContent(204)
})

/** Links to watch it, which stop working after a few minutes. */
routerAdd("GET", "/api/proveit/shares/{id}/links", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e), s = p.visibleShare(e.app, me.id, e.request.pathValue("id"))
  if (!s.getBool("ready") || s.getBool("hidden")) throw new NotFoundError("not found")
  const get = (name) => p.s3.link("GET", `${s.getString("key")}/${name}`, p.limits.linkSeconds)
  e.response.header().set("Cache-Control", "no-store")
  return e.json(200, { video: get("video.mp4"), still: get("still.jpg"), seconds: p.limits.linkSeconds })
})

/** Unshare. Somebody who also keeps it as a backup still has that. */
routerAdd("DELETE", "/api/proveit/shares/{id}", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e), s = p.ownShare(e.app, me.id, e.request.pathValue("id"))
  if (s.getBool("backup")) p.makePrivate(e.app, s)
  else e.app.delete(s)
  return e.noContent(204)
})

/** What is backed up, and the sessions that were taken down and must not come again. */
routerAdd("GET", "/api/proveit/backups", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e)
  const mine = p.many(e.app, "shares", "owner = {:id} && ready = true", { id: me.id }, "-startedAt")
  return e.json(200, {
    saved: mine.filter((s) => s.getBool("backup") && !s.getBool("hidden")).map((s) => ({ id: s.id, session: s.getString("session") })),
    refused: mine.filter((s) => s.getBool("hidden")).map((s) => s.getString("session")),
  })
})

/** Deletes backups, 50 at a time so that no request takes long. Call it until `left` is 0. What is shared stays shared. */
routerAdd("DELETE", "/api/proveit/backups", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e)
  const all = p.many(e.app, "shares", "owner = {:id} && backup = true", { id: me.id }), now = all.slice(0, 50)
  for (const s of now) {
    if (!p.hasAudience(s)) { e.app.delete(s); continue }
    s.set("backup", false)
    e.app.save(s)
  }
  return e.json(200, { left: all.length - now.length })
})

// Whatever the reason a share goes away, its files go too.
onRecordAfterDeleteSuccess((e) => {
  const p = require(`${__hooks}/lib/proveit.js`)
  p.dropFiles($app, e.record.getString("key"))
  return e.next()
}, "shares")

// Deleting a session on any device also unshares it.
onRecordAfterUpdateSuccess((e) => {
  const p = require(`${__hooks}/lib/proveit.js`)
  if (e.record.getString("kind") === "session" && e.record.getBool("deleted")) {
    const s = p.one(e.app, "shares", "owner = {:o} && session = {:session}", { o: e.record.getString("owner"), session: e.record.id })
    if (s) e.app.delete(s)
  }
  return e.next()
}, "records")

routerAdd("POST", "/api/proveit/shares/{id}/kudos", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.named(e), s = p.visibleShare(e.app, me.id, e.request.pathValue("id"))
  if (s.getString("owner") !== me.id && !p.one(e.app, "kudos", "share = {:s} && from = {:u}", { s: s.id, u: me.id })) {
    const k = new Record(e.app.findCollectionByNameOrId("kudos"))
    k.set("share", s.id)
    k.set("from", me.id)
    e.app.save(k)
  }
  return e.noContent(204)
})

routerAdd("DELETE", "/api/proveit/shares/{id}/kudos", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e)
  const k = p.one(e.app, "kudos", "share = {:s} && from = {:u}", { s: e.request.pathValue("id"), u: me.id })
  if (k) e.app.delete(k)
  return e.noContent(204)
})

// ---- nudges and who is working ----

routerAdd("POST", "/api/proveit/nudges", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.named(e), to = p.byId(e.app, "users", p.str(p.body(e).to, 15))
  if (!to || !p.areFriends(e.app, me.id, to.id)) throw new NotFoundError("not found")
  if (to.getBool("refusesNudges")) throw new BadRequestError("no nudges, please")
  const since = new Date(Date.now() - 24 * 3600e3).toISOString().replace("T", " ")
  if (p.one(e.app, "nudges", "from = {:a} && to = {:b} && created > {:since}", { a: me.id, b: to.id, since })) throw new BadRequestError("once a day")
  const n = new Record(e.app.findCollectionByNameOrId("nudges"))
  n.set("from", me.id)
  n.set("to", to.id)
  e.app.save(n)
  return e.noContent(204)
})

/** Sent on start, pause, resume and return: {running: seconds, paused, left?: seconds until a timer ends, tag}. */
routerAdd("PUT", "/api/proveit/presence", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e), b = p.body(e), now = Date.now()
  if (!me.getBool("showsWorking")) return e.noContent(204)
  const running = Math.min(Math.max(0, Math.floor(b.running) || 0), 1e6)
  // The phone sleeps while its owner works, so silence means nothing for a while.
  const lasts = b.paused === true ? 3600 : b.left > 0 ? Math.min(b.left, 86400) : 4 * 3600
  const w = p.one(e.app, "presence", "user = {:id}", { id: me.id }) || new Record(e.app.findCollectionByNameOrId("presence"))
  w.set("user", me.id)
  w.set("tag", p.cleanTag(p.str(b.tag, 40)))
  w.set("zero", now - running * 1000)
  w.set("pausedAt", b.paused === true ? running : -1)
  w.set("expires", now + lasts * 1000)
  e.app.save(w)
  return e.noContent(204)
})

routerAdd("DELETE", "/api/proveit/presence", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), w = p.one(e.app, "presence", "user = {:id}", { id: p.me(e).id })
  if (w) e.app.delete(w)
  return e.noContent(204)
})

// ---- reports ----

routerAdd("POST", "/api/proveit/reports", (e) => {
  const p = require(`${__hooks}/lib/proveit.js`), me = p.me(e), b = p.body(e)
  const share = b.share ? p.visibleShare(e.app, me.id, String(b.share)) : null
  const about = p.byId(e.app, "users", share ? share.getString("owner") : p.str(b.user, 15))
  if (!about) throw new NotFoundError("not found")
  const r = new Record(e.app.findCollectionByNameOrId("reports"))
  r.set("by", me.id)
  r.set("about", about.id)
  if (share) r.set("share", share.id)
  r.set("reason", p.str(b.reason, 500))
  e.app.save(r)
  const to = $os.getenv("PROVEIT_REPORTS_TO")
  if (to) {
    try {
      const s = e.app.settings().meta
      e.app.newMailClient().send(new MailerMessage({
        from: { address: s.senderAddress, name: s.senderName }, to: [{ address: to }], subject: "proveit: a report",
        text: `About ${about.getString("username")}, by ${me.getString("username")}.\n${r.getString("reason")}\n\n${s.appURL}/_/#/collections?collection=reports&recordId=${r.id}`,
      }))
    } catch (err) { e.app.logger().error("report mail", "error", String(err)) }
  }
  return e.noContent(204)
})

// Whoever runs the server picks an action in the dashboard, and this carries it out.
onRecordAfterUpdateSuccess((e) => {
  const p = require(`${__hooks}/lib/proveit.js`), action = e.record.getString("action")
  if (action === "remove video") {
    const s = p.byId(e.app, "shares", e.record.getString("share"))
    if (s) p.takeDown(e.app, s)
  }
  if (action === "suspend person") {
    const u = p.byId(e.app, "users", e.record.getString("about"))
    if (u) {
      u.set("suspended", true)
      u.refreshTokenKey() // signs them out everywhere
      e.app.save(u)
    }
  }
  return e.next()
}, "reports")

// ---- cleaning up ----

cronAdd("proveit", "*/10 * * * *", () => {
  const p = require(`${__hooks}/lib/proveit.js`), ago = (h) => new Date(Date.now() - h * 3600e3).toISOString().replace("T", " ")
  for (const t of p.many($app, "trash", "tries < 1000", {}, "created", 100)) {
    let gone = false
    try { gone = p.s3.remove(t.getString("key")) } catch (_) {}
    if (gone) { $app.delete(t); continue }
    t.set("tries", t.getInt("tries") + 1)
    $app.save(t)
  }
  for (const s of p.many($app, "shares", "ready = false && created < {:t}", { t: ago(72) }, "", 100)) $app.delete(s)
  for (const u of p.many($app, "users", "verified = false && created < {:t}", { t: ago(24) }, "", 500)) $app.delete(u)
  for (const w of p.many($app, "presence", "expires < {:now}", { now: Date.now() }, "", 500)) $app.delete(w)
  for (const n of p.many($app, "nudges", "created < {:t}", { t: ago(24 * 30) }, "", 500)) $app.delete(n)
})
