package dev.finnly.engine

import java.time.LocalDate

/** [kind] is null when Finly can't tell: the message names one of the accounts and an amount, but fits no rule. */
data class Reading(
    val kind: Kind?, val rule: String, val account: Account?, val review: Boolean,
    val amount: Long? = null, val date: LocalDate? = null, val dateInMessage: Boolean = false, val merchant: String? = null,
)

private val SENDER = Regex("[A-Za-z]{2}-(.+?)(?:-[A-Za-z])?")

/** AX-MYBANK-S and VM-MYBANK-T are the same bank, so only the middle part counts. */
fun senderCode(sender: String) = (SENDER.matchEntire(sender)?.groupValues?.get(1) ?: sender).uppercase()

private fun squash(s: String) = buildString {
    for (c in s) if (!c.isWhitespace()) append(c) else if (isNotEmpty() && last() != ' ') append(' ')
}.trimEnd()

/** Null when the sender isn't one of the person's banks. Those messages must not be stored. */
fun Setup.read(sender: String, body: String, received: LocalDate): Reading? {
    val code = senderCode(sender)
    if (code !in banks) return null
    val text = squash(body)
    for (r in rules) {
        if (r.account != null && r.account.bank != code) continue
        if (r.bank != null && r.bank != code) continue
        if (!r.all.all { it.containsMatchIn(text) } || r.none.any { it.containsMatchIn(text) }) continue
        val base = Reading(r.kind, r.name, r.account, r.review)
        return if (r.kind == Kind.NONE) base else details(base, text, received, r)
    }
    val account = accounts.firstOrNull { it.bank == code && Regex("(?<!\\d)${it.digits}(?!\\d)").containsMatchIn(text) }
    val none = Reading(Kind.NONE, "no rule matched", null, false)
    if (account == null || !formats.amountRegex.containsMatchIn(text)) return none
    return details(Reading(null, none.rule, account, true), text, received, null)
}

private fun Setup.details(base: Reading, text: String, received: LocalDate, rule: Rule?): Reading {
    val amount = if (rule?.amount != null) rule.amount.find(text)?.let { formats.money(it.groupValues[1]) }
        else formats.amountRegex.find(text)?.let { formats.money(it.value) }
    val date = formats.dateRegex.findAll(text).mapNotNull { formats.date(it.value) }
        .firstOrNull { it >= received.minusDays(60) && it <= received.plusDays(1) }
    val merchant = (rule?.merchant.orEmpty() + merchant).firstNotNullOfOrNull { p ->
        p.find(text)?.groupValues?.getOrNull(1)?.takeIf { it.isNotEmpty() } }?.trim(' ', '.', ',', ';', '-', '/')?.ifEmpty { null }
    // No amount means the message can't be counted, whatever the rule says.
    return base.copy(review = base.review || amount == null, amount = amount, date = date ?: received, dateInMessage = date != null, merchant = merchant)
}
