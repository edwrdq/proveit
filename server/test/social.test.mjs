// Accounts and sharing, with a friend, a group member and a stranger.
import assert from "node:assert/strict"
import { createHmac } from "node:crypto"
import { after, before, test } from "node:test"
import { sleep, world } from "./world.mjs"

let w, ann, ben, cat, dan // ann shares; ben is a friend, cat is in the group, dan is a stranger
const video = Buffer.alloc(200_000, 7), still = Buffer.alloc(9_000, 8)
const id = () => Array.from({ length: 15 }, () => "abcdefghij0123456789"[Math.floor(Math.random() * 20)]).join("")

async function befriend(a, b) {
  assert.equal((await a.call("POST", "/friends", { code: b.code })).body.state, "asked")
  assert.equal((await b.call("POST", `/friends/${a.id}/accept`)).status, 204)
}
async function share(who, to) {
  const session = to.session || id()
  const made = await who.call("POST", "/shares", { session, friends: [], groups: [], tag: "chem", length: 5040, startedAt: Date.now(), day: "2026-12-21", videoBytes: video.length, stillBytes: still.length, ...to, session })
  assert.equal(made.status, 200, JSON.stringify(made))
  if (!made.body.ready) {
    for (const [part, data] of [["video", video], ["still", still]]) {
      const { url, headers } = made.body[part]
      const put = await fetch(url, { method: "PUT", headers: { "Content-Type": headers["Content-Type"] }, body: data })
      assert.equal(put.status, 200, await put.text())
    }
    assert.equal((await who.call("POST", `/shares/${made.body.id}/ready`)).status, 204)
  }
  return { id: made.body.id, session }
}
const links = (who, s) => who.call("GET", `/shares/${s.id}/links`)
const sees = async (who, s) => {
  const feed = (await who.call("GET", "/feed")).body.shares.some((x) => x.id === s.id)
  const link = (await links(who, s)).status === 200
  assert.equal(feed, link, "the feed and the links disagree")
  return link
}

before(async () => {
  w = await world({ PROVEIT_LINK_MINUTES: "0.05", PROVEIT_MAX_TOTAL_MB: "3", PROVEIT_BLOCKED_WORDS: "badword", TURN_SECRET: "a secret for the relay", DOMAIN: "voice.example.com" })
  w.turnSecret = "a secret for the relay"
  ;[ann, ben, cat, dan] = await Promise.all(["ann", "ben", "cat", "dan"].map(w.person))
  await befriend(ann, ben)
})
after(() => w?.stop())

test("a friend and a group member can watch, a stranger sees nothing", async () => {
  const g = (await ann.call("POST", "/groups", { name: "library" })).body
  const code = (await ann.call("GET", "/feed")).body.groups[0].code
  assert.equal((await cat.call("POST", "/groups/join", { code })).status, 200)
  const toFriend = await share(ann, { friends: [ben.id] }), toGroup = await share(ann, { groups: [g.id] })
  assert.deepEqual(await Promise.all([sees(ben, toFriend), sees(cat, toFriend), sees(dan, toFriend)]), [true, false, false])
  assert.deepEqual(await Promise.all([sees(ben, toGroup), sees(cat, toGroup), sees(dan, toGroup)]), [false, true, false])

  const got = (await links(ben, toFriend)).body
  assert.deepEqual(Buffer.from(await (await fetch(got.video)).arrayBuffer()), video)
  assert.deepEqual(Buffer.from(await (await fetch(got.still)).arrayBuffer()), still)

  // The stranger tries everything else.
  const feed = (await dan.call("GET", "/feed")).body
  assert.deepEqual([feed.shares, feed.friends, feed.groups, feed.working], [[], [], [], []])
  for (const [m, p, b] of [["POST", `/shares/${toFriend.id}/kudos`], ["DELETE", `/shares/${toFriend.id}`], ["POST", `/shares/${toFriend.id}/ready`],
    ["POST", "/reports", { share: toFriend.id }], ["PATCH", `/groups/${g.id}`, { name: "x" }], ["DELETE", `/groups/${g.id}`],
    ["DELETE", `/groups/${g.id}/members/${cat.id}`], ["POST", "/nudges", { to: ann.id }], ["POST", `/friends/${ann.id}/accept`]]) {
    assert.equal((await dan.call(m, p, b)).status, 404, `${m} ${p}`)
  }
  for (const c of ["shares", "friendships", "groups", "members", "kudos", "nudges", "presence", "blocks", "reports", "trash", "users"]) {
    for (const who of [dan, null]) {
      const r = await w.call(who?.token, "GET", `/api/collections/${c}/records`)
      assert.ok(r.status === 403 || r.body.items.length === 0, `${c} is open`)
    }
  }
  assert.equal((await fetch(got.video.replace(/Signature=.{8}/, "Signature=00000000"))).status, 403)
  assert.equal((await fetch(got.video.split("?")[0])).status, 403)
})

