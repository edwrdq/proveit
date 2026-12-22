/// <reference path="../pb_data/types.d.ts" />
// Rooms without a timer: everybody films, for as long as they like.
migrate((app) => {
  const rooms = app.findCollectionByNameOrId("rooms")
  rooms.fields.getByName("mode").values = ["stopwatch", "timer", "pomodoro"]
  app.save(rooms)
}, (app) => {
  const rooms = app.findCollectionByNameOrId("rooms")
  for (const r of app.findRecordsByFilter("rooms", "mode = 'stopwatch'")) app.delete(r)
  rooms.fields.getByName("mode").values = ["timer", "pomodoro"]
  app.save(rooms)
})
