// Starts a server with one account and runs the sync code of the Android, Linux
// and Windows apps against it.
import { spawnSync } from "node:child_process"
import path from "node:path"
import { world } from "./world.mjs"
const w = await world()
let code = 1
try {
  const ann = await w.person("ann")
  code = spawnSync("./gradlew", ["-q", ":core:test", "--rerun", "--tests", "*RealServer*"], {
    cwd: path.join(import.meta.dirname, "../../kotlin"), stdio: "inherit", env: { ...process.env, PROVEIT_TEST_SERVER: w.url, PROVEIT_TEST_TOKEN: ann.token },
  }).status
} finally { await w.stop() }
process.exit(code)