test("links expire within minutes", async () => {
  const s = await share(ann, { friends: [ben.id] }), old = (await links(ben, s)).body // 3 seconds in this test
  assert.equal((await fetch(old.video)).status, 200)
  await sleep(4200)
  assert.equal((await fetch(old.video)).status, 403)
})

test("unfriending stops links at once, and friends again does not bring old shares back", async () => {
  const s = await share(ann, { friends: [ben.id] })
  assert.ok(await sees(ben, s))
  assert.equal((await ben.call("DELETE", `/friends/${ann.id}`)).status, 204)
  assert.ok(!await sees(ben, s))
  await befriend(ann, ben)
  assert.ok(!await sees(ben, s))
})

test("leaving, being removed and deleting a group stop links", async () => {
  const eve = await w.person("eve"), g = (await ann.call("POST", "/groups", { name: "night shift" })).body
  const code = async () => (await ann.call("GET", "/feed")).body.groups.find((x) => x.id === g.id).code
  const first = await code()
  for (const who of [cat, eve]) await who.call("POST", "/groups/join", { code: first })
  const s = await share(ann, { groups: [g.id] }), hers = await share(cat, { groups: [g.id] })
  assert.ok(await sees(cat, s) && await sees(eve, s) && await sees(ann, hers))
  await cat.call("DELETE", `/groups/${g.id}/members/${cat.id}`)
  assert.ok(!await sees(cat, s))
  assert.ok(!await sees(ann, hers), "what she shared left with her")
  await ann.call("DELETE", `/groups/${g.id}/members/${eve.id}`)
  assert.ok(!await sees(eve, s))
  assert.equal((await eve.call("POST", "/groups/join", { code: first })).status, 404, "the old code still works")
  assert.equal((await ann.call("DELETE", `/groups/${g.id}/members/${ann.id}`)).status, 400)
  await cat.call("POST", "/groups/join", { code: await code() })
  assert.equal((await ann.call("PATCH", `/groups/${g.id}`, { owner: cat.id, name: "day shift" })).status, 204)
  assert.equal((await ann.call("DELETE", `/groups/${g.id}`)).status, 404)
  assert.ok(await sees(cat, s))
  assert.equal((await cat.call("DELETE", `/groups/${g.id}`)).status, 204)
  assert.ok(!await sees(cat, s))
})

test("blocking stops links both ways, also inside a group, and is not announced", async () => {
  const fay = await w.person("fay"), g = (await cat.call("POST", "/groups", { name: "three" })).body
  const code = (await cat.call("GET", "/feed")).body.groups.find((x) => x.id === g.id).code
  for (const who of [ann, fay]) await who.call("POST", "/groups/join", { code })
  await befriend(ann, fay)
  const s = await share(ann, { friends: [fay.id], groups: [g.id] }), back = await share(fay, { groups: [g.id] })
  assert.ok(await sees(fay, s) && await sees(ann, back) && await sees(cat, s))
  await ann.call("POST", "/blocks", { user: fay.id })
  assert.ok(!await sees(fay, s) && !await sees(ann, back) && await sees(cat, s))
  assert.deepEqual(await fay.call("POST", "/friends", { code: ann.code }), { status: 200, body: { state: "asked" } })
  assert.equal((await ann.call("GET", "/feed")).body.asking.length, 0)
  await ann.call("DELETE", `/blocks/${fay.id}`)
  assert.ok(await sees(cat, s))
})

