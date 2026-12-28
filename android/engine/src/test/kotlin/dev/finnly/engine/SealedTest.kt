package dev.finnly.engine

import org.json.JSONObject
import kotlin.test.*

class SealedTest {
    private val text = "Acct XX7391 debited ₹120 at Café"
    private val key = BackupKey.from("correct horse", rounds = 1000)

    @Test fun opensOnlyWithTheRightPassword() {
        val sealed = Sealed.close(text, key); val (back, same) = Sealed.open(sealed, "correct horse")!!
        assertEquals(text, back); assertContentEquals(key.bytes, same.bytes); assertTrue(Sealed.isSealed(sealed))
        for (wrong in listOf("", "Correct horse", "correct horse ")) assertNull(Sealed.open(sealed, wrong), wrong)
    }
    @Test fun showsNothingAndNeverLooksTheSameTwice() {
        val a = Sealed.close(text, key); assertFalse("7391" in a || "debited" in a); assertNotEquals(a, Sealed.close(text, key))
        assertFalse(BackupKey.from("x", rounds = 1).salt.contentEquals(BackupKey.from("x", rounds = 1).salt))
    }
    @Test fun noticesChangedFiles() {
        val o = JSONObject(Sealed.close(text, key)); val data = o.getString("data")
        for ((k, v) in listOf("data" to (if (data[0] == 'A') "B" else "A") + data.drop(1), "data" to "%%", "iv" to "AAAAAAAAAAAAAAAA", "rounds" to 999, "rounds" to 2_000_000_000, "version" to 2, "format" to "other"))
            assertNull(Sealed.open(JSONObject(o.toString()).put(k, v).toString(), "correct horse"), k)
        for (bad in listOf("", "hello", "{}")) { assertNull(Sealed.open(bad, "x")); assertFalse(Sealed.isSealed(bad)) }
    }
}
