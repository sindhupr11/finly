package dev.finnly.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64
import java.time.LocalDateTime

class TestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as FinnlyApp
        fun text(key: String) = intent.getStringExtra(key)?.let { Base64.decode(it, Base64.DEFAULT).decodeToString() }
        text("setup")?.let { app.importSetup(it) }
        text("body")?.let { app.receive(intent.getStringExtra("sender").orEmpty(), it, LocalDateTime.now(), test = true) }
        if (intent.hasExtra("old")) OldMessages.add(app)
        // Counts only, so it's safe to use with real messages.
        val all = app.store.all()
        resultData = "stored ${all.size}, waiting ${all.count { !it.reviewed }}, " + all.groupingBy { "${it.details.kind} ${java.time.YearMonth.from(it.details.date)}" }.eachCount().toSortedMap()
    }
}
