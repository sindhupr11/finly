package dev.finnly.app

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.finnly.engine.BackupKey
import dev.finnly.engine.Kind
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

private const val SETUP = """{"format":"bank-sms-setup","version":1,"banks":{"NORTHB":"North Bank","SOUTHB":"South Bank"},
"accounts":{"A1":{"name":"Savings","bank":"NORTHB","digits":"7391"},"A2":{"name":"Second","bank":"SOUTHB","digits":"5566"}},
"rules":[{"name":"out","account":"A1","type":"Spend","all":["{A1} debited for {AMT}"]},{"name":"in","account":"A1","type":"Money in","all":["{A1} credited"]},{"name":"in2","account":"A2","type":"Money in","all":["{A2} credited"]}],
"merchant":["at (.+?)\\."]}"""

/** Taps through the real screens with made-up messages. */
class ReviewTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as FinnlyApp
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private lateinit var screen: ActivityScenario<MainActivity>

    @Before fun start() {
        check(app.packageName.endsWith(".test")) { "These tests clear all data, so they only run in the test app" }
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.RECEIVE_SMS)
        app.store.writableDatabase.apply {
            execSQL("DELETE FROM transactions"); execSQL("DELETE FROM tags WHERE id > 9")
        }
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        app.reminderTime = LocalTime.of(21, 0); notifications.cancelAll()
        app.lockOn = false; app.backupKey = BackupKey.from("test password", rounds = 1000)
        app.monthlyLimit = null; OldMessages.file(app).delete()
        app.importSetup(SETUP)
        listOf("Acct XX7391 debited for Rs 120 at Tea Shop.", "Acct XX7391 debited for Rs 450.50 at Book Store.", "Acct XX7391 credited with Rs 900 at Office.", "Rs 77 moved out of XX7391 at Mystery.")
            .forEach { app.receive("AX-NORTHB-S", it, LocalDateTime.now(), true) }
        screen = ActivityScenario.launch(MainActivity::class.java)
        see("4 to review")
    }
    @After fun end() = screen.close()

    private fun see(text: String) = ui.waitUntil(5_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    private fun gone(text: String) = ui.waitUntil(5_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }
    private fun tap(text: String) { see(text); ui.onAllNodesWithText(text).onFirst().performClick() }
    private fun tapInForm(text: String) { see(text); ui.onAllNodesWithText(text).onFirst().performScrollTo().performClick() }
    private fun find(merchant: String) = app.store.all().single { it.details.name == merchant }
    private fun stored(test: () -> Boolean) = ui.waitUntil(5_000) { test() }

    @Test fun choosingACategoryThenConfirmAllThenUndo() {
        tap("4 to review"); see("Needs checking")
        ui.onAllNodesWithText("Confirm").filter(isEnabled()).assertCountEquals(1) // only the money in
        tap("Choose label"); tap("Food"); see("Confirm all (2)"); tap("Confirm all (2)"); see("Confirmed 2")
        stored { app.store.all().count { it.reviewed } == 2 }; assertFalse(find("Mystery").reviewed)
        tap("Undo"); stored { app.store.all().none { it.reviewed } }
    }

    @Test fun anUncertainOneNeedsATypeAndALabel() {
        tap("4 to review"); tap("Check"); see("Original message"); see("Rs 77 moved out of XX7391 at Mystery.")
        tap("Confirm"); see("Choose what this is"); tapInForm("Spend"); tap("Confirm"); see("Choose a label")
        tapInForm("Travel"); tap("Confirm"); see("Confirmed")
        val d = find("Mystery"); assertTrue(d.reviewed); assertEquals(Kind.SPEND, d.details.kind); assertEquals(7700L, d.details.amount); assertEquals("Savings", d.details.place.name)
    }

    @Test fun addingTwoSpendsInARow() {
        tap("Add spend"); see("Save and add another")
        tap("Save"); see("Enter the amount")
        ui.onNodeWithText("Amount").performTextInput("12.345"); tapInForm("Food"); tap("Save"); see("Enter an amount like 250 or 99.50")
        ui.onNodeWithText("Amount").performScrollTo().performTextReplacement("20"); tapInForm("Cash"); tap("Save and add another"); see("Enter a name"); ui.onNodeWithText("Name").performScrollTo().performTextInput("Tea stall"); tap("Save and add another"); see("Saved ₹20.00")
        ui.onNodeWithText("Amount").performTextInput("35.5"); ui.onNodeWithText("Name").performTextInput("Arcade"); tap("Save"); see("Choose a label"); tapInForm("Fun"); tapInForm("Exclude from budget"); tap("Save"); see("Not in budget")
        val mine = app.store.all().filter { it.manual }.sortedBy { it.id }
        assertEquals(listOf(2000L, 3550L), mine.map { it.details.amount }); assertTrue(mine.all { it.reviewed && it.details.date == LocalDate.now() && it.details.place == CASH })
        assertEquals(listOf(false, true), mine.map { it.details.excluded })
    }

    @Test fun aHalfFilledFormSurvivesTurningAndAsksBeforeClosing() {
        tap("Add spend"); see("Save and add another"); ui.onNodeWithText("Amount").performTextInput("64"); tapInForm("Bills")
        screen.recreate(); see("64")
        ui.onNodeWithContentDescription("Back").performClick(); see("Discard changes?"); tap("Keep editing"); gone("Discard changes?"); see("64")
        ui.onNodeWithContentDescription("Back").performClick(); tap("Discard"); see("4 to review"); assertEquals(4, app.store.all().size)
        tap("Add spend"); see("Save and add another"); ui.onAllNodesWithText("64").assertCountEquals(0)
    }

    @Test fun hidingAndBringingBack() {
        tap("4 to review"); tap("Mystery"); tapInForm("Not a transaction"); tap("Confirm"); see("Confirmed"); gone("Mystery")
        ui.onNodeWithContentDescription("Back").performClick(); see("3 to review"); tap("Settings"); tap("Not a transaction"); tap("Bring back")
        stored { !find("Mystery").reviewed && find("Mystery").details.kind == null }
    }

    @Test fun newLabelIsSelectedAndNamesCantRepeat() {
        tap("4 to review"); tap("Tea Shop"); tapInForm("New label"); ui.onAllNodesWithText("Name").onLast().performTextInput("swiggy"); ui.onAllNodesWithText("Save").onFirst().performClick()
        see("swiggy"); tapInForm("Health"); tap("Confirm"); see("Confirmed")
        assertEquals(setOf("Health", "swiggy"), app.store.labels().filter { it.id in find("Tea Shop").details.labels }.map { it.name }.toSet())
        ui.onNodeWithContentDescription("Back").performClick(); tap("Settings"); tap("Labels"); tap("Add"); ui.onNodeWithText("Name").performTextInput("health"); tap("Save"); see("You already have this label")
        ui.onNodeWithText("Name").performTextReplacement("Gifts"); tap("Save"); tap("Gifts"); tap("Delete"); gone("Gifts")
        assertEquals(10, app.store.labels().size); ui.onAllNodesWithText("used", substring = true, ignoreCase = true).assertCountEquals(0)
    }

    @Test fun moneyInUsesTheSameLabelsAndCanBePaidBack() {
        app.change({ it.save(null, Details(Kind.SPEND, 200000, LocalDate.now(), "Dinner", CASH, setOf(1)), true); app.monthlyLimit = 2000000 }); see("₹2,000.00")
        tap("4 to review"); tap("Label (optional)"); see("Groceries"); tap("Salary"); stored { find("Office").details.labels.isNotEmpty() }
        tap("Office"); see("Labels (optional)"); tapInForm("Paid back: take it off what I've spent"); tap("Confirm"); see("Confirmed"); assertTrue(find("Office").details.paidBack)
        ui.onNodeWithContentDescription("Back").performClick(); see("₹1,100.00")
        tap("3 to review"); tap("Mystery"); tapInForm("Money in"); tapInForm("Salary"); tapInForm("Spend"); tap("Confirm"); see("Confirmed"); assertEquals(1, find("Mystery").details.labels.size) // the label stays when the type changes
    }

    @Test fun filtersByLabelNameAndAccountWithATotal() {
        fun add(rupees: Long, name: String, label: Long, place: Place) = app.change({ it.save(null, Details(Kind.SPEND, rupees * 100, LocalDate.now(), name, place, setOf(label)), true) })
        val savings = Place("NORTHB", "7391", "Savings"); add(100, "Cafe", 1, CASH); add(20, "CAFE", 1, savings); add(3, "Metro", 3, savings)
        app.change({ it.save(null, Details(Kind.MONEY_IN, 700, LocalDate.now(), "Friend", savings), true) })
        see("Out ₹123.00 · In ₹7.00"); see("4 transactions")
        tap("Labels"); ui.onNode(hasText("Food") and isToggleable()).performClick(); tap("Done"); see("Out ₹120.00 · In ₹0.00"); see("2 transactions in this filter")
        tap("Accounts"); ui.onNode(hasText("Savings") and isToggleable()).performClick(); tap("Done"); see("Out ₹20.00 · In ₹0.00")
        tap("Clear"); see("4 transactions"); tap("Names"); ui.onNode(hasText("Cafe", ignoreCase = true) and isToggleable()).performClick(); tap("Done"); see("Out ₹120.00 · In ₹0.00"); shot("filter")
        ui.onAllNodesWithText("Metro").assertCountEquals(0)
        tap("Clear"); see("Net out ₹116.00"); tap("Labels"); for (l in listOf("Food", "Travel")) ui.onNode(hasText(l) and isToggleable()).performClick(); tap("Done"); see("2 labels"); see("Net out ₹123.00"); shot("filter")
        tap("Clear"); ui.onNodeWithText("Types").performScrollTo(); tap("Types"); ui.onNode(hasText("Money in") and isToggleable()).performClick(); tap("Done"); see("Net in ₹7.00"); see("1 type")
    }

    @Test fun filtersByWhatCountsInTheBudget() {
        fun add(d: Details) = app.change({ it.save(null, d, true) })
        val spend = Details(Kind.SPEND, 10000, LocalDate.now(), "Cafe", CASH, setOf(1))
        add(spend); add(spend.copy(amount = 4000, excluded = true)); add(Details(Kind.MONEY_IN, 3000, LocalDate.now(), "Friend", paidBack = true)); add(Details(Kind.MONEY_IN, 500, LocalDate.now(), "Office")); see("Net out ₹105.00")
        ui.onNodeWithText("Budget").performScrollTo(); tap("Budget"); for (b in listOf("Counted", "Paid back")) ui.onAllNodes(hasText(b) and isToggleable()).onFirst().performClick(); tap("Done"); see("Net out ₹70.00"); see("2 budget choices")
    }

    @Test fun showsOnlyChosenDates() {
        app.change({ it.save(null, Details(Kind.SPEND, 500, LocalDate.now(), "Now", CASH, setOf(1)), true) }); app.change({ it.save(null, Details(Kind.SPEND, 900, LocalDate.now().minusDays(1), "Before", CASH, setOf(1)), true) })
        val now = java.time.YearMonth.now().format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy")); tap(now); tap("Choose dates"); see("Show"); ui.onNodeWithText("Show").assertIsNotEnabled()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Today", substring = true).fetchSemanticsNodes().isNotEmpty() || ui.onAllNodes(hasContentDescription("Today", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        shot("dates"); ui.onAllNodes((hasText("Today", substring = true) or hasContentDescription("Today", substring = true)) and hasClickAction()).onLast().performClick(); tap("Show")
        see("Net out ₹5.00"); see("1 transaction"); see(LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy")))
        screen.recreate(); see("Net out ₹5.00"); shot("range")
    }

    @Test fun deletingABankTransactionAsksFirst() {
        tap("4 to review"); tap("Tea Shop"); tap("Delete"); see("Delete this transaction?"); tap("Cancel"); gone("Delete this transaction?"); assertEquals(4, app.store.all().size)
        tap("Delete"); see("Delete this transaction?"); ui.onAllNodesWithText("Delete").onLast().performClick(); see("Deleted"); gone("Tea Shop"); assertEquals(3, app.store.all().size)
    }

    @Test fun theBudgetOpensABreakdownByLabel() {
        fun add(d: Details) = app.change({ it.save(null, d, true) })
        val spend = Details(Kind.SPEND, 30000, LocalDate.now(), "Dinner", CASH, setOf(1))
        app.change({ app.monthlyLimit = 100000 }); add(spend); add(spend.copy(amount = 10000, name = "Bus", labels = setOf(1, 3))); add(spend.copy(amount = 7000, name = "Gift", excluded = true))
        tap("₹400.00"); see("Food"); see("100% · 2 transactions"); see("25% · 1 transaction"); see("Some transactions have more than one label and count under each, so the labels add up to more than the total."); shot("breakdown")
        tap("Travel"); see("Bus"); ui.onAllNodesWithText("Dinner").assertCountEquals(0); shot("part"); ui.onNodeWithContentDescription("Back").performClick()
        tap("Change limit"); ui.onNodeWithText("Limit").performTextReplacement("500"); tap("Save"); see("₹100.00 left of ₹500.00 · 80% used")
    }

    @Test fun selfTransfersHaveTheirOwnTabAndCanBeUndone() {
        app.receive("AX-SOUTHB-S", "Acct XX5566 credited with Rs 120", LocalDateTime.now(), true)
        see("3 to review"); tap("Self transfers"); see("1 self transfer"); see("Savings → Second"); shot("transfers")
        tap("Savings → Second"); see("Money out"); see("Money in"); tap("Not a self transfer"); see("5 to review"); see("0 self transfers"); assertEquals(Kind.SPEND, find("Tea Shop").details.kind)
    }

    @Test fun settingABudgetAndFillingIt() {
        tap("Set a monthly budget"); ui.onNodeWithText("Limit").performTextInput("abc"); tap("Save"); see("Enter an amount like 20000")
        ui.onNodeWithText("Limit").performTextReplacement("20000"); tap("Save"); see("₹20,000.00 left of ₹20,000.00 · 0% used") // nothing reviewed yet
        fun spend(rupees: Long) = app.change({ it.save(null, Details(Kind.SPEND, rupees * 100, LocalDate.now(), "Shop", CASH, setOf(1)), true) })
        spend(15200); see("₹4,800.00 left of ₹20,000.00 · 76% used"); shot("yellow")
        spend(4000); see("₹800.00 left of ₹20,000.00 · 96% used"); shot("red")
        spend(1000); see("₹200.00 over your ₹20,000.00 limit"); shot("over")
        tap("Settings"); tap("Monthly budget"); tap("Remove"); see("Not set"); assertNull(app.monthlyLimit)
    }

    /** Kept in the test app's own folder, to look at the colours. */
    private fun shot(name: String) = java.io.File(app.getExternalFilesDir(null), "$name.png").outputStream().use {
        ui.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it)
    }.let { }

    @Test fun picksAMonth() {
        fun add(rupees: Long, name: String, date: LocalDate) = app.change({ it.save(null, Details(Kind.SPEND, rupees * 100, date, name, CASH, setOf(1)), true) })
        val now = java.time.YearMonth.now(); val before = now.minusMonths(2); val names = java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy")
        add(5, "Now", LocalDate.now()); add(40, "Before", before.atDay(3)); see("Out ₹5.00 · In ₹0.00"); see(now.format(names)); ui.onAllNodesWithText("Before").assertCountEquals(0)
        ui.onNodeWithContentDescription("Later month").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Earlier month").performClick(); see("Nothing in this month."); see("Out ₹0.00 · In ₹0.00")
        ui.onNodeWithContentDescription("Earlier month").performClick(); see("Before"); see("Out ₹40.00 · In ₹0.00"); shot("month"); ui.onNodeWithContentDescription("Earlier month").assertIsNotEnabled()
        tap(before.format(names)); tap("All months"); see("Out ₹45.00 · In ₹0.00"); see("2 transactions")
    }

    @Test fun addsAndRemovesOldMessages() {
        OldMessages.file(app).writeText("""{"format":"finnly-old-messages","messages":[
            {"sender":"AX-NORTHB-S","body":"Acct XX7391 debited for Rs 11 at Old Shop.","at":"2026-10-02T10:00:00","type":"Spend"},
            {"sender":"AX-NORTHB-S","body":"Acct XX7391 debited for Rs 12 at Other Shop.","at":"2026-10-03T10:00:00","type":"Money in"},
            {"sender":"AX-NORTHB-S","body":"Acct XX7391 debited for Rs 500 at Me.","at":"2026-10-04T10:00:00","type":"Spend"},
            {"sender":"AX-SOUTHB-S","body":"Acct XX5566 credited with Rs 500 at Me.","at":"2026-10-04T10:00:09","type":"Money in"},
            {"sender":"AX-NORTHB-S","body":"Hello","at":"2026-10-05T10:00:00","type":"Not a transaction"},
            {"sender":"AX-NORTHB-S","body":"Acct XX7391 debited for Rs 120 at Tea Shop.","at":"2026-12-28T10:00:00","type":"Spend"}]}""")
        app.change({ }); see("Add 6 old bank messages?"); tap("Add them"); see("Added 4 transactions"); gone("Add 6 old bank messages?"); assertFalse(OldMessages.file(app).exists())
        see("5 to review") // one where the type didn't agree
        val shop = find("Old Shop"); assertTrue(shop.reviewed); assertEquals(LocalDate.of(2026, 10, 2), shop.details.date); assertEquals(listOf("Old data"), app.store.labels().filter { it.id in shop.details.labels }.map { it.name })
        assertEquals(2, app.store.all().count { it.pair != null }); assertEquals(1, app.store.all().count { it.details.name == "Tea Shop" })
        tap("Settings"); ui.onNode(hasScrollAction()).performScrollToNode(hasText("Remove old data")); tap("Remove old data"); tap("Remove"); see("Old data removed"); assertEquals(4, app.store.all().size); assertFalse(app.store.labels().any { it.name == "Old data" })
    }

    @Test fun lockedShowsNothingAndKeepsAHalfFilledForm() {
        tap("Add spend"); see("Save and add another"); ui.onNodeWithText("Amount").performTextInput("64")
        assertTrue("needs a screen lock on this phone", app.lock.possible()); app.lockOn = true
        app.lock.opened(); assertFalse(app.lock.needed()); app.lock.left(1_000); assertFalse(app.lock.needed(1_000 + Lock.GRACE)); assertTrue(app.lock.needed(1_001 + Lock.GRACE))
        screen.recreate(); see("Finly is locked"); ui.onAllNodesWithText("64").assertCountEquals(0); ui.onAllNodesWithText("Add spend").assertCountEquals(0)
        instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK) // closes Android's own prompt
        app.lock.opened(); screen.recreate(); see("64")
        app.lockOn = false
    }

    @Test fun settingABackupPassword() {
        app.backupKey = null; app.change({ }); tap("Set a password"); ui.onNodeWithText("Password").performTextInput("short"); tap("Save"); see("Use at least 8 characters")
        ui.onNodeWithText("Password").performTextReplacement("long enough"); ui.onNodeWithText("Password again").performTextInput("long enoug"); tap("Save"); see("The two don't match")
        ui.onNodeWithText("Password again").performTextReplacement("long enough"); tap("Save"); ui.waitUntil(20_000) { app.backupKey != null }; see("Backups are on"); gone("Backups are off")
    }

    /** Uses a real alarm, a few seconds away. */
    private fun remindSoon(): Notification {
        app.nextReminder = LocalDateTime.now().plusSeconds(3); Reminder.sync(app)
        assertEquals(0, notifications.activeNotifications.size)
        ui.waitUntil(20_000) { notifications.activeNotifications.isNotEmpty() }
        return notifications.activeNotifications.single().notification
    }
    private fun Notification.title() = extras.getString(Notification.EXTRA_TITLE)
    private fun Notification.tap() = contentIntent.send(android.app.ActivityOptions.makeBasic()
        .setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle())

    @Test fun theReminderShowsOnlyACountAndOpensTheReview() {
        val n = remindSoon(); assertEquals("4 to review", n.title())
        val words = n.title() + n.extras.getString(Notification.EXTRA_TEXT); assertFalse(listOf("₹", "120", "Tea", "Savings").any { it in words })
        assertTrue(app.nextReminder!! > LocalDateTime.now()); assertEquals(LocalTime.of(21, 0), app.nextReminder!!.toLocalTime())
        n.tap(); see("Needs checking")
    }

    @Test fun theReminderComesWithNothingWaitingAndKeepsAnOpenForm() {
        app.store.writableDatabase.execSQL("DELETE FROM transactions")
        tap("Add spend"); see("Save and add another"); ui.onNodeWithText("Amount").performTextInput("64")
        val n = remindSoon(); assertEquals("Anything to add today?", n.title()); n.tap(); Thread.sleep(1_000); see("64")
    }

    @Test fun theReminderCanBeTurnedOff() {
        tap("Settings"); tap("Daily reminder"); tap("Turn off"); see("Off"); assertNull(app.reminderTime); assertNull(app.nextReminder)
        tap("Daily reminder"); tap("Save"); gone("Off"); assertEquals(LocalTime.of(21, 0), app.reminderTime); stored { app.nextReminder != null }
    }
}
