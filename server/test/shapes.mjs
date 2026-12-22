// The app's own types must be able to read this server's answers. Fills a server
// with a bit of everything and lets Swift decode what it says.
import { spawnSync } from "node:child_process"
import { mkdirSync, writeFileSync, copyFileSync } from "node:fs"
import path from "node:path"
import { world } from "./world.mjs"

const root = path.join(import.meta.dirname, "../.."), dir = path.join(root, "build/shapes")
mkdirSync(dir, { recursive: true })
const w = await world()
let code = 1
try {
  const [ann, ben, cat, dan] = [await w.person("ann"), await w.person("ben"), await w.person("cat"), await w.person("dan")]
  const ok = async (p) => { const r = await p; if (r.status >= 300) throw new Error(JSON.stringify(r)); return r.body }
  await ok(ann.call("POST", "/friends", { code: ben.code })); await ok(ben.call("POST", `/friends/${ann.id}/accept`))
  await ok(cat.call("POST", "/friends", { code: ben.code }))
  await ok(ben.call("POST", "/blocks", { user: dan.id }))
  const group = await ok(ann.call("POST", "/groups", { name: "library" }))
  await ok(ben.call("POST", "/groups/join", { code: (await ann.call("GET", "/feed")).body.groups[0].code }))
  await ok(ann.call("POST", "/me", { showsWorking: true }))
  await ok(ann.call("PUT", "/presence", { running: 600, paused: false, tag: "chem" }))
  const share = async (who, session, to) => {
    // The lengths a phone sends are not whole numbers.
    const made = await ok(who.call("POST", "/shares", { session, tag: "chem", length: 5040.25, startedAt: 1797900000123.5, day: "2026-12-21", videoBytes: 5, stillBytes: 5, friends: [], groups: [], ...to }))
    for (const p of ["video", "still"]) {
      const r = await fetch(made[p].url, { method: "PUT", headers: { "Content-Type": made[p].headers["Content-Type"] }, body: "hello" })
      if (!r.ok) throw new Error(await r.text())
    }
    await ok(who.call("POST", `/shares/${made.id}/ready`))
    return made
  }
  const made = await share(ann, "a".repeat(15), { friends: [ben.id], groups: [group.id] })
  await share(ben, "b".repeat(15), { friends: [ann.id] })
  await ok(ben.call("POST", `/shares/${made.id}/kudos`)); await ok(ben.call("POST", "/nudges", { to: ann.id }))
  const files = {
    me: await ok(ben.call("GET", "/me")), feedAnn: await ok(ann.call("GET", "/feed")), feedBen: await ok(ben.call("GET", "/feed")),
    links: await ok(ben.call("GET", `/shares/${made.id}/links`)), made,
    again: await ok(ann.call("POST", "/shares", { session: "a".repeat(15), tag: "x", length: 5040.25, startedAt: 1, day: "2026-12-21", videoBytes: 5, stillBytes: 5, friends: [ben.id], groups: [] })),
  }
  for (const [name, body] of Object.entries(files)) writeFileSync(path.join(dir, name + ".json"), JSON.stringify(body))
  copyFileSync(path.join(root, "ios/App/People/Feed.swift"), path.join(dir, "Feed.swift"))
  writeFileSync(path.join(dir, "main.swift"), `
import Foundation
func read<T: Decodable>(_ name: String, _: T.Type) throws -> T {
    do { return try JSONDecoder().decode(T.self, from: Data(contentsOf: URL(fileURLWithPath: name + ".json"))) }
    catch { print("cannot read \\(name): \\(error)"); exit(1) }
}
struct Slot: Decodable { let url: URL; let headers: [String: String] }
struct Answer: Decodable { let id: String; let ready: Bool; let video: Slot?; let still: Slot? } // as in Uploader.swift
let me = try read("me", Me.self), ann = try read("feedAnn", Feed.self), ben = try read("feedBen", Feed.self)
let made = try read("made", Answer.self), again = try read("again", Answer.self)
_ = try read("links", Links.self)
precondition(me.username == "ben" && me.blocked.map(\\.username) == ["dan"] && me.usedBytes == 10)
precondition(ann.friends.map(\\.username) == ["ben"] && ann.nudges.count == 1 && ann.kudos.count == 1 && ann.mine.count == 1 && ann.shares.count == 1)
precondition(ann.mine[0].session == String(repeating: "a", count: 15) && ann.mine[0].friends.count == 1 && ann.mine[0].kudos == 1)
precondition(ben.asking.map(\\.username) == ["cat"] && ben.working.first?.tag == "chem" && ben.groups[0].members.count == 2)
precondition(ben.shares[0].gaveKudos && ben.shares[0].ready && ben.shares[0].length == 5040)
precondition(made.video != nil && made.still != nil && !made.ready && again.ready && again.id == made.id)
print("the app can read every answer")
`)
  code = spawnSync("docker", ["run", "--rm", "--user", `${process.getuid()}:${process.getgid()}`, "-e", "HOME=/tmp", "-v", `${dir}:/w`, "-w", "/w",
    "proveit-swift:6.3", "sh", "-c", "swiftc -o check Feed.swift main.swift && ./check"], { stdio: "inherit" }).status
} finally { await w.stop() }
process.exit(code)
