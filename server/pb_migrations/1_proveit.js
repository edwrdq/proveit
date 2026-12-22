/// <reference path="../pb_data/types.d.ts" />
// The database. Described for other apps in README.md.
// Collections with every rule set to null can only be reached through the routes
// in pb_hooks/, which do the permission checks in one place.
migrate((app) => {
  const users = app.findCollectionByNameOrId("users")
  users.fields.removeByName("name")
  users.fields.removeByName("avatar")
  users.fields.add(
    // Empty until the person picks one.
    new TextField({ name: "username", max: 20, pattern: "^[a-z0-9_]{3,20}$" }),
    new TextField({ name: "code", max: 8, hidden: true }), // the friend code
    new BoolField({ name: "showsWorking" }),
    new BoolField({ name: "refusesNudges" }),
    new BoolField({ name: "suspended", hidden: true }),
  )
  users.indexes = users.indexes.concat([
    "CREATE UNIQUE INDEX idx_users_username ON users (username) WHERE username != ''",
    "CREATE UNIQUE INDEX idx_users_code ON users (code) WHERE code != ''",
  ])
  users.listRule = users.createRule = users.updateRule = users.deleteRule = users.manageRule = null
  users.viewRule = "id = @request.auth.id"
  users.authRule = "suspended = false"
  users.passwordAuth.enabled = false
  users.oauth2.enabled = false
  users.mfa.enabled = false
  users.otp.enabled = true
  users.otp.length = 8
  users.otp.duration = 600
  users.otp.emailTemplate.subject = "{OTP} is your proveit code"
  users.otp.emailTemplate.body = "<p>{OTP}</p><p>It works once, for 10 minutes. If you did not ask for it, ignore this email.</p>"
  users.authAlert.enabled = false
  users.authToken.duration = 60 * 60 * 24 * 90
  app.save(users)

  const user = (name, more) => ({
    name, type: "relation", collectionId: users.id, maxSelect: 1, required: true, cascadeDelete: true, ...more,
  })
  const created = { name: "created", type: "autodate", onCreate: true }
  const updated = { name: "updated", type: "autodate", onCreate: true, onUpdate: true }
  const make = (name, fields, indexes = [], rules = {}) => {
    const c = new Collection({ type: "base", name, fields: [...fields, created, updated], indexes, ...rules })
    app.save(c)
    return c
  }

  // Synced sessions and tags, one row each. Only the owner can reach them.
  make("records", [
    user("owner"),
    { name: "kind", type: "select", values: ["session", "tag"], maxSelect: 1, required: true },
    { name: "body", type: "json", maxSize: 20000 },
    { name: "changedAt", type: "number" }, // the phone's clock, for information only
    { name: "deleted", type: "bool" },
  ], ["CREATE INDEX idx_records_pull ON records (owner, updated, id)"], {
    listRule: "owner = @request.auth.id",
    viewRule: "owner = @request.auth.id",
    createRule: "@request.auth.id != '' && owner = @request.auth.id",
    // The owner before the change and after it.
    updateRule: "owner = @request.auth.id && (@request.body.owner:isset = false || @request.body.owner = @request.auth.id)",
    deleteRule: null, // deleting is setting `deleted`, so that other devices hear of it
  })

  make("friendships", [user("from"), user("to"), { name: "accepted", type: "bool" }],
    ["CREATE UNIQUE INDEX idx_friendships ON friendships (`from`, `to`)", "CREATE INDEX idx_friendships_to ON friendships (`to`)"])
  make("blocks", [user("by"), user("who")], ["CREATE UNIQUE INDEX idx_blocks ON blocks (`by`, who)"])

  const groups = make("groups", [
    user("owner"),
    { name: "name", type: "text", required: true, max: 40 },
    { name: "code", type: "text", required: true, max: 8, hidden: true },
  ], ["CREATE UNIQUE INDEX idx_groups_code ON groups (code)"])
  make("members", [
    { name: "group", type: "relation", collectionId: groups.id, maxSelect: 1, required: true, cascadeDelete: true },
    user("user"),
  ], ["CREATE UNIQUE INDEX idx_members ON members (`group`, user)", "CREATE INDEX idx_members_user ON members (user)"])

  const shares = make("shares", [
    user("owner"),
    { name: "session", type: "text", required: true, max: 15 }, // the id in `records`
    { name: "startedAt", type: "number" },
    { name: "day", type: "text", max: 10 },
    { name: "length", type: "number" }, // seconds
    { name: "tag", type: "text", max: 40 },
    user("friends", { maxSelect: 500, required: false, cascadeDelete: false }),
    { name: "groups", type: "relation", collectionId: groups.id, maxSelect: 100, cascadeDelete: false },
    { name: "key", type: "text", required: true, max: 60, hidden: true }, // folder in storage
    { name: "videoBytes", type: "number" },
    { name: "stillBytes", type: "number" },
    { name: "ready", type: "bool" }, // both files have arrived
    { name: "hidden", type: "bool" }, // taken down after a report
  ], ["CREATE UNIQUE INDEX idx_shares ON shares (owner, session)", "CREATE INDEX idx_shares_created ON shares (created)"])

  make("kudos", [
    { name: "share", type: "relation", collectionId: shares.id, maxSelect: 1, required: true, cascadeDelete: true },
    user("from"),
    { name: "seen", type: "bool" },
  ], ["CREATE UNIQUE INDEX idx_kudos ON kudos (share, `from`)"])
  make("nudges", [user("from"), user("to"), { name: "seen", type: "bool" }], ["CREATE INDEX idx_nudges ON nudges (`to`, `from`, created)"])

  // Who is working now. `zero` is when the clock would have read 0:00, in server
  // time, so a phone with a wrong clock does no harm.
  make("presence", [
    user("user"),
    { name: "tag", type: "text", max: 40 },
    { name: "zero", type: "number" },
    { name: "pausedAt", type: "number" }, // seconds on the clock while paused, or -1
    { name: "expires", type: "number" },
  ], ["CREATE UNIQUE INDEX idx_presence ON presence (user)"])

  make("reports", [
    user("by", { required: false, cascadeDelete: false }),
    user("about", { required: false, cascadeDelete: false }),
    { name: "share", type: "relation", collectionId: shares.id, maxSelect: 1, cascadeDelete: false },
    { name: "reason", type: "text", max: 500 },
    { name: "action", type: "select", maxSelect: 1, values: ["nothing wrong", "remove video", "suspend person"] },
  ])

  // Files that still have to be deleted from storage.
  make("trash", [{ name: "key", type: "text", required: true }, { name: "tries", type: "number" }])
}, (app) => {
  for (const name of ["trash", "reports", "presence", "nudges", "kudos", "shares", "members", "groups", "blocks", "friendships", "records"]) {
    app.delete(app.findCollectionByNameOrId(name))
  }
})
