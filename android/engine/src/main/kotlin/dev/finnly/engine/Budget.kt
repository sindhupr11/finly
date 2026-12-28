package dev.finnly.engine

/** How full a budget is. */
enum class Level { OK, YELLOW, RED, OVER }

data class Meter(val spent: Long, val limit: Long) {
    init { require(limit > 0) }
    /** Yellow above 75%, red above 95%, and over only once the limit itself is passed. */
    val level get() = when { spent > limit -> Level.OVER; above(95) -> Level.RED; above(75) -> Level.YELLOW; else -> Level.OK }
    val percent get() = spent.toBigInteger().multiply(100.toBigInteger()).divide(limit.toBigInteger()).toLong()
    val fraction get() = (spent.toDouble() / limit).coerceIn(0.0, 1.0).toFloat()
    /** Negative when over. */
    val left get() = limit - spent
    private fun above(p: Long) = spent.toBigInteger() * 100.toBigInteger() > limit.toBigInteger() * p.toBigInteger()
}
