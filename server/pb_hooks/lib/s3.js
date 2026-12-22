// Signs links for any S3-compatible storage (AWS Signature Version 4, query form).
// PocketBase's own hs256() takes text keys only, and signing needs binary ones.

const K = [], H0 = []
;(() => { // the constants of SHA-256: fractions of the roots of the first primes
  const frac = (x) => ((x - Math.floor(x)) * 0x100000000) | 0
  for (let n = 2; K.length < 64; n++) {
    let prime = true
    for (let d = 2; d * d <= n; d++) if (n % d === 0) { prime = false; break }
    if (!prime) continue
    if (H0.length < 8) H0.push(frac(Math.pow(n, 1 / 2)))
    K.push(frac(Math.pow(n, 1 / 3)))
  }
})()

function bytes(text) {
  const out = []
  for (const c of unescape(encodeURIComponent(text))) out.push(c.charCodeAt(0))
  return out
}

function sha256(msg) {
  const m = msg.slice(), bits = msg.length * 8, h = H0.slice(), w = new Array(64)
  m.push(0x80)
  while (m.length % 64 !== 56) m.push(0)
  for (let i = 7; i >= 0; i--) m.push(Math.floor(bits / Math.pow(256, i)) & 255)
  const r = (x, n) => (x >>> n) | (x << (32 - n))
  for (let p = 0; p < m.length; p += 64) {
    for (let i = 0; i < 16; i++) w[i] = (m[p + 4 * i] << 24) | (m[p + 4 * i + 1] << 16) | (m[p + 4 * i + 2] << 8) | m[p + 4 * i + 3]
    for (let i = 16; i < 64; i++) {
      const a = w[i - 15], b = w[i - 2]
      w[i] = (w[i - 16] + (r(a, 7) ^ r(a, 18) ^ (a >>> 3)) + w[i - 7] + (r(b, 17) ^ r(b, 19) ^ (b >>> 10))) | 0
    }
    let [a, b, c, d, e, f, g, k] = h
    for (let i = 0; i < 64; i++) {
      const t1 = (k + (r(e, 6) ^ r(e, 11) ^ r(e, 25)) + ((e & f) ^ (~e & g)) + K[i] + w[i]) | 0
      const t2 = ((r(a, 2) ^ r(a, 13) ^ r(a, 22)) + ((a & b) ^ (a & c) ^ (b & c))) | 0
      k = g; g = f; f = e; e = (d + t1) | 0; d = c; c = b; b = a; a = (t1 + t2) | 0
    }
    ;[a, b, c, d, e, f, g, k].forEach((v, i) => { h[i] = (h[i] + v) | 0 })
  }
  const out = []
  for (const v of h) out.push((v >>> 24) & 255, (v >>> 16) & 255, (v >>> 8) & 255, v & 255)
  return out
}

function hmac(key, text) {
  let k = key.length > 64 ? sha256(key) : key.slice()
  while (k.length < 64) k.push(0)
  return sha256(k.map((b) => b ^ 0x5c).concat(sha256(k.map((b) => b ^ 0x36).concat(bytes(text)))))
}

const hex = (list) => list.map((b) => (b < 16 ? "0" : "") + b.toString(16)).join("")
const enc = (s) => encodeURIComponent(s).replace(/[!'()*]/g, (c) => "%" + c.charCodeAt(0).toString(16).toUpperCase())

/** A link that allows one method on one file for some seconds. `headers` must be sent exactly as given. */
function link(method, key, seconds, headers = {}) {
  const env = (n) => $os.getenv("S3_" + n)
  const endpoint = env("ENDPOINT").replace(/\/$/, "")
  const host = endpoint.replace(/^https?:\/\//, "")
  const region = env("REGION") || "auto"
  const now = new Date().toISOString().replace(/[-:]|\.\d+/g, "") // 20261221T140000Z
  const scope = `${now.slice(0, 8)}/${region}/s3/aws4_request`
  const all = { host }
  for (const h in headers) all[h.toLowerCase()] = String(headers[h])
  const names = Object.keys(all).sort()
  const path = `/${enc(env("BUCKET"))}/${key.split("/").map(enc).join("/")}`
  const query = [
    ["X-Amz-Algorithm", "AWS4-HMAC-SHA256"], ["X-Amz-Credential", `${env("ACCESS_KEY")}/${scope}`],
    ["X-Amz-Date", now], ["X-Amz-Expires", String(seconds)], ["X-Amz-SignedHeaders", names.join(";")],
  ].map(([k, v]) => `${enc(k)}=${enc(v)}`).sort().join("&")
  const canonical = [method, path, query, names.map((n) => `${n}:${all[n]}\n`).join(""), names.join(";"), "UNSIGNED-PAYLOAD"].join("\n")
  let k = hmac(bytes("AWS4" + env("SECRET_KEY")), now.slice(0, 8))
  for (const part of [region, "s3", "aws4_request"]) k = hmac(k, part)
  const signature = hex(hmac(k, ["AWS4-HMAC-SHA256", now, scope, hex(sha256(bytes(canonical)))].join("\n")))
  return `${endpoint}${path}?${query}&X-Amz-Signature=${signature}`
}

/** The size of a file in storage, or -1 if it is not there. */
function size(key) {
  const res = $http.send({ method: "HEAD", url: link("HEAD", key, 60), timeout: 20 })
  if (res.statusCode !== 200) return -1
  const length = res.headers["Content-Length"]
  return length ? parseInt(length[0]) : -1
}

function remove(key) {
  const code = $http.send({ method: "DELETE", url: link("DELETE", key, 60), timeout: 20 }).statusCode
  return code === 204 || code === 200 || code === 404
}

module.exports = { link, size, remove }
