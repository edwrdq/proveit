// A password for the relay (coturn's use-auth-secret): the name says until when it
// works, and the password is base64(HMAC-SHA1(secret, name)). coturn wants SHA-1,
// which PocketBase does not offer to JavaScript.

/** Both take and give arrays of bytes. */
function sha1(bytes) {
  const m = bytes.concat([0x80]), rol = (x, n) => (x << n) | (x >>> (32 - n))
  while (m.length % 64 !== 56) m.push(0)
  const word = (n) => [n >>> 24, (n >>> 16) & 255, (n >>> 8) & 255, n & 255]
  m.push(...word(Math.floor(bytes.length / 0x20000000)), ...word((bytes.length * 8) >>> 0))
  let h = [0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476, 0xc3d2e1f0]
  for (let i = 0; i < m.length; i += 64) {
    const w = []
    for (let t = 0; t < 80; t++) w.push(t < 16 ? (m[i + 4 * t] << 24) | (m[i + 4 * t + 1] << 16) | (m[i + 4 * t + 2] << 8) | m[i + 4 * t + 3] : rol(w[t - 3] ^ w[t - 8] ^ w[t - 14] ^ w[t - 16], 1))
    let [a, b, c, d, e] = h
    for (let t = 0; t < 80; t++) {
      const [f, k] = t < 20 ? [(b & c) | (~b & d), 0x5a827999] : t < 40 ? [b ^ c ^ d, 0x6ed9eba1] : t < 60 ? [(b & c) | (b & d) | (c & d), 0x8f1bbcdc] : [b ^ c ^ d, 0xca62c1d6]
      ;[a, b, c, d, e] = [(rol(a, 5) + f + e + k + w[t]) | 0, a, rol(b, 30), c, d]
    }
    h = [h[0] + a, h[1] + b, h[2] + c, h[3] + d, h[4] + e].map((x) => x | 0)
  }
  return h.flatMap(word)
}

const ascii = (text) => Array.from(text, (c) => c.charCodeAt(0) & 255)

function hmac(key, text) {
  let k = ascii(key)
  if (k.length > 64) k = sha1(k)
  while (k.length < 64) k.push(0)
  return sha1(k.map((x) => x ^ 0x5c).concat(sha1(k.map((x) => x ^ 0x36).concat(ascii(text)))))
}

function base64(bytes) {
  const abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
  let out = ""
  for (let i = 0; i < bytes.length; i += 3) {
    const n = (bytes[i] << 16) | ((bytes[i + 1] || 0) << 8) | (bytes[i + 2] || 0)
    out += abc[n >> 18] + abc[(n >> 12) & 63] + (i + 1 < bytes.length ? abc[(n >> 6) & 63] : "=") + (i + 2 < bytes.length ? abc[n & 63] : "=")
  }
  return out
}

/** Addresses, name and password for 12 hours, or null on a server without a relay. */
function relay(user, secret, host, now) {
  if (!secret || !host) return null
  const name = `${Math.floor(now / 1000) + 12 * 3600}:${user}`
  return { urls: [`stun:${host}:3478`, `turn:${host}:3478?transport=udp`, `turn:${host}:3478?transport=tcp`], username: name, password: base64(hmac(secret, name)) }
}

module.exports = { relay }
