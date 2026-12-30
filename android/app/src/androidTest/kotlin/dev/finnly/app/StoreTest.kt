package dev.finnly.app

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.platform.app.InstrumentationRegistry
import dev.finnly.engine.Account
import dev.finnly.engine.Kind
import dev.finnly.engine.Reading
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** Uses its own database file, with made-up messages. */
class StoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "store-test.db"
    private lateinit var store: Store
    private val today = LocalDate.of(2026, 12, 28)

    @Before fun start() { context.deleteDatabase(file); store = Store(context, file) }
    @After fun end() { store.close(); context.deleteDatabase(file) }

    private fun message(kind: Kind?, amount: Long? = 5000, review: Boolean = false, body: String = "made up", name: String? = "Tea"): Long {
        store.add("AX-NORTHB-S", body, today.atTime(10, 0), Reading(kind, "rule", null, review, amount, today, true, name), true)
        return store.all().maxOf { it.id }
    }
    private fun get(id: Long) = store.all().single { it.id == id }
    private fun label(name: String) = store.labels().single { it.name == name }.id

    @Test fun upgradeKeepsEverythingFromVersion1() {
        store.close(); context.deleteDatabase(file)
        context.openOrCreateDatabase(file, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("""CREATE TABLE transactions (
            id INTEGER PRIMARY KEY AUTOINCREMENT, received_at TEXT NOT NULL, sender TEXT NOT NULL, body TEXT NOT NULL,
            bank TEXT NOT NULL, account_digits TEXT, account_name TEXT, kind TEXT, amount INTEGER, txn_date TEXT NOT NULL,
            date_in_message INTEGER NOT NULL, merchant TEXT, rule TEXT NOT NULL, review INTEGER NOT NULL, test INTEGER NOT NULL)""")
            db.execSQL("INSERT INTO transactions VALUES (4,'2026-12-27T10:15:30.123','AX-NORTHB-S','first body','NORTHB','7391','Savings','SPEND',12345,'2026-12-27',1,'Tea Shop','r',0,0)")
            db.execSQL("INSERT INTO transactions VALUES (9,'2026-12-28T10:15','AX-NORTHB-S','second body','NORTHB',NULL,NULL,NULL,NULL,'2026-12-28',0,NULL,'no rule matched',1,0)")
            db.version = 1
        }
        store = Store(context, file)
        val (second, first) = store.all()
        assertEquals(Transaction(4, "first body", true, false, false, false, Details(Kind.SPEND, 12345, LocalDate.of(2026, 12, 27), "Tea Shop", Place("NORTHB", "7391", "Savings"))), first)
        assertEquals(9L, second.id); assertEquals("second body", second.body); assertTrue(second.needsChecking); assertNull(second.details.amount)
        assertEquals(listOf("Food", "Groceries", "Travel", "Shopping", "Bills", "Health", "Fun", "Other", "Salary"), store.labels().map { it.name })
        assertTrue(message(Kind.SPEND) > 9)
    }

    @Test fun confirmSkipsIncompleteOnesAndCanBeUndone() {
        val noLabel = message(Kind.SPEND); val spend = message(Kind.SPEND); val income = message(Kind.MONEY_IN); val unknown = message(null); val noAmount = message(Kind.MONEY_IN, null); val noName = message(Kind.MONEY_IN, name = null)
        store.setLabels(spend, setOf(label("Food")))
        assertEquals(listOf(spend, income), store.confirm(listOf(noLabel, spend, income, unknown, noAmount, noName)))
        assertEquals(emptyList<Long>(), store.confirm(listOf(spend)))
        store.unconfirm(listOf(spend, income)); assertTrue(store.all().none { it.reviewed }); assertEquals(setOf(label("Food")), get(spend).details.labels)
    }

    @Test fun onlyAMissingLabelCanBeFixedInTheList() {
        val loose = message(Kind.SPEND, review = true); store.setLabels(loose, setOf(label("Food"))); assertFalse(get(loose).ready)
        val sure = message(Kind.SPEND); assertFalse(get(sure).ready); assertFalse(get(sure).needsChecking); store.setLabels(sure, setOf(label("Food"))); assertTrue(get(sure).ready)
        assertTrue(get(message(Kind.SPEND, name = null)).needsChecking)
    }

    @Test fun savesEveryDetailAndKeepsTheMessage() {
        val id = message(null, body = "original"); val trip = store.addLabel("goa trip")
        val d = Details(Kind.SPEND, 99, today.minusDays(3), "Cafe", CASH, setOf(trip, label("Fun")), "a note", true)
        store.save(id, d, true)
        assertEquals(d, get(id).details); assertEquals("original", get(id).body); assertTrue(get(id).reviewed)
        for (bad in listOf(d.copy(labels = emptySet()), d.copy(name = null), d.copy(amount = null), d.copy(kind = null))) assertThrows(IllegalArgumentException::class.java) { store.save(id, bad, true) }
        val income = Details(Kind.MONEY_IN, 99, today, "Friend", paidBack = true); store.save(id, income, true); assertEquals(income, get(id).details)
        store.save(id, d.copy(kind = Kind.NONE), true); assertTrue(get(id).details.labels.isEmpty()); assertFalse(get(id).details.excluded)
    }

    @Test fun addedByHandCountsAtOnceAndAnythingUnpairedCanBeDeleted() {
        val sms = message(Kind.SPEND); val mine = store.save(null, Details(Kind.SPEND, 2000, today, "Tea", labels = setOf(label("Food"))), true)
        assertTrue(get(mine).reviewed && get(mine).manual)
        assertTrue(store.delete(mine)); store.setLabels(sms, setOf(label("Food"))); assertTrue(store.delete(sms)); assertFalse(store.delete(sms)); assertTrue(store.all().isEmpty())
        val out = bank("ONE", Kind.SPEND, 100, 0); val into = bank("THREE", Kind.MONEY_IN, 100, 1)
        assertFalse(store.delete(out)); assertEquals(2, store.all().size); store.unpair(out); assertTrue(store.delete(out)); assertEquals(listOf(into), store.all().map { it.id })
    }

    @Test fun theBreakdownCountsWhatTheMeterCounts() {
        val food = label("Food"); val travel = label("Travel"); val month = java.time.YearMonth.from(today)
        fun add(amount: Long, labels: Set<Long>, kind: Kind = Kind.SPEND, date: LocalDate = today, excluded: Boolean = false, paidBack: Boolean = false) = store.save(null, Details(kind, amount, date, "X", CASH, labels, null, excluded, paidBack), true)
        add(1000, setOf(food)); add(300, setOf(food, travel)); add(50, setOf(travel), excluded = true); add(70, setOf(food), date = today.minusMonths(1))
        add(200, setOf(food), Kind.MONEY_IN, paidBack = true); add(100, emptySet(), Kind.MONEY_IN, paidBack = true); add(9000, setOf(label("Salary")), Kind.MONEY_IN); message(Kind.SPEND)
        val parts = store.all().partsIn(month, store.labels())
        assertEquals(listOf("Food" to 1100L, "Travel" to 300L, null to -100L), parts.map { it.label?.name to it.amount }); assertEquals(listOf(3, 1, 1), parts.map { it.rows.size })
        assertEquals(1000L, store.all().spentIn(month))
    }

    @Test fun hiddenOnesComeBackToBeChecked() {
        val id = message(Kind.SPEND); store.save(id, get(id).details.copy(kind = Kind.NONE), true); store.bringBack(id)
        assertTrue(get(id).needsChecking); assertFalse(get(id).reviewed)
    }

    @Test fun deletingALabelNeverLeavesASpendWithout() {
        val id = message(Kind.SPEND); val food = label("Food"); val fun_ = label("Fun"); store.setLabels(id, setOf(food))
        assertThrows(IllegalStateException::class.java) { store.deleteLabel(food, null) }
        store.deleteLabel(food, fun_); assertEquals(setOf(fun_), get(id).details.labels)
        val bills = label("Bills"); store.setLabels(id, setOf(fun_, bills)); store.deleteLabel(bills, fun_); assertEquals(setOf(fun_), get(id).details.labels)
        store.setLabels(id, setOf(fun_, label("Travel"))); store.deleteLabel(fun_, null); assertEquals(setOf(label("Travel")), get(id).details.labels); assertEquals(1, store.all().size)
    }

    @Test fun labelNamesAreUniqueWhateverTheCase() {
        assertEquals(label("Food"), store.addLabel(" food ")); assertEquals(9, store.labels().size)
        store.renameLabel(label("Food"), "Eating out"); assertEquals("Eating out", store.labels().first().name)
        assertThrows(SQLiteConstraintException::class.java) { store.renameLabel(label("Fun"), "TRAVEL") }
    }

    private fun bank(account: String, kind: Kind?, amount: Long, minute: Long, review: Boolean = false): Long {
        val a = Account(account, account, "${account}B", "1${account.length}")
        store.add("AX-${account}B-S", "$account $kind", today.atTime(10, 0).plusMinutes(minute), Reading(kind, "rule", a, review, amount, today, true, "Me"), true)
        return store.all().maxOf { it.id }
    }

    @Test fun pairsTheTwoHalvesOfASelfTransfer() {
        val out = bank("ONE", Kind.SPEND, 500000, 0); assertFalse(get(out).reviewed)
        val into = bank("THREE", Kind.MONEY_IN, 500000, 2)
        assertEquals(listOf(Kind.TRANSFER, Kind.TRANSFER), listOf(out, into).map { get(it).details.kind }); assertEquals(into, get(out).pair); assertEquals(out, get(into).pair)
        assertEquals(listOf(false, true), listOf(out, into).map { get(it).incoming }); assertTrue(get(out).reviewed && get(into).reviewed); assertEquals(0, store.waitingCount())
        store.unpair(into); assertEquals(listOf(Kind.SPEND, Kind.MONEY_IN), listOf(out, into).map { get(it).details.kind }); assertEquals(2, store.waitingCount()); assertNull(get(out).pair); assertNull(get(out).incoming)
    }

    @Test fun leavesOtherLookAlikesAlone() {
        bank("ONE", Kind.SPEND, 100, 0); bank("ONE", Kind.MONEY_IN, 100, 1) // same account
        bank("ONE", Kind.SPEND, 200, 0); bank("THREE", Kind.SPEND, 200, 1) // both out
        bank("ONE", Kind.SPEND, 300, 0); bank("THREE", Kind.MONEY_IN, 301, 1) // other amount
        bank("ONE", Kind.SPEND, 400, 0); bank("THREE", Kind.MONEY_IN, 400, 11) // too late
        bank("ONE", null, 500, 0, review = true); bank("THREE", Kind.MONEY_IN, 500, 1) // can't tell which way it went
        val undone = bank("ONE", Kind.SPEND, 600, 0); bank("THREE", Kind.MONEY_IN, 600, 1); store.unpair(undone); bank("THREE", Kind.MONEY_IN, 600, 2) // I said no
        assertTrue(store.all().none { it.details.kind == Kind.TRANSFER })
        bank("ONE", Kind.SPEND, 700, 0); val near = bank("ONE", Kind.SPEND, 700, 5); val into = bank("THREE", Kind.MONEY_IN, 700, 6); assertEquals(near, get(into).pair) // the closest one
        assertEquals(2, store.all().count { it.details.kind == Kind.TRANSFER })
    }

    @Test fun pairsLooseReviewedAndHandMarkedHalves() {
        fun paired(a: Long, b: Long) { assertEquals(b, get(a).pair); assertEquals(a, get(b).pair); assertTrue(get(a).reviewed && get(b).reviewed); assertEquals(setOf(false, true), setOf(get(a).incoming, get(b).incoming)) }
        val loose = bank("ONE", Kind.SPEND, 100, 0, review = true); paired(loose, bank("THREE", Kind.MONEY_IN, 100, 0))
        val confirmed = bank("ONE", Kind.SPEND, 200, 0); store.setLabels(confirmed, setOf(label("Food"))); store.confirm(listOf(confirmed)); paired(confirmed, bank("THREE", Kind.MONEY_IN, 200, 1))
        store.unpair(confirmed); assertEquals(setOf(label("Food")), get(confirmed).details.labels) // nothing I entered is lost
        val marked = bank("THREE", Kind.MONEY_IN, 300, 0); store.save(marked, get(marked).details.copy(kind = Kind.TRANSFER), true); paired(marked, bank("ONE", Kind.SPEND, 300, 1))
    }

    @Test fun upgradeFrom07PairsWhatWasMissed() {
        val out = bank("ONE", Kind.SPEND, 100, 0); val into = bank("THREE", Kind.MONEY_IN, 100, 30)
        val looseOut = bank("ONE", Kind.SPEND, 900, 0, review = true); val looseIn = bank("THREE", Kind.MONEY_IN, 900, 30)
        store.setLabels(out, setOf(label("Other"))); store.save(into, get(into).details.copy(kind = Kind.TRANSFER), true); assertEquals(listOf(out), store.confirm(listOf(out)))
        store.writableDatabase.apply { execSQL("UPDATE transactions SET received_at='2026-12-28T10:00:07' WHERE id IN ($into, $looseIn)"); execSQL("ALTER TABLE transactions DROP COLUMN no_pair"); execSQL("ALTER TABLE transactions DROP COLUMN old_data"); version = 4 }
        store.close(); store = Store(context, file)
        assertEquals(into, get(out).pair); assertEquals(out, get(into).pair); assertEquals(looseIn, get(looseOut).pair); assertEquals(0, store.waitingCount())
    }

    @Test fun upgradeFrom071JoinsTheTwoLabelLists() {
        val spend = message(Kind.SPEND); val income = message(Kind.MONEY_IN); val food = label("Food"); val salary = label("Salary")
        store.setLabels(spend, setOf(food))
        store.writableDatabase.apply {
            execSQL("UPDATE tags SET list='SPEND'"); execSQL("UPDATE tags SET list='MONEY_IN' WHERE id=$salary"); execSQL("INSERT INTO tags VALUES (50,'MONEY_IN','food'),(51,'MONEY_IN','Gift')")
            execSQL("INSERT INTO transaction_tags VALUES ($income,$salary),($income,50),($income,51)"); execSQL("ALTER TABLE transactions DROP COLUMN old_data"); version = 5
        }
        store.close(); store = Store(context, file)
        assertEquals(listOf("Food", "Groceries", "Travel", "Shopping", "Bills", "Health", "Fun", "Other", "Salary", "Gift"), store.labels().map { it.name })
        assertEquals(setOf(food), get(spend).details.labels); assertEquals(setOf(salary, food, 51L), get(income).details.labels)
    }

    @Test fun aTransferSetByHandRemembersItsDirection() {
        val id = message(Kind.MONEY_IN); store.save(id, get(id).details.copy(kind = Kind.TRANSFER), true); assertEquals(true, get(id).incoming)
        store.save(id, get(id).details, true); assertEquals(true, get(id).incoming)
        store.save(id, get(id).details.copy(kind = Kind.SPEND, labels = setOf(label("Food"))), true); assertNull(get(id).incoming)
    }

    @Test fun upgradeFrom06MergesCategoriesAndLabels() {
        store.close(); context.deleteDatabase(file)
        context.openOrCreateDatabase(file, Context.MODE_PRIVATE, null).use { db ->
            listOf("""CREATE TABLE transactions (
                id INTEGER PRIMARY KEY AUTOINCREMENT, received_at TEXT NOT NULL, sender TEXT NOT NULL, body TEXT NOT NULL,
                bank TEXT NOT NULL, account_digits TEXT, account_name TEXT, kind TEXT, amount INTEGER, txn_date TEXT NOT NULL,
                date_in_message INTEGER NOT NULL, merchant TEXT, rule TEXT NOT NULL, review INTEGER NOT NULL, test INTEGER NOT NULL)""",
                "CREATE TABLE categories (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE COLLATE NOCASE)",
                "CREATE TABLE labels (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE COLLATE NOCASE)",
                "ALTER TABLE transactions ADD COLUMN reviewed INTEGER NOT NULL DEFAULT 0", "ALTER TABLE transactions ADD COLUMN category_id INTEGER REFERENCES categories(id)",
                "ALTER TABLE transactions ADD COLUMN note TEXT", "ALTER TABLE transactions ADD COLUMN excluded INTEGER NOT NULL DEFAULT 0", "ALTER TABLE transactions ADD COLUMN manual INTEGER NOT NULL DEFAULT 0",
                """CREATE TABLE transaction_labels (transaction_id INTEGER NOT NULL REFERENCES transactions(id) ON DELETE CASCADE,
                label_id INTEGER NOT NULL REFERENCES labels(id) ON DELETE CASCADE, PRIMARY KEY (transaction_id, label_id)) WITHOUT ROWID""",
                "CREATE INDEX transaction_labels_label ON transaction_labels(label_id)",
                "CREATE TABLE income_categories (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE COLLATE NOCASE)",
                "ALTER TABLE transactions ADD COLUMN income_category_id INTEGER REFERENCES income_categories(id)",
                "INSERT INTO categories VALUES (1,'Eating out'),(11,'Gifts')", "INSERT INTO labels VALUES (3,'swiggy'),(4,'gifts'),(5,'bonus')", "INSERT INTO income_categories VALUES (1,'Salary'),(2,'Self transfer')",
                "INSERT INTO transactions VALUES (5,'2026-12-28T10:15','AX-NORTHB-S','spend','NORTHB','7391','Savings','SPEND',500,'2026-12-28',1,'Tea','r',0,0,1,11,'a note',1,0,NULL)",
                "INSERT INTO transactions VALUES (6,'2026-12-28T10:16','AX-NORTHB-S','income','NORTHB','7391','Savings','MONEY_IN',900,'2026-12-28',1,NULL,'r',0,0,1,NULL,NULL,0,0,1)",
                "INSERT INTO transactions VALUES (7,'2026-12-28T10:17','AX-NORTHB-S','own','NORTHB','7391','Savings','MONEY_IN',901,'2026-12-28',1,NULL,'r',0,0,1,NULL,NULL,1,0,2)",
                "INSERT INTO transactions VALUES (8,'2026-12-28T11:00','AX-NORTHB-S','out','NORTHB','7391','Savings','SPEND',7000,'2026-12-28',1,'Me','r',0,0,0,NULL,NULL,0,0,NULL)",
                "INSERT INTO transactions VALUES (9,'2026-12-28T11:01','AX-SOUTHB-S','in','SOUTHB','55','Second','MONEY_IN',7000,'2026-12-28',1,'Me','r',0,0,0,NULL,NULL,0,0,NULL)",
                "INSERT INTO transaction_labels VALUES (5,3),(5,4),(6,5)").forEach(db::execSQL)
            db.version = 3
        }
        store = Store(context, file); val place = Place("NORTHB", "7391", "Savings")
        assertEquals(listOf("Eating out", "Gifts", "bonus", "swiggy", "Salary"), store.labels().map { it.name })
        assertEquals(Transaction(5, "spend", true, false, true, false, Details(Kind.SPEND, 500, today, "Tea", place, setOf(label("Gifts"), label("swiggy")), "a note", true)), get(5))
        assertEquals(Transaction(6, "income", true, false, true, false, Details(Kind.MONEY_IN, 900, today, null, place, setOf(label("Salary"), label("bonus")))), get(6))
        assertEquals(Kind.TRANSFER, get(7).details.kind); assertEquals(true, get(7).incoming); assertTrue(get(7).reviewed); assertNull(get(7).pair)
        assertEquals(9L, get(8).pair); assertEquals(8L, get(9).pair) // two halves that were still waiting
    }

    @Test fun onlyReviewedSpendsOfTheMonthCount() {
        val food = label("Food"); val month = java.time.YearMonth.from(today)
        fun save(d: Details) = store.save(null, d, true)
        fun spend(amount: Long, date: LocalDate = today, place: Place = CASH, excluded: Boolean = false) = save(Details(Kind.SPEND, amount, date, "Shop", place, setOf(food), excluded = excluded))
        spend(100, month.atDay(1)); spend(20, month.atEndOfMonth(), Place("NORTHB", "7391", "Savings")); spend(3, place = Place("OTHERB", "1", "Second"))
        spend(1000, month.atDay(1).minusDays(1)); spend(2000, month.atEndOfMonth().plusDays(1)); spend(4000, today.minusYears(1)); spend(8000, excluded = true)
        message(Kind.SPEND); save(Details(Kind.MONEY_IN, 50, today, "Salary")); save(Details(Kind.TRANSFER, 60, today))
        assertEquals(123L, store.all().spentIn(month))
        save(Details(Kind.MONEY_IN, 40, today, "Friend", paidBack = true)); assertEquals(83L, store.all().spentIn(month))
        save(Details(Kind.MONEY_IN, 900, today, "Friend", paidBack = true)); assertEquals(0L, store.all().spentIn(month))
    }
}