test("unsharing and deleting the session remove the files", async () => {
  const a = await share(ann, { friends: [ben.id] }), before = (await w.s3.list("proveit")).length
  assert.equal((await ann.call("DELETE", `/shares/${a.id}`)).status, 204)
  assert.ok(!await sees(ben, a))
  assert.equal((await w.s3.list("proveit")).length, before - 2)
  const b = await share(ann, { friends: [ben.id] })
  const row = { id: b.session, owner: ann.id, kind: "session", body: {}, deleted: false }
  assert.equal((await ann.call("POST", "/api/collections/records/records", row)).status, 200)
  assert.equal((await ann.call("PATCH", `/api/collections/records/records/${b.session}`, { deleted: true })).status, 200)
  assert.ok(!await sees(ben, b))
  assert.equal((await w.s3.list("proveit")).length, before - 2)
})

test("sizes and the total are enforced", async () => {
  const gus = await w.person("gus"); await befriend(gus, ben)
  const ask = (n) => gus.call("POST", "/shares", { session: id(), friends: [ben.id], videoBytes: n, stillBytes: 1000 })
  assert.equal((await ask(26e6)).status, 400)
  assert.equal((await ask(0)).status, 400)
  const ok = await ask(2.9e6)
  assert.equal(ok.status, 200)
  assert.equal((await ask(2e5)).body.message.toLowerCase().includes("full"), true)
  const wrong = await fetch(ok.body.video.url, { method: "PUT", headers: { "Content-Type": "video/mp4" }, body: Buffer.alloc(3e6) })
  assert.equal(wrong.status, 403, "storage took a file of another size")
  assert.equal((await gus.call("POST", `/shares/${ok.body.id}/ready`)).status, 400)
  assert.equal((await gus.call("POST", "/shares", { session: id(), friends: [dan.id], videoBytes: 10, stillBytes: 10 })).status, 400)
})

test("working now is off until turned on, and only for friends", async () => {
  const see = async (who) => (await who.call("GET", "/feed")).body.working
  await ann.call("PUT", "/presence", { running: 600, paused: false, tag: "chem" })
  assert.deepEqual(await see(ben), [])
  await ann.call("POST", "/me", { showsWorking: true })
  await ann.call("PUT", "/presence", { running: 600, paused: false, tag: "chem" })
  const [now] = await see(ben)
  assert.ok(now.by.username === "ann" && now.tag === "chem" && now.running >= 600 && now.running < 605)
  assert.deepEqual([await see(cat), await see(dan)], [[], []])
  await ann.call("PUT", "/presence", { running: 700, paused: true })
  assert.deepEqual((await see(ben)).map((x) => [x.running, x.paused]), [[700, true]])
  await ann.call("PUT", "/presence", { running: 10, paused: false, left: 1 }) // a timer about to end
  await sleep(1100)
  assert.deepEqual(await see(ben), [])
  await ann.call("PUT", "/presence", { running: 1, paused: false })
  await ann.call("POST", "/me", { showsWorking: false })
  assert.deepEqual(await see(ben), [])
})

test("one nudge a day, unless refused, and kudos", async () => {
  assert.equal((await ann.call("POST", "/nudges", { to: ben.id })).status, 204)
  assert.equal((await ann.call("POST", "/nudges", { to: ben.id })).status, 400)
  const [n] = (await ben.call("GET", "/feed")).body.nudges
  assert.equal(n.from.username, "ann")
  await cat.call("POST", "/seen", { ids: [n.id] }) // not hers to mark
  assert.equal((await ben.call("GET", "/feed")).body.nudges.length, 1)
  await ben.call("POST", "/seen", { ids: [n.id] })
  assert.equal((await ben.call("GET", "/feed")).body.nudges.length, 0)
  await ann.call("POST", "/me", { refusesNudges: true })
  assert.equal((await ben.call("POST", "/nudges", { to: ann.id })).status, 400)
  const s = await share(ann, { friends: [ben.id] })
  for (let i = 0; i < 2; i++) assert.equal((await ben.call("POST", `/shares/${s.id}/kudos`)).status, 204)
  const feed = (await ann.call("GET", "/feed")).body
  assert.deepEqual(feed.kudos.map((k) => [k.from.username, k.share]), [["ben", s.id]])
  assert.equal(feed.mine.find((x) => x.id === s.id).kudos, 1)
})

