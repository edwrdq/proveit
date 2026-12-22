/// <reference path="../pb_data/types.d.ts" />
// A backup is a row in `shares` with `backup` set. Without friends or groups in
// it, only its owner can get at it.
migrate((app) => {
  const shares = app.findCollectionByNameOrId("shares")
  shares.fields.add(new BoolField({ name: "backup" }))
  app.save(shares)
}, (app) => {
  const shares = app.findCollectionByNameOrId("shares")
  shares.fields.removeByName("backup")
  app.save(shares)
})
