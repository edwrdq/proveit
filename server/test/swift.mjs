// Starts a server with one account and runs the phone's own sync code against it.
import { spawnSync } from "node:child_process"
import path from "node:path"
import { world } from "./world.mjs"
const w = await world()
let code = 1
try {
  const ann = await w.person("ann")
  code = spawnSync(path.join(import.meta.dirname, "../../scripts/test-core"), ["--filter", "RealServerTests"], {
    stdio: "inherit", env: { ...process.env, PROVEIT_TEST_SERVER: w.url, PROVEIT_TEST_TOKEN: ann.token },
  }).status
} finally { await w.stop() }
process.exit(code)