test("reports reach the host, who can remove a video and suspend a person", async () => {
  const hal = await w.person("hal"); await befriend(hal, ben)
  const s = await share(hal, { friends: [ben.id] }), admin = await w.admin()
  assert.equal((await ben.call("POST", "/reports", { share: s.id, reason: "not ok" })).status, 204)
  const [r] = (await w.call(admin, "GET", `/api/collections/reports/records?filter=(share='${s.id}')`)).body.items
  assert.ok(r.about === hal.id && r.by === ben.id && r.reason === "not ok")
  await w.call(admin, "PATCH", `/api/collections/reports/records/${r.id}`, { action: "remove video" })
  assert.ok(!await sees(ben, s))
  assert.equal((await links(hal, s)).status, 404)
  assert.equal((await w.s3.list("proveit")).filter((f) => f.includes(hal.id)).length, 0)
  const again = { session: s.session, videoBytes: 5, stillBytes: 5 }
  assert.equal((await hal.call("POST", "/shares", { ...again, backup: true })).status, 400, "a backup brought it back")
  assert.equal((await hal.call("POST", "/shares", { ...again, friends: [ben.id] })).status, 400)
  assert.deepEqual((await hal.call("GET", "/backups")).body, { saved: [], refused: [s.session] })
  await w.call(admin, "PATCH", `/api/collections/reports/records/${r.id}`, { action: "suspend person" })
  assert.equal((await hal.call("GET", "/me")).status, 401)
  await assert.rejects(w.signIn(hal.email))
  assert.ok(!(await ben.call("GET", "/feed")).body.friends.some((f) => f.id === hal.id))
})

test("a backup is for its owner only, counts once, and outlives unsharing", async () => {
  const kim = await w.signIn("kim@example.com") // no username yet: a backup needs none
  const files = async () => (await w.s3.list("proveit")).filter((f) => f.includes(kim.id)).length
  const backup = (session) => share(kim, { session, friends: undefined, groups: undefined, tag: undefined, backup: true })
  const saved = async (who = kim) => (await who.call("GET", "/backups")).body.saved.map((s) => s.session)
  const s = await backup()
  assert.deepEqual(await saved(), [s.session])
  assert.deepEqual(Buffer.from(await (await fetch((await links(kim, s)).body.video)).arrayBuffer()), video)
  await kim.call("POST", "/me", { username: "kim" })
  kim.code = (await kim.call("GET", "/me")).body.code
  await befriend(kim, ben)
  const g = (await kim.call("POST", "/groups", { name: "k" })).body, code = (await kim.call("GET", "/feed")).body.groups[0].code
  await cat.call("POST", "/groups/join", { code })
  for (const who of [ben, cat, dan]) {
    assert.ok(!await sees(who, s))
    assert.deepEqual(await saved(who), [])
    assert.equal((await who.call("DELETE", `/shares/${s.id}`)).status, 404)
  }
  assert.deepEqual((await kim.call("GET", "/feed")).body.mine, [], "a backup looks shared")

  // Shared as well: the same files, and backing up again leaves the friends alone.
  const used = async () => (await kim.call("GET", "/me")).body.usedBytes, before = await used()
  assert.equal((await share(kim, { session: s.session, friends: [ben.id] })).id, s.id)
  assert.ok(await sees(ben, s) && !await sees(cat, s))
  await backup(s.session)
  assert.ok(await sees(ben, s))
  assert.deepEqual([await used(), await files()], [before, 2])
  assert.equal((await kim.call("GET", "/feed")).body.mine.length, 1)
  await ben.call("POST", `/shares/${s.id}/kudos`)
  await kim.call("DELETE", `/shares/${s.id}`)
  assert.ok(!await sees(ben, s))
  assert.deepEqual([await saved(), await files(), (await kim.call("GET", "/feed")).body.kudos], [[s.session], 2, []])

  // Deleting backups leaves what is shared, and nobody else's.
  const both = await share(kim, { friends: [ben.id], backup: true })
  await dan.call("DELETE", "/backups")
  assert.equal((await saved()).length, 2)
  assert.deepEqual((await kim.call("DELETE", "/backups")).body, { left: 0 })
  assert.deepEqual([await saved(), await files(), await sees(ben, both)], [[], 2, true])
  await kim.call("DELETE", `/shares/${both.id}`)
  assert.equal(await files(), 0)
  // The session deleted: its backup too.
  const last = await backup()
  await kim.call("POST", "/api/collections/records/records", { id: last.session, owner: kim.id, kind: "session", body: {}, deleted: false })
  await kim.call("PATCH", `/api/collections/records/records/${last.session}`, { deleted: true })
  assert.deepEqual([await saved(), await files()], [[], 0])
})

