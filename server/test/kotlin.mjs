// Starts a server with one account and runs the sync code of the Android, Linux
// and Windows apps against it.
import { spawn } from "node:child_process"
import path from "node:path"
import { world } from "./world.mjs"
const w = await world()
let code = 1
try {
  const ann = await w.person("ann"), ben = await w.person("ben")
  // Not spawnSync: the server and its storage need this program to keep reading.
  const tests = spawn("./gradlew", ["-q", ":core:test", "--rerun", "--tests", "*RealServer*"], {
    cwd: path.join(import.meta.dirname, "../../kotlin"), stdio: "inherit", env: { ...process.env, PROVEIT_TEST_SERVER: w.url, PROVEIT_TEST_TOKEN: ann.token, PROVEIT_TEST_TOKEN2: ben.token },
  })
  code = await new Promise((done) => tests.once("exit", done))
} finally { if (code) console.error(w.log().split("\n").slice(-12).join("\n")); await w.stop() }
process.exit(code)
