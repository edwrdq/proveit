// Starts everything a test needs on this computer: PocketBase with an empty
// database, S3 storage in Docker, and a mailbox that catches the sign-in codes.
import { spawn, execFileSync } from "node:child_process"
import { mkdtempSync, rmSync, cpSync, existsSync, mkdirSync } from "node:fs"
import net from "node:net"
import os from "node:os"
import path from "node:path"

const here = path.dirname(import.meta.dirname)
export const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const freePort = () => new Promise((r) => { const s = net.createServer().listen(0, "127.0.0.1", () => { const { port } = s.address(); s.close(() => r(port)) }) })

export async function world(env = {}) {
  const pb = process.env.POCKETBASE
  if (!pb || !existsSync(pb)) throw new Error("set POCKETBASE to the pocketbase program")
  const dir = mkdtempSync(path.join(os.tmpdir(), "proveit-test-"))
  const mail = await mailbox()
  const s3 = await storage()
  const port = await freePort(), url = `http://127.0.0.1:${port}`
  const all = {
    ...process.env, PROVEIT_SIGNIN_TRIES: "1000", SMTP_HOST: "127.0.0.1", SMTP_PORT: String(mail.port),
    S3_ENDPOINT: s3.url, S3_REGION: "us-east-1", S3_BUCKET: "proveit", S3_BACKUP_BUCKET: "backups",
    S3_ACCESS_KEY: "tester", S3_SECRET_KEY: "testersecret", ...env,
  }
  const args = [`--dir=${dir}/pb_data`, `--hooksDir=${here}/pb_hooks`, `--migrationsDir=${here}/pb_migrations`]
  execFileSync(pb, ["superuser", "upsert", "admin@example.com", "adminadmin", ...args], { env: all, stdio: "pipe" })
  let log = "", server
  const start = async () => {
    server = spawn(pb, ["serve", `--http=127.0.0.1:${port}`, ...args], { env: all })
    server.stdout.on("data", (d) => (log += d)); server.stderr.on("data", (d) => (log += d))
    for (let i = 0; ; i++) {
      try { if ((await fetch(url + "/api/health")).ok) break } catch {}
      if (i > 100) throw new Error("the server did not start\n" + log)
      await sleep(50)
    }
  }
  await start()

  const call = async (token, method, p, body) => {
    const res = await fetch(url + p, {
      method, headers: { ...(body && { "Content-Type": "application/json" }), ...(token && { Authorization: token }) },
      body: body && JSON.stringify(body),
    })
    const text = await res.text()
    return { status: res.status, body: text ? JSON.parse(text) : null }
  }
  const signIn = async (email) => {
    const asked = await call(null, "POST", "/api/collections/users/request-otp", { email })
    if (asked.status !== 200) throw new Error("request-otp " + JSON.stringify(asked))
    const code = await mail.code(email)
    const got = await call(null, "POST", "/api/collections/users/auth-with-otp", { otpId: asked.body.otpId, password: code })
    if (got.status !== 200) throw new Error("auth-with-otp " + JSON.stringify(got))
    const token = got.body.token, id = got.body.record.id
    return { id, token, email, call: (m, p, b) => call(token, m, p.startsWith("/api") ? p : "/api/proveit" + p, b) }
  }
  const person = async (name) => {
    const p = await signIn(`${name}@example.com`)
    const set = await p.call("POST", "/me", { username: name })
    if (set.status !== 200) throw new Error(JSON.stringify(set))
    p.code = set.body.code
    return p
  }
  const admin = async () => (await call(null, "POST", "/api/collections/_superusers/auth-with-password", { identity: "admin@example.com", password: "adminadmin" })).body.token
  const stopServer = () => new Promise((r) => { server.once("exit", r); server.kill() })
  return {
    url, dir, s3, mail, call, signIn, person, admin, start, stopServer, log: () => log,
    async stop() { await stopServer(); mail.close(); s3.stop(); rmSync(dir, { recursive: true, force: true }) },
  }
}

/** Just enough SMTP to receive. */
async function mailbox() {
  const inbox = []
  const server = net.createServer((c) => {
    let data = false, text = ""
    c.on("error", () => {})
    c.write("220 test\r\n")
    let buffer = ""
    c.on("data", (d) => {
      buffer += d
      for (let i; (i = buffer.indexOf("\r\n")) >= 0;) {
        const line = buffer.slice(0, i); buffer = buffer.slice(i + 2)
        if (data) {
          if (line === ".") { data = false; inbox.push(text); text = ""; c.write("250 ok\r\n") } else text += line + "\n"
        } else if (/^DATA/i.test(line)) { data = true; c.write("354 go\r\n") }
        else if (/^QUIT/i.test(line)) { c.write("221 bye\r\n"); c.end() }
        else c.write("250 ok\r\n")
      }
    })
  })
  await new Promise((r) => server.listen(0, "127.0.0.1", r))
  return {
    inbox, port: server.address().port, close: () => server.close(),
    async code(to) {
      for (let i = 0; i < 100; i++) {
        const at = inbox.findLastIndex((m) => m.toLowerCase().includes(to.toLowerCase()) && /Subject: \d{8}/.test(m))
        if (at >= 0) return inbox.splice(at, 1)[0].match(/Subject: (\d{8})/)[1]
        await sleep(30)
      }
      throw new Error("no mail for " + to)
    },
  }
}

async function storage() {
  const [port, files] = [await freePort(), await freePort()], name = `proveit-test-${port}`
  execFileSync("docker", ["run", "-d", "--rm", "--name", name, "-p", `127.0.0.1:${port}:8333`, "-p", `127.0.0.1:${files}:8888`,
    "-e", "AWS_ACCESS_KEY_ID=tester", "-e", "AWS_SECRET_ACCESS_KEY=testersecret",
    process.env.S3_IMAGE || "chrislusf/seaweedfs:latest", "server", "-dir=/data", "-s3", "-ip.bind=0.0.0.0", "-master.volumeSizeLimitMB=64", "-volume.max=50"], { stdio: "pipe" })
  const url = `http://127.0.0.1:${port}`, filer = `http://127.0.0.1:${files}`
  for (let i = 0; ; i++) {
    try { if ((await fetch(url)).status === 403 && (await fetch(filer + "/", { headers: { Accept: "application/json" } })).ok) break } catch {}
    if (i > 300) throw new Error("storage did not start")
    await sleep(100)
  }
  // The filer is SeaweedFS's back door. Buckets are folders there.
  for (const b of ["proveit", "backups"]) await fetch(`${filer}/buckets/${b}/`, { method: "POST" })
  const list = async (bucket, dir = "") => {
    const res = await fetch(`${filer}/buckets/${bucket}/${dir}?limit=10000`, { headers: { Accept: "application/json" } })
    const out = []
    for (const e of (res.ok && (await res.json()).Entries) || []) {
      const at = dir + e.FullPath.split("/").pop()
      if (e.chunks || e.FileSize || e.Md5) out.push(at); else out.push(...(await list(bucket, at + "/")))
    }
    return out
  }
  return { url, name, list, stop: () => execFileSync("docker", ["rm", "-f", name], { stdio: "pipe" }) }
}