test("studying together: everybody starts at once, and only the group knows", async () => {
  const [lea, max, noa] = await Promise.all(["lea", "max", "noa"].map(w.person))
  const g = (await lea.call("POST", "/groups", { name: "together" })).body, at = `/groups/${g.id}/room`
  const code = (await lea.call("GET", "/feed")).body.groups[0].code
  for (const who of [max, noa]) await who.call("POST", "/groups/join", { code })
  assert.deepEqual((await max.call("GET", at)).body, { room: null })
  assert.equal((await lea.call("POST", at, { mode: "race" })).status, 400)
  const open = (await lea.call("POST", at, { mode: "timer", work: 50 })).body
  assert.deepEqual([open.here, open.startsIn, open.started, open.people.map((x) => x.username)], [true, null, false, ["lea"]])
  // The others see it before they sit down, and cannot start it from outside.
  const seen = (await max.call("GET", "/feed")).body.groups[0].room
  assert.deepEqual([seen.id, seen.here, seen.work], [open.id, false, 50])
  assert.equal((await max.call("POST", at + "/start")).status, 404)
  assert.equal((await max.call("PATCH", at, { mode: "timer", work: 5 })).status, 404) // nor change it
  // A second one opening a room lands in the first.
  assert.equal((await max.call("POST", at, { mode: "pomodoro", work: 1, rest: 1 })).body.id, open.id)
  const changed = (await max.call("PATCH", at, { mode: "pomodoro", work: 40, rest: 7 })).body
  assert.deepEqual([changed.mode, changed.work, changed.rest], ["pomodoro", 40, 7])
  await lea.call("PATCH", at, { mode: "timer", work: 50, rest: 9 })
  const go = (await max.call("POST", at + "/start")).body
  assert.deepEqual([go.mode, go.work, go.rest], ["timer", 50, 0])
  assert.equal((await lea.call("PATCH", at, { mode: "timer", work: 5 })).status, 400)
  await sleep(300)
  await lea.call("POST", at + "/start") // too late to change anything
  const [a, b] = await Promise.all([lea, max].map(async (who) => (await who.call("GET", at)).body.room))
  assert.ok(go.startsIn === 5000 && Math.abs(a.startsIn - b.startsIn) < 200 && a.startsIn < 4800, JSON.stringify([go, a, b]))
  // Strangers.
  for (const [m, path] of [["GET", at], ["POST", at], ["PATCH", at], ["POST", at + "/start"]]) assert.equal((await dan.call(m, path, m === "GET" ? undefined : { mode: "timer", work: 5 })).status, 404)
  await dan.call("DELETE", at)
  assert.equal((await lea.call("GET", at)).body.room.people.length, 2)
  for (const c of ["rooms", "seats"]) {
    const r = await w.call(dan.token, "GET", `/api/collections/${c}/records`)
    assert.ok(r.status === 403 || r.body.items.length === 0, `${c} is open`)
  }

  // Later: time is moved by moving the start.
  const admin = await w.admin(), row = (id) => `/api/collections/rooms/records/${id}`
  const ago = (minutes) => w.call(admin, "PATCH", row(open.id), { startsAt: Date.now() - minutes * 60e3 })
  await ago(20)
  const late = (await noa.call("POST", at)).body
  assert.ok(late.started && late.left > 29.9 * 60 && late.left <= 30 * 60)
  await max.call("DELETE", `/groups/${g.id}/members/${max.id}`)
  assert.deepEqual((await lea.call("GET", at)).body.room.people.map((x) => x.username), ["lea", "noa"])
  await ago(51)
  assert.equal((await lea.call("GET", at)).body.room, null)

  // Late for a pomodoro: wait for the next block. 40 minutes into 25 / 5 is 20 before it.
  const p = (await lea.call("POST", at, { mode: "pomodoro", work: 25, rest: 5 })).body
  await w.call(admin, "PATCH", row(p.id), { startsAt: Date.now() - 40 * 60e3 })
  const next = (await noa.call("POST", at)).body
  assert.ok(next.left === null && Math.abs(next.startsIn - 20 * 60e3) < 2000)
  // A waiting room that everybody left is gone.
  await w.call(admin, "PATCH", row(p.id), { startsAt: 0 })
  for (const who of [lea, noa]) await who.call("DELETE", at)
  assert.equal((await lea.call("GET", at)).body.room, null)

  // No timer: somebody late starts right away. When all have ended, a new one can be opened.
  const s = (await lea.call("POST", at, { mode: "stopwatch", work: 5 })).body
  assert.deepEqual([s.mode, s.work, s.rest], ["stopwatch", 0, 0])
  await w.call(admin, "PATCH", row(s.id), { startsAt: Date.now() - 90 * 60e3 })
  const joined = (await noa.call("POST", at)).body
  assert.deepEqual([joined.started, joined.startsIn, joined.left], [true, 0, null])
  await lea.call("DELETE", at)
  assert.equal((await noa.call("GET", at)).body.room.id, s.id)
  await noa.call("DELETE", at)
  assert.equal((await lea.call("GET", at)).body.room, null)
})

