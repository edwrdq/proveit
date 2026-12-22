package proveit.android

import android.content.Intent
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import proveit.*
import proveit.ui.Choice
import proveit.ui.Files
import proveit.ui.Page

/*
 * Fills the app with made-up sessions to photograph every screen:
 *     adb shell am start -S -n io.github.edwrdq.proveit/proveit.android.MainActivity -e demo history
 * scripts/android-screenshots does it. The pictures come from design/screens/images,
 * pushed to the app's folder. Not in release builds.
 */
var demoStill = false; private set
var demoDim = false; private set

fun demo(app: App, intent: Intent) {
    val name = intent.getStringExtra("demo") ?: return
    demoStill = true; demoDim = name == "dimmed"
    val images = app.getExternalFilesDir("demo")!!
    val files = Files(app.cacheDir.resolve("demo").apply { deleteRecursively(); mkdirs() })
    val store = Store(BundledSQLiteDriver(), files.database.path)
    val zone = ZoneId.systemDefault(); val today = LocalDate.now(zone); val now = System.currentTimeMillis()
    val tags = listOf("chem", "compiler", "reading", "essay").mapIndexed { i, tag -> store.addTag(tag, now + i)!!.id }
    fun add(day: LocalDate, minutes: Int, tag: Int, still: String): Session {
        val start = day.atTime(LocalTime.of(9, 0)).atZone(zone).toInstant().toEpochMilli()
        val s = Session(tags[tag], Plan.stopwatch, start, zone).let { it.copy(endedAt = start + minutes * 60_000L, lastSeenAt = start + minutes * 60_000L) }
        store.save(s, now)
        files.folder(s.id).mkdirs()
        images.resolve("$still.png").copyTo(files.still(s.id)); images.resolve("clip.mp4").takeIf(File::exists)?.copyTo(files.video(s.id))
        return s
    }
    // The week of the design: monday to sunday, last week, and a busy month before it.
    val monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).minusWeeks(1)
    val last = listOf(Triple(0L, 125, "d_mon"), Triple(1L, 50, "d_tue"), Triple(3L, 190, "d_thu"), Triple(4L, 75, "d_fri"), Triple(6L, 84, "d_clip")).map { (d, m, still) -> add(monday.plusDays(d), m, 0, still) }.last()
    for (d in 1L..32L) if (d % 3 != 0L) add(monday.minusDays(d), 30 + (d * d % 170).toInt(), 3, listOf("d_mon", "d_tue", "d_thu")[(d % 3).toInt()])

    val model = Model(app, files, store).also { app.model = it }
    model.choose(Choice(tag = tags[0]))
    val edwrdq = Person("me", "edwrdq"); val ann = Person("ann", "ann"); val ben = Person("ben", "ben"); val cat = Person("cat", "cat")
    fun share(id: String, by: Person, minutes: Int, tag: String, kudos: Boolean = false) = Feed.Share(id, by, if (by == edwrdq) last.id else null, last.startedAt.toDouble(), last.day, minutes * 60.0, tag, true, 2, kudos, listOf("ann").filter { by == edwrdq }, listOf("g"))
    val room = Room("r", Plan.Mode.TIMER, 50, 0, false, here = true, people = listOf(edwrdq, ann, cat))
    val feed = Feed(listOf(ann, ben, cat), listOf(Person("dan", "dan")), emptyList(), listOf(Feed.Group("g", "library", "me", "k7mq2xwa", listOf(edwrdq, ann, cat))),
        listOf(Feed.Working(ann, "chem", false, 5040.0), Feed.Working(cat, "", true, 1500.0)),
        listOf(share("s1", ben, 190, "essay", true), share("s2", ann, 84, "chem"), share("s3", cat, 50, "reading")), listOf(share("s4", edwrdq, 84, "chem")))
    if (name != "signin") model.people.pretend(Me("me", "edwrdq", "edwrdq@example.com", "p4xk9rtm", true, false, 42e6, 500e6, emptyList()), feed,
        mapOf("s1" to "d_mon", "s2" to "d_tue", "s3" to "d_thu", "s4" to "d_clip").mapValues { images.resolve("${it.value}.png").readBytes() })
    when (name) {
        "history", "month", "all" -> { model.history(); if (name == "history") model.offset = -1; if (name != "history") model.period = if (name == "month") Period.MONTH else Period.ALL }
        "day" -> { model.history(); model.open(LocalDate.parse(last.day)) }
        "finished" -> model.show(Page.Finished(last))
        "card" -> model.go(Page.Card(last))
        "leftover" -> model.show(Page.Leftover(last))
        "recording", "dimmed" -> model.show(Page.Recording, proveit.ui.Face("1", "24", "chem"))
        "long" -> model.show(Page.Recording, proveit.ui.Face("12", "08", "a rather long tag name", paused = true))
        "look" -> model.go(Page.Look)
        "remind" -> { model.remind(Reminder(setOf(2, 4, 6))); model.go(Page.Remind) }
        "friends", "signin" -> model.friends()
        "add" -> model.go(Page.AddFriend)
        "newgroup" -> model.go(Page.NewGroup)
        "someone" -> model.go(Page.Someone("ben"))
        "group" -> model.go(Page.Group("g"))
        "shared" -> model.go(Page.Shared("s1"))
        "me" -> model.go(Page.Settings)
        "audience" -> model.go(Page.Audience(last))
        "report" -> model.go(Page.Report("ben", null))
        "together" -> model.go(Page.Together("g"))
        "waiting" -> { model.people.together.pretend("g", room); model.show(Page.Waiting("g")) }
        "countdown" -> { model.people.together.pretend("g", room, now + 3_000_000); model.show(Page.Countdown) }
        "news" -> model.people.news = listOf("ann") to listOf("ben", "cat")
    }
}
