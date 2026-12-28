package dev.finnly.engine

import org.json.JSONArray
import java.io.File
import java.time.LocalDate

/** Compares this reader with the answers from the skill. Prints counts and message ids only, never message text. */
object Parity {
    fun run(folder: File): Pair<String, Boolean> {
        val setup = Setup.parse(File(folder, "app-setup.json").readText())
        val tests = JSONArray(File(folder, "app-tests.json").readText())
        val wrong = sortedMapOf<String, MutableList<String>>(); var unsure = 0
        for (i in 0 until tests.length()) {
            val t = tests.getJSONObject(i); val e = t.getJSONObject("expected")
            val r = setup.read(t.getString("sender"), t.getString("body"), LocalDate.parse(t.getString("received_at").take(10)))
            fun check(what: String, a: Any?, b: Any?) { if (a != b) wrong.getOrPut(what) { mutableListOf() }.add(t.getString("id")) }
            fun text(k: String) = if (e.isNull(k)) null else e.getString(k)
            if (r?.kind == null) unsure++
            check("type", (r?.kind ?: Kind.NONE).label, e.getString("type")); check("rule", r?.rule, e.getString("rule"))
            if (e.getString("type") != Kind.NONE.label) {
                check("account", r?.account?.id, text("account"))
                check("amount", r?.amount, if (e.isNull("amount")) null else e.getLong("amount"))
                check("date", r?.date?.toString(), text("date")); check("merchant", r?.merchant, text("merchant"))
                check("date source", if (r?.dateInMessage == true) "message" else "arrival", text("date_source"))
            }
        }
        return "${tests.length()} messages, $unsure unsure, differences: ${if (wrong.isEmpty()) "none" else wrong.toString()}" to (wrong.isEmpty() && tests.length() > 0)
    }

    @JvmStatic fun main(args: Array<String>) = println(run(File(args[0])).first)
}