test("voice: notes reach only the one they are for", async () => {
  const [lea, max, noa] = await Promise.all(["lea2", "max2", "noa2"].map(w.person))
  const g = (await lea.call("POST", "/groups", { name: "voices" })).body, at = `/groups/${g.id}/room`, voice = at + "/voice"
  const code = (await lea.call("GET", "/feed")).body.groups[0].code
  for (const who of [max, noa]) await who.call("POST", "/groups/join", { code })
  assert.equal((await lea.call("POST", voice, { call: "a" })).status, 404) // no room yet
  const { id } = (await lea.call("POST", at, { mode: "timer", work: 50 })).body
  for (const who of [max, noa]) await who.call("POST", at)
  assert.equal((await dan.call("POST", voice, { call: "x" })).status, 404)
  assert.equal((await lea.call("POST", voice, {})).status, 400)

  const first = (await lea.call("POST", voice, { call: "a", relay: true })).body
  assert.deepEqual(first.people, [])
  const { username, password, urls } = first.relay
  assert.equal(password, createHmac("sha1", w.turnSecret).update(username).digest("base64"))
  assert.ok(Math.abs(parseInt(username) - Date.now() / 1000 - 12 * 3600) < 10 && urls.includes("turn:voice.example.com:3478?transport=udp"))
  await max.call("POST", voice, { call: "b", muted: true })
  await noa.call("POST", voice, { call: "c" })
  await lea.call("POST", voice, { call: "a", notes: { [max.id]: "for max", [dan.id]: "for a stranger" } })
  const [m, n] = await Promise.all([[max, "b"], [noa, "c"]].map(async ([who, call]) => (await who.call("POST", voice, { call })).body))
  assert.equal(m.relay, undefined)
  assert.deepEqual(m.people.map((x) => [x.username, x.call, x.note]), [["lea2", "a", "for max"], ["noa2", "c", null]])
  assert.deepEqual(n.people.map((x) => [x.username, x.note]), [["lea2", null], ["max2", null]])
  assert.equal(JSON.stringify([n, (await noa.call("GET", at)).body, (await dan.call("GET", "/feed")).body]).includes("for "), false)
  // Without notes in the request the old ones stay. A new call starts without any.
  await lea.call("POST", voice, { call: "a", muted: true })
  assert.equal((await max.call("POST", voice, { call: "b" })).body.people[0].note, "for max")
  assert.deepEqual((await max.call("GET", at)).body.room.voice, { [lea.id]: "muted", [max.id]: "on", [noa.id]: "on" })
  await lea.call("POST", voice, { call: "a2" })
  assert.equal((await max.call("POST", voice, { call: "b" })).body.people[0].note, null)

  // Blocked people do not hear each other.
  await noa.call("POST", "/blocks", { user: lea.id })
  assert.deepEqual((await lea.call("POST", voice, { call: "a2" })).body.people.map((x) => x.username), ["max2"])
  assert.deepEqual((await noa.call("POST", voice, { call: "c" })).body.people.map((x) => x.username), ["max2"])

  // The timer is over but two paused and still talk. Then somebody opens a new room.
  const admin = await w.admin()
  await w.call(admin, "PATCH", `/api/collections/rooms/records/${id}`, { startsAt: Date.now() - 60 * 60e3 })
  assert.equal((await max.call("GET", at)).body.room, null)
  assert.equal((await max.call("POST", voice, { call: "b" })).status, 200)
  await max.call("DELETE", voice)
  assert.deepEqual((await lea.call("POST", voice, { call: "a2" })).body.people, [])
  assert.notEqual((await noa.call("POST", at, { mode: "timer", work: 5 })).body.id, id)
  assert.equal((await lea.call("POST", voice, { call: "a2" })).status, 404)
})

