/// <reference path="../pb_data/types.d.ts" />
// Studying together: at most one room for each group. Everybody in it starts at
// the same moment, by the server's clock.
migrate((app) => {
  const id = (name) => app.findCollectionByNameOrId(name).id
  const link = (name, to) => ({ name, type: "relation", collectionId: id(to), maxSelect: 1, required: true, cascadeDelete: true })
  const created = { name: "created", type: "autodate", onCreate: true }
  app.save(new Collection({ type: "base", name: "rooms", fields: [
    link("group", "groups"),
    { name: "mode", type: "select", values: ["timer", "pomodoro"], maxSelect: 1, required: true },
    { name: "work", type: "number" }, // minutes
    { name: "rest", type: "number" },
    { name: "startsAt", type: "number" }, // milliseconds since 1970, or 0 while waiting
    created,
  ], indexes: ["CREATE UNIQUE INDEX idx_rooms ON rooms (`group`)"] }))
  app.save(new Collection({ type: "base", name: "seats", fields: [
    link("room", "rooms"), link("user", "users"),
    { name: "seen", type: "number" }, // when the phone last asked
    created,
  ], indexes: ["CREATE UNIQUE INDEX idx_seats ON seats (room, user)"] }))
}, (app) => {
  for (const name of ["seats", "rooms"]) app.delete(app.findCollectionByNameOrId(name))
})
