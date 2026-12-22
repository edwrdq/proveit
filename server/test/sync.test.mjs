// The rules of syncing as written in README.md, with two phones that have their
// own clocks, and backups.
import assert from "node:assert/strict"
import { execFileSync } from "node:child_process"
import { mkdtempSync, rmSync } from "node:fs"
import os from "node:os"
import path from "node:path"
import { after, before, test } from "node:test"
import { world } from "./world.mjs"

let w, ann, dan
before(async () => { w = await world(); [ann, dan] = await Promise.all([w.person("ann"), w.person("dan")]) })
after(() => w?.stop())

let n = 0
const id = () => String(++n).padStart(15, "a")
const rows = "/api/collections/records/records"

/** A phone in a few lines: a local copy, what it has not sent yet, and a cursor. */
class Phone {
  constructor(who, clock = 0) { Object.assign(this, { who, clock, local: new Map(), unsent: new Set(), cursor: "" }) }
  set(key, body, deleted = false) { this.local.set(key, { body, deleted, changedAt: Date.now() + this.clock }); this.unsent.add(key) }
  async sync() {
    for (const key of [...this.unsent]) {
      const row = { id: key, owner: this.who.id, kind: "session", ...this.local.get(key) }
      const res = await this.who.call("PATCH", `${rows}/${key}`, row)
      if (res.status === 404) assert.equal((await this.who.call("POST", rows, row)).status, 200)
      else assert.equal(res.status, 200)
      this.unsent.delete(key)
    }
    const from = this.cursor && new Date(new Date(this.cursor.replace(" ", "T")) - 60_000).toISOString().replace("T", " ")
    for (let page = 1; ; page++) {
      const q = new URLSearchParams({ sort: "updated,id", perPage: "200", page, skipTotal: "1", ...(from && { filter: `updated>='${from}'` }) })
      const { items } = (await this.who.call("GET", `${rows}?${q}`)).body
      for (const r of items) {
        if (!this.unsent.has(r.id)) this.local.set(r.id, { body: r.body, deleted: r.deleted, changedAt: r.changedAt })
        if (r.updated > this.cursor) this.cursor = r.updated
      }
      if (items.length < 200) break
    }
  }
  get(key) { const r = this.local.get(key); return r && !r.deleted ? r.body : undefined }
}

test("offline edits, conflicts, deletes and a wrong clock", async () => {
  const a = new Phone(ann), b = new Phone(ann, -400 * 24 * 3600e3) // b believes it is last year
  const x = id(), y = id()
  a.set(x, { tag: "chem" }); a.set(y, { tag: "essay" })
  await a.sync(); await b.sync()
  assert.deepEqual([b.get(x), b.get(y)], [{ tag: "chem" }, { tag: "essay" }])

  // Both edit x offline. The last to reach the server wins, whatever the clocks say.
  a.set(x, { tag: "from a" }); b.set(x, { tag: "from b" })
  await a.sync(); await b.sync(); await a.sync()
  assert.deepEqual([a.get(x), b.get(x)], [{ tag: "from b" }, { tag: "from b" }])

  b.set(y, null, true)
  await b.sync(); await a.sync()
  assert.equal(a.get(y), undefined)
  a.set(y, { tag: "back" }) // changed after the delete, so it lives again
  await a.sync(); await b.sync()
  assert.deepEqual(b.get(y), { tag: "back" })
  const late = new Phone(ann, 9e10); await late.sync()
  assert.deepEqual([late.get(x), late.get(y)], [{ tag: "from b" }, { tag: "back" }])
})

test("one account cannot read, change, take or delete another's records", async () => {
  const mine = id(), row = { id: mine, owner: ann.id, kind: "tag", body: { name: "secret" } }
  assert.equal((await ann.call("POST", rows, row)).status, 200)
  assert.equal((await dan.call("GET", rows)).body.items.length, 0)
  assert.equal((await dan.call("GET", `${rows}?filter=(owner='${ann.id}')`)).body.items.length, 0)
  assert.equal((await dan.call("GET", `${rows}/${mine}`)).status, 404)
  assert.equal((await dan.call("PATCH", `${rows}/${mine}`, { owner: dan.id })).status, 404)
  assert.equal((await dan.call("DELETE", `${rows}/${mine}`)).status, 403)
  assert.equal((await ann.call("DELETE", `${rows}/${mine}`)).status, 403)
  assert.equal((await dan.call("POST", rows, { ...row, id: id() })).status, 400) // in her name
  assert.equal((await ann.call("PATCH", `${rows}/${mine}`, { owner: dan.id })).status, 404) // giving it away
  assert.equal((await w.call(null, "GET", rows)).body.items.length, 0)
  assert.equal((await dan.call("GET", `/api/collections/users/records/${ann.id}`)).status, 404)
  assert.equal((await dan.call("GET", "/export")).body.records.length, 0)
  // Nobody hears of it live, either: realtime uses the same rules.
})

test("a backup in storage brings everything back on an empty server", async () => {
  const admin = await w.admin(), key = id()
  await ann.call("POST", rows, { id: key, owner: ann.id, kind: "tag", body: { name: "kept" } })
  assert.equal((await w.call(admin, "POST", "/api/backups", { name: "test.zip" })).status, 204)
  assert.deepEqual((await w.s3.list("backups")).filter((f) => f.endsWith(".zip")), ["test.zip"])
  const list = (await w.call(admin, "GET", "/api/settings")).body.backups
  assert.ok(list.cron && list.s3.enabled, "no daily backup")

  // The steps from README.md: fetch the file, unpack it as pb_data, start.
  const { token } = (await w.call(admin, "POST", "/api/files/token")).body, dir = mkdtempSync(path.join(os.tmpdir(), "restore-"))
  try {
    execFileSync("curl", ["-sf", "-o", `${dir}/test.zip`, `${w.url}/api/backups/test.zip?token=${token}`])
    await w.stopServer()
    rmSync(`${w.dir}/pb_data`, { recursive: true })
    execFileSync("unzip", ["-q", `${dir}/test.zip`, "-d", `${w.dir}/pb_data`])
    await w.start()
  } finally { rmSync(dir, { recursive: true }) }
  assert.deepEqual((await ann.call("GET", `${rows}/${key}`)).body.body, { name: "kept" })
})
