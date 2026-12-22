/// <reference path="../pb_data/types.d.ts" />
// Voice chat in a room. The sound never comes here: phones only leave each other
// notes on how to connect.
migrate((app) => {
  const seats = app.findCollectionByNameOrId("seats")
  seats.fields.add(new TextField({ name: "call", max: 40 })) // a new one each time somebody turns voice on, empty when off
  seats.fields.add(new BoolField({ name: "muted" }))
  seats.fields.add(new NumberField({ name: "heard" })) // when the phone last asked, for voice
  seats.fields.add(new JSONField({ name: "notes", maxSize: 400000 })) // user id: the note for them
  app.save(seats)
}, (app) => {
  const seats = app.findCollectionByNameOrId("seats")
  for (const name of ["call", "muted", "heard", "notes"]) seats.fields.removeByName(name)
  app.save(seats)
})
