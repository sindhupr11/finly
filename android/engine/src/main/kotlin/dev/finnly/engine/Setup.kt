package dev.finnly.engine

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Shown to the person, so messages are written for them. */
class InvalidSetup(message: String) : Exception(message)

data class Account(val id: String, val name: String, val bank: String, val digits: String)

enum class Kind(val label: String) {
    SPEND("Spend"), MONEY_IN("Money in"), TRANSFER("Self transfer"), NONE("Not a transaction");
    companion object { fun of(label: String) = entries.firstOrNull { it.label == label } }
}

internal class Rule(
    val name: String, val account: Account?, val bank: String?, val kind: Kind, val review: Boolean,
    val all: List<Regex>, val none: List<Regex>, val amount: Regex?, val merchant: List<Regex>,
)

/** Everything personal comes from the setup file made by the bank-sms-parser skill. Nothing is built in. */
class Setup private constructor(
    val banks: Map<String, String>, val accounts: List<Account>, val currency: String, val minorDigits: Int,
    internal val rules: List<Rule>, internal val merchant: List<Regex>, internal val formats: Formats,
) {
    val ruleCount get() = rules.size
    fun typedAmount(text: String) = formats.typed(text)
    fun plainAmount(amount: Long) = formats.plain(amount)

    companion object {
        fun parse(text: String): Setup = try { read(JSONObject(text)) } catch (e: JSONException) {
            throw InvalidSetup("This isn't a Finly setup file.")
        }

        private fun read(o: JSONObject): Setup {
            if (o.optString("format") != "bank-sms-setup") throw InvalidSetup("This isn't a Finly setup file.")
            if (o.optInt("version") != 1) throw InvalidSetup("This setup file is for a different version of Finly.")
            val currencies = o.optJSONArray("currency")?.strings().orEmpty().ifEmpty { listOf("Rs", "INR", "₹") }
            val formats = Formats(currencies, o.optBoolean("currency_after", false), o.optString("decimal", "."),
                o.optInt("minor_digits", 2), o.optBoolean("day_first", true))
            val banks = o.getJSONObject("banks").let { b -> b.keys().asSequence().associate { it.uppercase() to b.getString(it) } }
            val accounts = o.getJSONObject("accounts").let { a ->
                a.keys().asSequence().map { id ->
                    val x = a.getJSONObject(id)
                    val digits = x.getString("digits")
                    if (digits.isEmpty() || !digits.all { it in '0'..'9' }) throw InvalidSetup("An account number in this file isn't valid.")
                    Account(id, x.getString("name"), x.getString("bank").uppercase(), digits)
                }.toList()
            }
            if (banks.isEmpty() || accounts.isEmpty()) throw InvalidSetup("This setup file has no banks or accounts.")
            fun regex(p: String, where: String): Regex {
                var s = p
                accounts.forEach { s = s.replace("{${it.id}}", "(?:[xX*•]+[-\\s]*)?(?<!\\d)${it.digits}(?!\\d)") }
                s = s.replace("{AMT}", formats.amount).replace("{DATE}", formats.datePlain)
                if (Regex("\\{[A-Z]+\\d*\\}").containsMatchIn(s)) throw InvalidSetup("\"$where\" refers to an account that isn't in this file.")
                return try { Regex(s, RegexOption.IGNORE_CASE) } catch (e: IllegalArgumentException) { throw InvalidSetup("\"$where\" has a pattern Finly can't read.") }
            }
            fun JSONObject.patterns(key: String, where: String) = optJSONArray(key)?.strings().orEmpty().map { regex(it, where) }
            val list = o.getJSONArray("rules")
            val rules = (0 until list.length()).map { i ->
                val r = list.getJSONObject(i); val name = r.optString("name").ifEmpty { "Rule ${i + 1}" }
                val account = r.optString("account").ifEmpty { null }?.let { id ->
                    accounts.firstOrNull { it.id == id } ?: throw InvalidSetup("\"$name\" refers to an account that isn't in this file.") }
                Rule(name, account, r.optString("bank").ifEmpty { null }?.uppercase(),
                    Kind.of(r.getString("type")) ?: throw InvalidSetup("\"$name\" has an unknown type."), r.optBoolean("review", false),
                    r.patterns("all", name).ifEmpty { throw InvalidSetup("\"$name\" has nothing to look for.") }, r.patterns("none", name),
                    r.optString("amount").ifEmpty { null }?.let { regex(it, name) }, r.patterns("merchant", name))
            }
            if (rules.isEmpty()) throw InvalidSetup("This setup file has no rules.")
            val symbol = currencies.firstOrNull { c -> c.none { it.isLetter() } } ?: currencies.first()
            return Setup(banks, accounts, symbol, formats.minorDigits, rules, o.patterns("merchant", "merchant"), formats)
        }

        private fun JSONArray.strings() = (0 until length()).map { getString(it) }
    }
}