test("voice has room for six", async () => {
  const all = await Promise.all(Array.from({ length: 7 }, (_, i) => w.person(`voice${i}`)))
  const g = (await all[0].call("POST", "/groups", { name: "seven" })).body, at = `/groups/${g.id}/room`
  const code = (await all[0].call("GET", "/feed")).body.groups[0].code
  for (const who of all.slice(1)) await who.call("POST", "/groups/join", { code })
  await all[0].call("POST", at, { mode: "stopwatch" })
  const got = []
  for (const who of all) { await who.call("POST", at); got.push((await who.call("POST", at + "/voice", { call: "x" })).status) }
  assert.deepEqual(got, [200, 200, 200, 200, 200, 200, 400])
  assert.equal((await all[0].call("POST", at + "/voice", { call: "x" })).status, 200) // who is in stays in
})

test("a tag with a blocked word is not shown to others", async () => {
  await ann.call("POST", "/me", { showsWorking: true })
  await ann.call("PUT", "/presence", { running: 5, paused: false, tag: "Bad-Word!" })
  const s = await share(ann, { friends: [ben.id], tag: "my badword" })
  const feed = (await ben.call("GET", "/feed")).body
  assert.deepEqual([feed.working.map((w) => w.tag), feed.shares.find((x) => x.id === s.id).tag], [[""], ""])
  await ann.call("DELETE", `/shares/${s.id}`)
  await ann.call("DELETE", "/presence")
  await ann.call("POST", "/me", { showsWorking: false })
})

test("usernames", async () => {
  const set = async (who, username) => (await who.call("POST", "/me", { username })).status
  assert.deepEqual([await set(dan, "Ann"), await set(dan, "x"), await set(dan, "a b c"), await set(dan, "bad_word"), await set(dan, "Dan_2")], [400, 400, 400, 400, 200])
})

test("export has my data, and deleting my account removes everything I shared", async () => {
  const ivy = await w.person("ivy"); await befriend(ivy, ben)
  const g = (await ivy.call("POST", "/groups", { name: "mine" })).body, files = (await w.s3.list("proveit")).length
  const code = (await ivy.call("GET", "/feed")).body.groups[0].code
  await cat.call("POST", "/groups/join", { code })
  const s = await share(ivy, { friends: [ben.id], groups: [g.id] })
  const out = (await ivy.call("GET", "/export")).body
  assert.ok(out.me.email === "ivy@example.com" && out.shares.length === 1 && out.friendships.length === 1)
  assert.equal(JSON.stringify(out).includes("ben@example.com"), false)
  assert.equal((await ivy.call("DELETE", "/me")).status, 204)
  assert.ok(!await sees(ben, s) && !await sees(cat, s))
  assert.equal((await w.s3.list("proveit")).length, files)
  assert.equal((await ivy.call("GET", "/me")).status, 401)
  assert.equal((await cat.call("GET", "/feed")).body.groups.find((x) => x.id === g.id).owner, cat.id, "the group lives on")
})

test("a sign-in code dies after five wrong tries, and one address gets five an hour", async () => {
  const ask = () => w.call(null, "POST", "/api/collections/users/request-otp", { email: "joe@example.com" })
  const { otpId } = (await ask()).body, code = await w.mail.code("joe@example.com")
  const use = (password) => w.call(null, "POST", "/api/collections/users/auth-with-otp", { otpId, password })
  for (let i = 0; i < 5; i++) assert.ok((await use("00000000")).status >= 400)
  assert.ok((await use(code)).status >= 400, "the right code still worked")
  for (let i = 0; i < 4; i++) assert.equal((await ask()).status, 200)
  assert.equal((await ask()).status, 429)
  assert.equal((await w.call(null, "POST", "/api/collections/users/request-otp", { email: "nonsense" })).status, 400)
})
