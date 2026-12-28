package dev.finnly.app

import androidx.test.platform.app.InstrumentationRegistry
import dev.finnly.engine.BackupKey
import dev.finnly.engine.InvalidSetup
import dev.finnly.engine.Kind
import dev.finnly.engine.Sealed
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

private const val SETUP = """{"format":"bank-sms-setup","version":1,"banks":{"NORTHB":"North Bank","SOUTHB":"South Bank"},
"accounts":{"A1":{"name":"Savings","bank":"NORTHB","digits":"7391"},"A2":{"name":"Second","bank":"SOUTHB","digits":"5566"}},
"rules":[{"name":"out","account":"A1","type":"Spend","all":["{A1} debited for {AMT}"]},{"name":"in","account":"A2","type":"Money in","all":["{A2} credited"]}],"merchant":["at (.+?)\\."]}"""

class BackupTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as FinnlyApp

    @Before fun start() {
        check(app.packageName.endsWith(".test"))
        app.store.writableDatabase.apply { execSQL("DELETE FROM transactions"); execSQL("DELETE FROM tags WHERE id > 9") }
        app.importSetup(SETUP); app.monthlyLimit = 2000000; app.reminderTime = LocalTime.of(20, 30)
        app.backupKey = BackupKey.from("test password", rounds = 1000)
        fun sms(sender: String, body: String) = app.receive(sender, body, LocalDateTime.now(), true)
        sms("AX-NORTHB-S", "Acct XX7391 debited for Rs 120 at Caf\u00e9 \"\u20b9\"."); sms("AX-NORTHB-S", "Acct XX7391 debited for Rs 500 at Me."); sms("AX-SOUTHB-S", "Acct XX5566 credited with Rs 500 at Me.")
        app.store.save(null, Details(Kind.SPEND, 4000, LocalDate.now(), "Tea", CASH, setOf(1, app.store.addLabel("goa trip")), "note", true), true)
    }
    @Test fun restoresEverythingFromTheFileOnThePhone() {
        val rows = app.store.all(); val labels = app.store.labels(); assertEquals(4, rows.size); assertEquals(2, rows.count { it.pair != null })
        assertTrue(Backup.save(app)); assertTrue(Backup.save(app)) // the second replaces the first
        val today = File("/sdcard/${Backup.folder(app)}").listFiles()!!.filter { "${LocalDate.now()}" in it.name }; assertEquals("$today", 1, today.size)
        val file = today.single().readText(); assertFalse(listOf("7391", "debited", "goa trip", "Savings").any { it in file })
        app.store.writableDatabase.apply { execSQL("DELETE FROM transactions"); execSQL("DELETE FROM tags") }; app.monthlyLimit = null; app.reminderTime = null
        assertNull(Backup.restore(app, file, "wrong password")); assertEquals(0, app.store.all().size); assertEquals(4, Backup.restore(app, file, "test password"))
        assertEquals(rows, app.store.all()); assertEquals(labels, app.store.labels()); assertEquals(2000000L, app.monthlyLimit); assertEquals(LocalTime.of(20, 30), app.reminderTime)
        assertTrue(app.store.save(null, rows.first { it.manual }.details, true) > rows.maxOf { it.id })
    }

    @Test fun keepsOneFileADayAfterAReinstallAndSevenDaysInAll() {
        val files = android.provider.MediaStore.Files.getContentUri("external_primary"); val folder = File("/sdcard/${Backup.folder(app)}")
        fun make(name: String) = app.contentResolver.insert(files, android.content.ContentValues().apply { put("_display_name", name); put("mime_type", "application/json"); put("relative_path", Backup.folder(app)) })!!
            .let { uri -> app.contentResolver.openOutputStream(uri)!!.use { it.write(1) } }
        app.contentResolver.delete(files, "relative_path=? AND owner_package_name=?", arrayOf(Backup.folder(app) + "/", app.packageName))
        make("finly-${LocalDate.now()} (1).json"); (1L..9L).forEach { make("finly-${LocalDate.now().minusDays(it)}.json") }
        repeat(3) { assertTrue(Backup.save(app)) }
        val names = folder.listFiles()!!.map { it.name }.filter { it.startsWith("finly-2") }.sorted()
        assertEquals((6L downTo 1L).map { "finly-${LocalDate.now().minusDays(it)}.json" } + "finly-${LocalDate.now()} (1).json", names)
    }

    @Test fun nothingReadableIsEverLeftOnThePhone() {
        val files = android.provider.MediaStore.Files.getContentUri("external_primary"); val folder = File("/sdcard/${Backup.folder(app)}")
        app.contentResolver.delete(files, "relative_path=? AND owner_package_name=?", arrayOf(Backup.folder(app) + "/", app.packageName))
        app.backupKey = null; assertFalse(Backup.save(app)); assertThrows(InvalidSetup::class.java) { Backup.restore(app, Backup.text(app)) }
        val old = app.contentResolver.insert(files, android.content.ContentValues().apply { put("_display_name", "finly-2026-12-01.json"); put("mime_type", "application/json"); put("relative_path", Backup.folder(app)) })!!
        app.contentResolver.openOutputStream(old)!!.use { it.write(Backup.text(app).toByteArray()) }
        assertTrue(Backup.setPassword(app, "a new password"))
        val left = folder.listFiles()!!.toList(); assertEquals(listOf("finly-${LocalDate.now()}.json"), left.map { it.name }); assertTrue(Sealed.isSealed(left.single().readText()))
        val key = app.backupKey; app.backupKey = null; app.store.writableDatabase.execSQL("DELETE FROM transactions")
        app.backupKey = key; assertEquals(4, Backup.restore(app, left.single().readText(), "a new password"))
    }

    @Test fun aBadFileChangesNothing() {
        val rows = app.store.all(); val good = Backup.text(app)
        fun broken(change: (JSONObject) -> Unit) = JSONObject(good).also(change).toString()
        val bad = listOf("hello", "{}", SETUP, good.dropLast(200), broken { it.put("database", 99) }, broken { it.getJSONObject("tables").remove("tags") },
            broken { it.getJSONObject("tables").getJSONArray("transactions").getJSONObject(1).put("kind", "WHAT") }, broken { it.getJSONObject("tables").getJSONArray("transactions").getJSONObject(0).put("x) --", 1) },
            broken { it.getJSONObject("tables").getJSONArray("transaction_tags").getJSONObject(0).put("tag_id", 999) })
        bad.forEachIndexed { i, b -> assertThrows("file $i", InvalidSetup::class.java) { Backup.restore(app, b) }; assertEquals("file $i", rows, app.store.all()); assertEquals(2000000L, app.monthlyLimit) }
    }
}
