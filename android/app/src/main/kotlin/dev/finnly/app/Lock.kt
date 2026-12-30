package dev.finnly.app

import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Asks for the phone's own fingerprint or PIN, so there's no separate code to forget. */
class Lock(private val app: FinnlyApp) {
    private var unlocked = false
    private var leftAt = 0L

    /** Without a screen lock on the phone there's nothing to ask for. */
    fun possible() = app.getSystemService(KeyguardManager::class.java).isDeviceSecure
    fun needed(now: Long = SystemClock.elapsedRealtime()): Boolean {
        if (!app.lockOn || !possible()) return false
        if (unlocked && leftAt != 0L && now - leftAt > GRACE) unlocked = false
        return !unlocked
    }
    fun left(now: Long = SystemClock.elapsedRealtime()) { leftAt = now }
    fun opened() { unlocked = true; leftAt = 0 }

    companion object {
        /** Long enough to pick a file or copy something from another app. */
        const val GRACE = 30_000L

        fun ask(context: Context, title: String, done: () -> Unit) = BiometricPrompt.Builder(context).setTitle(title)
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL).build()
            .authenticate(CancellationSignal(), context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = done()
            })
    }
}

@Composable
fun LockScreen(unlock: () -> Unit) = Surface(Modifier.fillMaxSize(), color = Brand.bar, contentColor = Brand.onBar) { Column(Modifier.safeDrawingPadding().padding(24.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    Text("Finly is locked", style = MaterialTheme.typography.headlineMedium)
    Button(unlock, colors = ButtonDefaults.buttonColors(Brand.accent, Brand.onAccent)) { Text("Unlock") }
} }
