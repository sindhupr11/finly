package dev.finnly.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.finnly.engine.Kind
import dev.finnly.engine.Reading
import dev.finnly.engine.Setup
import dev.finnly.engine.read
import dev.finnly.engine.senderCode
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** Self transfers and hidden messages have no labels. */
val Kind?.hasLabels get() = this == Kind.SPEND || this == Kind.MONEY_IN

data class Label(val id: Long, val name: String)

/** Where the money came from: one of the accounts in the setup file, cash, or nothing chosen. */
data class Place(val bank: String = "", val digits: String? = null, val name: String? = null)
val CASH = Place(name = "Cash")

/**
 * Everything that can be changed in the review. [kind] is null when Finly couldn't tell what the message was.
 */
data class Details(
    val kind: Kind?, val amount: Long?, val date: LocalDate, val name: String? = null, val place: Place = Place(),
    val labels: Set<Long> = emptySet(), val description: String? = null,
    /** Only for spends. */
    val excluded: Boolean = false,
    /** Only for money in: someone paid me back, so it lowers what I've spent. */
    val paidBack: Boolean = false,
) {
    /** What's still needed before this can be marked as reviewed, or null. A label is optional for money in. */
    val missing get() = when {
        kind == null -> "Choose what this is"
        kind == Kind.NONE -> null
        amount == null -> "Enter the amount"
        kind == Kind.TRANSFER -> null
        name == null -> "Enter a name"
        kind == Kind.SPEND && labels.isEmpty() -> "Choose a label"
        else -> null
    }
}

data class Transaction(
    val id: Long, val body: String, val dateInMessage: Boolean, private val unsure: Boolean,
    val reviewed: Boolean, val manual: Boolean, val details: Details,
    /** For self transfers: whether the money came in or went out, and the other half if Finly found it. */
    val incoming: Boolean? = null, val pair: Long? = null,
) {
    /** Must be opened and checked, so it can't be confirmed from the list. Only a missing label can be fixed there. */
    val needsChecking get() = unsure || (details.missing != null && details.copy(labels = setOf(0)).missing != null)
    val ready get() = !needsChecking && details.missing == null
}

/** Reviewed spends from any account or cash, unless excluded, less what people paid back. Other money in and self transfers never count. */
fun List<Transaction>.spentIn(month: YearMonth) = countedIn(month).sumOf { it.effect }.coerceAtLeast(0)

fun List<Transaction>.countedIn(month: YearMonth) = filter {
    val x = it.details
    it.reviewed && YearMonth.from(x.date) == month && ((x.kind == Kind.SPEND && !x.excluded) || (x.kind == Kind.MONEY_IN && x.paidBack))
}

/** What a counted transaction does to the budget: up for a spend, down for money paid back. */
val Transaction.effect get() = (details.amount ?: 0).let { if (details.kind == Kind.MONEY_IN) -it else it }

/** One line of the breakdown. No [label] is for paid back money without one. */
class Part(val label: Label?, val rows: List<Transaction>) { val amount = rows.sumOf { it.effect } }

/** What's behind [spentIn], largest first. A spend with two labels is in both, so the parts can add up to more. */
fun List<Transaction>.partsIn(month: YearMonth, labels: List<Label>): List<Part> = countedIn(month).let { rows ->
    (labels.map { l -> Part(l, rows.filter { l.id in it.details.labels }) } + Part(null, rows.filter { it.details.labels.isEmpty() })).filter { it.rows.isNotEmpty() }.sortedByDescending { it.amount }
}

/** Both messages of a self transfer usually arrive within a minute or two. */
private const val PAIR_MINUTES = 10L

private val STARTERS = listOf("Food", "Groceries", "Travel", "Shopping", "Bills", "Health", "Fun", "Other")
private val MONEY_IN_STARTERS = listOf("Salary", "Self transfer")

