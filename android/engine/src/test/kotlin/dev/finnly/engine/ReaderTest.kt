package dev.finnly.engine

import org.junit.Assume.assumeTrue
import java.io.File
import java.time.LocalDate
import kotlin.test.*

private const val SETUP = """{"format":"bank-sms-setup","version":1,"currency":["Rs","INR","₹"],"banks":{"NORTHB":"North Bank"},
"accounts":{"A1":{"name":"Savings","bank":"NORTHB","digits":"7391"}},
"rules":[{"name":"debited for","account":"A1","type":"Spend","all":["Acct {A1} debited for {AMT}"]},
{"name":"loose","account":"A1","type":"Spend","all":["debited","{A1}"],"none":["will be"],"review":true}],
"merchant":["{DATE}; (.+?) credited\\."]}"""

class ReaderTest {
    private val setup = Setup.parse(SETUP); private val day = LocalDate.of(2026, 12, 28)
    private fun read(body: String, sender: String = "AX-NORTHB-S") = setup.read(sender, body, day)

    @Test fun readsASpend() {
        val r = read("North Bank Acct XX7391 debited for Rs 1,23,456.70 on 27-Dec-26;\n TEA SHOP credited. UPI:1")!!
        assertEquals(Kind.SPEND, r.kind); assertEquals(12345670L, r.amount); assertEquals(LocalDate.of(2026, 12, 27), r.date)
        assertEquals("TEA SHOP", r.merchant); assertEquals("Savings", r.account?.name); assertFalse(r.review)
    }
    @Test fun ignoresOtherSenders() { assertNull(read("Acct XX7391 debited for Rs 5", "JM-SHOP-P")); assertNull(read("Acct XX7391 debited for Rs 5", "+919800000000")) }
    @Test fun looseRulesGoToReview() = assertTrue(read("Rs 50 debited from XX7391")!!.review)
    @Test fun unknownWordingIsUnsure() { val r = read("Rs 50 moved out of XX7391")!!; assertNull(r.kind); assertTrue(r.review); assertEquals(5000L, r.amount) }
    @Test fun anotherAccountIsNotMine() = assertEquals(Kind.NONE, read("Acct XX17391 debited for Rs 50")!!.kind)
    @Test fun usesArrivalDayWithoutADate() { val r = read("Acct XX7391 debited for Rs 5")!!; assertEquals(day, r.date); assertFalse(r.dateInMessage) }
    @Test fun explainsBadFiles() {
        for (bad in listOf("hello", "{}", SETUP.replace("\"version\":1", "\"version\":9"), SETUP.replace("[\"debited\",\"{A1}\"]", "[\"{A2}\"]"), SETUP.replace("[\"debited\",\"{A1}\"]", "[\"(\"]")))
            assertFailsWith<InvalidSetup> { Setup.parse(bad) }
    }
    @Test fun readsOtherFormats() {
        val f = Formats(listOf("EUR", "€"), true, ",", 2, true); assertEquals(123456L, f.money(f.amountRegex.find("Zahlung 1.234,56 EUR")!!.value))
        assertEquals(12000L, Formats(listOf("¥"), false, ".", 0, true).money("¥12,000")); assertEquals(LocalDate.of(2026, 12, 31), Formats(listOf("$"), false, ".", 2, false).date("12/31/2026"))
    }
    @Test fun readsTypedAmounts() {
        for ((text, paise) in mapOf("250" to 25000L, " 99.5 " to 9950L, "1,23,456.70" to 12345670L, "1,234" to 123400L, "0.05" to 5L, "12." to 1200L)) assertEquals(paise, setup.typedAmount(text), text)
        for (bad in listOf("", "0", "0.00", "12.345", "1.2.3", "12,50", "-5", "five", "1,,234", "₹5", "99999999999999999999")) assertNull(setup.typedAmount(bad), bad)
        val euro = Formats(listOf("€"), true, ",", 2, true); assertEquals(123456L, euro.typed("1.234,56")); assertNull(euro.typed("12.50"))
        val yen = Formats(listOf("¥"), false, ".", 0, true); assertEquals(1200L, yen.typed("1,200")); assertNull(yen.typed("1.5")); assertEquals("1200", yen.plain(1200))
        for (n in listOf(5L, 50L, 25000L, 9950L, 12345670L)) assertEquals(n, setup.typedAmount(setup.plainAmount(n)))
    }
    @Test fun matchesTheSkillOnRealMessages() {
        val folder = File(System.getProperty("finnly.private") ?: ""); assumeTrue("no private test messages on this computer", File(folder, "app-tests.json").exists())
        val (summary, ok) = Parity.run(folder); println("PARITY $summary"); assertTrue(ok, summary)
    }
}