class Store(context: Context, name: String = "finnly.db") : SQLiteOpenHelper(context, name, null, VERSION) {
    companion object { const val VERSION = 7 }

    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE transactions (
            id INTEGER PRIMARY KEY AUTOINCREMENT, received_at TEXT NOT NULL, sender TEXT NOT NULL, body TEXT NOT NULL,
            bank TEXT NOT NULL, account_digits TEXT, account_name TEXT, kind TEXT, amount INTEGER, txn_date TEXT NOT NULL,
            date_in_message INTEGER NOT NULL, merchant TEXT, rule TEXT NOT NULL, review INTEGER NOT NULL, test INTEGER NOT NULL)""")
        onUpgrade(db, 1, VERSION)
    }

    /** Runs in one database transaction. Everything saved by older versions is kept. */
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) {
            db.execSQL("CREATE TABLE categories (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE COLLATE NOCASE)")
            db.execSQL("CREATE TABLE labels (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE COLLATE NOCASE)")
            db.execSQL("ALTER TABLE transactions ADD COLUMN reviewed INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE transactions ADD COLUMN category_id INTEGER REFERENCES categories(id)")
            db.execSQL("ALTER TABLE transactions ADD COLUMN note TEXT")
            db.execSQL("ALTER TABLE transactions ADD COLUMN excluded INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE transactions ADD COLUMN manual INTEGER NOT NULL DEFAULT 0")
            db.execSQL("""CREATE TABLE transaction_labels (
                transaction_id INTEGER NOT NULL REFERENCES transactions(id) ON DELETE CASCADE,
                label_id INTEGER NOT NULL REFERENCES labels(id) ON DELETE CASCADE, PRIMARY KEY (transaction_id, label_id)) WITHOUT ROWID""")
            db.execSQL("CREATE INDEX transaction_labels_label ON transaction_labels(label_id)")
            STARTERS.forEach { db.execSQL("INSERT INTO categories(name) VALUES (?)", arrayOf(it)) }
        }
        if (old < 3) {
            db.execSQL("CREATE TABLE income_categories (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE COLLATE NOCASE)")
            db.execSQL("ALTER TABLE transactions ADD COLUMN income_category_id INTEGER REFERENCES income_categories(id)")
            MONEY_IN_STARTERS.forEach { db.execSQL("INSERT INTO income_categories(name) VALUES (?)", arrayOf(it)) }
        }
        if (old < 4) {
            // Categories and labels become one list. The old tables and columns stay behind unused, so nothing is lost.
            db.execSQL("CREATE TABLE tags (id INTEGER PRIMARY KEY AUTOINCREMENT, list TEXT NOT NULL, name TEXT NOT NULL COLLATE NOCASE, UNIQUE (list, name))")
            db.execSQL("""CREATE TABLE transaction_tags (
                transaction_id INTEGER NOT NULL REFERENCES transactions(id) ON DELETE CASCADE,
                tag_id INTEGER NOT NULL REFERENCES tags(id) ON DELETE CASCADE, PRIMARY KEY (transaction_id, tag_id)) WITHOUT ROWID""")
            db.execSQL("CREATE INDEX transaction_tags_tag ON transaction_tags(tag_id)")
            db.execSQL("ALTER TABLE transactions ADD COLUMN paid_back INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE transactions ADD COLUMN was TEXT") // a self transfer's kind before it became one
            db.execSQL("ALTER TABLE transactions ADD COLUMN pair_id INTEGER")
            // "Self transfer" was a money in category. Now it's a type of its own.
            db.execSQL("""UPDATE transactions SET was=kind, kind='TRANSFER' WHERE kind='MONEY_IN' AND income_category_id IN
                (SELECT id FROM income_categories WHERE name='Self transfer')""")
            db.execSQL("INSERT OR IGNORE INTO tags(list, name) SELECT 'SPEND', name FROM categories ORDER BY id")
            db.execSQL("INSERT OR IGNORE INTO tags(list, name) SELECT 'SPEND', name FROM labels ORDER BY name")
            db.execSQL("INSERT OR IGNORE INTO tags(list, name) SELECT 'MONEY_IN', name FROM income_categories WHERE name<>'Self transfer' ORDER BY id")
            db.execSQL("""INSERT OR IGNORE INTO tags(list, name) SELECT DISTINCT 'MONEY_IN', l.name FROM labels l
                JOIN transaction_labels x ON x.label_id=l.id JOIN transactions t ON t.id=x.transaction_id WHERE t.kind='MONEY_IN'""")
            for ((table, column) in listOf("categories" to "category_id", "income_categories" to "income_category_id"))
                db.execSQL("""INSERT OR IGNORE INTO transaction_tags SELECT t.id, g.id FROM transactions t JOIN $table c ON c.id=t.$column
                    JOIN tags g ON g.list=t.kind AND g.name=c.name WHERE t.kind='${if (table == "categories") "SPEND" else "MONEY_IN"}'""")
            db.execSQL("""INSERT OR IGNORE INTO transaction_tags SELECT t.id, g.id FROM transactions t JOIN transaction_labels x ON x.transaction_id=t.id
                JOIN labels l ON l.id=x.label_id JOIN tags g ON g.list=t.kind AND g.name=l.name""")
        }
        if (old < 5) {
            db.execSQL("ALTER TABLE transactions ADD COLUMN no_pair INTEGER NOT NULL DEFAULT 0") // I said it isn't a self transfer
            db.rawQuery("SELECT id FROM transactions ORDER BY received_at, id", null).rows { it.getLong(0) }.forEach { pair(db, it) }
        }
        if (old < 6) {
            // One list for spends and money in. A name that was in both becomes one label.
            db.execSQL("""INSERT OR IGNORE INTO transaction_tags SELECT x.transaction_id, s.id FROM transaction_tags x
                JOIN tags m ON m.id=x.tag_id AND m.list='MONEY_IN' JOIN tags s ON s.list='SPEND' AND s.name=m.name""")
            db.execSQL("DELETE FROM tags WHERE list='MONEY_IN' AND name IN (SELECT name FROM tags WHERE list='SPEND')")
            db.execSQL("UPDATE tags SET list='ALL'")
        }
        if (old < 7) db.execSQL("ALTER TABLE transactions ADD COLUMN old_data INTEGER NOT NULL DEFAULT 0") // from before Finly was installed
    }

    /** Never merges look-alikes: real autopays can share an amount, a merchant and a minute. */
    fun add(sender: String, body: String, at: LocalDateTime, r: Reading, test: Boolean): Unit = transact { db -> pair(db, insert(db, sender, body, at, r, test)) }

    private fun insert(db: SQLiteDatabase, sender: String, body: String, at: LocalDateTime, r: Reading, test: Boolean) =
        db.insertOrThrow("transactions", null, ContentValues().apply {
            put("received_at", at.toString()); put("sender", sender); put("body", body)
            put("bank", senderCode(sender)); put("account_digits", r.account?.digits); put("account_name", r.account?.name)
            put("kind", r.kind?.name); put("amount", r.amount); put("txn_date", (r.date ?: at.toLocalDate()).toString())
            put("date_in_message", r.dateInMessage); put("merchant", r.merchant); put("rule", r.rule)
            put("review", r.review); put("test", test)
        })

    class Old(val sender: String, val body: String, val at: LocalDateTime, val type: String)

    /** Confirms the ones where Finly agrees with the type given by hand, and leaves the rest to be reviewed. Skips any it already has. */
    fun addOld(setup: Setup, messages: List<Old>, label: String): Int = transact { db ->
        val have = db.rawQuery("SELECT sender, body FROM transactions", null).rows { it.getString(0) to it.getString(1) }.toSet()
        val tag = addLabel(label)
        val added = messages.filter { (it.sender to it.body) !in have }.mapNotNull { m ->
            val r = setup.read(m.sender, m.body, m.at.toLocalDate())?.takeIf { it.kind != Kind.NONE } ?: return@mapNotNull null
            val id = insert(db, m.sender, m.body, m.at, r, false)
            label(db, id, setOf(tag))
            val sure = r.kind?.label == m.type && r.amount != null && r.merchant != null
            db.execSQL("UPDATE transactions SET old_data=1, reviewed=? WHERE id=?", arrayOf<Any>(if (sure) 1 else 0, id)); id
        }
        added.forEach { pair(db, it) }
        added.size
    }

    fun oldCount() = readableDatabase.rawQuery("SELECT COUNT(*) FROM transactions WHERE old_data=1", null).rows { it.getInt(0) }.single()

    /** Only what came from old messages. If one was paired with a newer message, that one goes back to the review. */
    fun removeOld(label: String) = transact { db ->
        db.rawQuery("SELECT id FROM transactions WHERE old_data=0 AND pair_id IN (SELECT id FROM transactions WHERE old_data=1)", null).rows { it.getLong(0) }.forEach { unpair(it) }
        db.execSQL("DELETE FROM transactions WHERE old_data=1")
        db.execSQL("DELETE FROM tags WHERE name=? AND id NOT IN (SELECT tag_id FROM transaction_tags)", arrayOf(label))
    }

    private val tables = listOf("tags", "transactions", "transaction_tags")
    private val unused = setOf("category_id", "income_category_id") // point at tables from before labels were merged

    /** Everything, for a backup. */
    fun dump(): JSONObject = transact { db ->
        JSONObject().apply { tables.forEach { t -> put(t, JSONArray(db.rawQuery("SELECT * FROM $t", null).rows { c ->
            JSONObject().apply { for (i in 0 until c.columnCount) if (!c.isNull(i) && c.getColumnName(i) !in unused) put(c.getColumnName(i), if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) c.getLong(i) else c.getString(i)) }
        })) } }
    }

    /** Replaces everything with a backup, or changes nothing if any of it is wrong. */
    fun load(data: JSONObject) = transact { db ->
        tables.reversed().forEach { db.delete(it, null, null) }
        tables.forEach { t ->
            val columns = db.rawQuery("SELECT name FROM pragma_table_info('$t')", null).rows { it.getString(0) }.toSet() - unused
            val rows = data.getJSONArray(t)
            for (i in 0 until rows.length()) {
                val o = rows.getJSONObject(i)
                db.insertOrThrow(t, null, ContentValues().apply { o.keys().forEach { k -> require(k in columns) { "Unknown column" }; when (val v = o.get(k)) { is Number -> put(k, v.toLong()); else -> put(k, v as String) } } })
            }
        }
        all(); Unit // fails here, before anything is kept, if a value can't be read
    }

    /**
     * Turns two messages into a self transfer: the same amount, out of one of my accounts and into another, within [PAIR_MINUTES].
     * A loose rule or an earlier review doesn't stop it, because the other bank's message confirms what happened.
     */
    private fun pair(db: SQLiteDatabase, id: Long) {
        // A half already marked as a self transfer by hand still knows which way the money went.
        val open = "SELECT id, received_at, amount, bank, account_digits, COALESCE(was, kind) AS way FROM transactions WHERE pair_id IS NULL AND no_pair=0 AND manual=0 " +
            "AND account_digits IS NOT NULL AND amount IS NOT NULL AND COALESCE(was, kind) IN ('SPEND','MONEY_IN')"
        val other = db.rawQuery("""SELECT o.id, o.received_at, t.received_at FROM ($open) t JOIN ($open) o
            ON o.amount=t.amount AND o.way<>t.way AND (o.bank<>t.bank OR o.account_digits<>t.account_digits) WHERE t.id=?""", arrayOf("$id"))
            .rows { it.getLong(0) to Duration.between(LocalDateTime.parse(it.getString(1)), LocalDateTime.parse(it.getString(2))).abs() }
            .filter { it.second <= Duration.ofMinutes(PAIR_MINUTES) }.minByOrNull { it.second }?.first ?: return
        for ((a, b) in listOf(id to other, other to id)) db.execSQL("UPDATE transactions SET was=COALESCE(was, kind), kind='TRANSFER', reviewed=1, pair_id=? WHERE id=?", arrayOf(b, a))
    }

    /** Puts both halves back in the review as they were, and never pairs them again. */
    fun unpair(id: Long) = writableDatabase.execSQL("UPDATE transactions SET kind=was, was=NULL, pair_id=NULL, reviewed=0, no_pair=1 WHERE pair_id IS NOT NULL AND (id=? OR pair_id=?)", arrayOf(id, id))

    fun all(): List<Transaction> {
        val labels = readableDatabase.rawQuery("SELECT transaction_id, tag_id FROM transaction_tags", null)
            .rows { it.getLong(0) to it.getLong(1) }.groupBy({ it.first }, { it.second })
        return readableDatabase.rawQuery("""SELECT id, body, date_in_message, review, reviewed, manual, kind, amount, txn_date, merchant,
            bank, account_digits, account_name, note, excluded, paid_back, was, pair_id FROM transactions ORDER BY txn_date DESC, received_at DESC, id DESC""", null).rows { c ->
            val id = c.getLong(0)
            Transaction(id, c.getString(1), c.getInt(2) == 1, c.getInt(3) == 1, c.getInt(4) == 1, c.getInt(5) == 1,
                Details(c.getString(6)?.let(Kind::valueOf), c.longOrNull(7), LocalDate.parse(c.getString(8)), c.getString(9),
                    Place(c.getString(10), c.getString(11), c.getString(12)), labels[id].orEmpty().toSet(), c.getString(13), c.getInt(14) == 1, c.getInt(15) == 1),
                c.getString(16)?.let { it == Kind.MONEY_IN.name }, c.longOrNull(17))
        }
    }

    fun waitingCount() = readableDatabase.rawQuery("SELECT COUNT(*) FROM transactions WHERE reviewed=0", null).rows { it.getInt(0) }.single()

    /** Pass no [id] for a spend added by hand. The original message is never changed. */
    fun save(id: Long?, d: Details, reviewed: Boolean): Long = transact { db ->
        require(!reviewed || d.missing == null) { "Not enough details to mark as reviewed" }
        if (id != null) db.execSQL(if (d.kind == Kind.TRANSFER) "UPDATE transactions SET was=kind WHERE id=? AND kind IN ('SPEND','MONEY_IN')" else "UPDATE transactions SET was=NULL WHERE id=?", arrayOf(id))
        val v = ContentValues().apply {
            put("kind", d.kind?.name); put("amount", d.amount); put("txn_date", d.date.toString()); put("merchant", d.name)
            put("bank", d.place.bank); put("account_digits", d.place.digits); put("account_name", d.place.name); put("note", d.description)
            put("excluded", d.kind == Kind.SPEND && d.excluded); put("paid_back", d.kind == Kind.MONEY_IN && d.paidBack); put("reviewed", reviewed)
        }
        val saved = if (id != null) { check(db.update("transactions", v, "id=?", arrayOf("$id")) == 1) { "Transaction $id is gone" }; id } else {
            v.put("received_at", LocalDateTime.now().toString()); v.put("sender", ""); v.put("body", ""); v.put("rule", "added by hand")
            v.put("date_in_message", true); v.put("review", false); v.put("test", false); v.put("manual", true)
            db.insertOrThrow("transactions", null, v)
        }
        label(db, saved, if (d.kind.hasLabels) d.labels else emptySet())
        saved
    }

    fun setLabels(id: Long, labels: Set<Long>) = transact { db -> label(db, id, labels) }

    private fun label(db: SQLiteDatabase, id: Long, labels: Set<Long>) {
        db.delete("transaction_tags", "transaction_id=?", arrayOf("$id"))
        labels.forEach { db.execSQL("INSERT INTO transaction_tags VALUES (?, ?)", arrayOf<Any>(id, it)) }
    }

    /** Skips any that aren't complete. Returns the ones that changed, for undo. */
    fun confirm(ids: List<Long>): List<Long> = transact { db ->
        val done = all().filter { !it.reviewed && it.details.missing == null }.map { it.id }.toSet().let { ok -> ids.filter { it in ok } }
        done.forEach { db.execSQL("UPDATE transactions SET reviewed=1 WHERE id=?", arrayOf(it)) }
        done
    }

    fun unconfirm(ids: List<Long>) = transact { db -> ids.forEach { db.execSQL("UPDATE transactions SET reviewed=0 WHERE id=?", arrayOf(it)) } }

    /** Brings back something marked "Not a transaction". It has to be checked again. */
    fun bringBack(id: Long) = writableDatabase.execSQL("UPDATE transactions SET kind=NULL, reviewed=0 WHERE id=? AND kind='NONE'", arrayOf(id))

    /** For good. Half of a self transfer has to be split from the other half first. Says whether it was deleted. */
    fun delete(id: Long) = writableDatabase.delete("transactions", "id=? AND pair_id IS NULL", arrayOf("$id")) == 1

    fun labels() = readableDatabase.rawQuery("SELECT id, name FROM tags ORDER BY id", null).rows { Label(it.getLong(0), it.getString(1)) }

    /** Gives back the existing one if the name is already used. */
    fun addLabel(name: String): Long = transact { db ->
        require(name.isNotBlank())
        db.execSQL("INSERT OR IGNORE INTO tags(list, name) VALUES ('ALL', ?)", arrayOf(name.trim()))
        db.rawQuery("SELECT id FROM tags WHERE name=?", arrayOf(name.trim())).rows { it.getLong(0) }.single()
    }

    fun renameLabel(id: Long, name: String) { require(name.isNotBlank()); writableDatabase.execSQL("UPDATE tags SET name=? WHERE id=?", arrayOf<Any>(name.trim(), id)) }

    /** [moveTo] is needed when a spend has no other label, so none is left without one. */
    fun deleteLabel(id: Long, moveTo: Long?) = transact { db ->
        if (moveTo != null) db.execSQL("INSERT OR IGNORE INTO transaction_tags SELECT transaction_id, ? FROM transaction_tags WHERE tag_id=?", arrayOf(moveTo, id))
        else check(all().none { it.details.kind == Kind.SPEND && it.details.labels == setOf(id) }) { "A spend has only this label" }
        db.delete("tags", "id=?", arrayOf("$id")); Unit
    }

    private fun <T> transact(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase; db.beginTransaction()
        try { return block(db).also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }
    private fun <T> Cursor.rows(read: (Cursor) -> T): List<T> = use { buildList { while (moveToNext()) add(read(this@rows)) } }
    private fun Cursor.longOrNull(i: Int) = if (isNull(i)) null else getLong(i)
}
