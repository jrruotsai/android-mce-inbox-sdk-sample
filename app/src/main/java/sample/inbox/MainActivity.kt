package sample.inbox

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : ComponentActivity() {
    private val inbox get() = (application as SampleApp).source
    private lateinit var center: Center
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        inbox.syncPermission()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        center = Center(inbox, bankFeed) { runOnUiThread(it) }
        setContent {
            NotificationScreen(center) {
                if (Build.VERSION.SDK_INT >= 33) {
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        inbox.syncPermission()
        center.visibility(true)
        consumeTap(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) consumeTap(intent)
    }

    private fun consumeTap(intent: android.content.Intent) {
        val token = intent.getStringExtra(LAUNCH_KEY) ?: return
        intent.removeExtra(LAUNCH_KEY)
        val session = center.session
        val tap = launches.take(token, session, android.os.SystemClock.elapsedRealtime()) ?: return
        if (session != null) center.route(session, tap)
    }

    override fun onPause() {
        center.visibility(false)
        super.onPause()
    }

    override fun onDestroy() {
        center.endSession()
        super.onDestroy()
    }

    // Capture this handle BEFORE starting the bank flow. Never fetch a new one in a callback.
    // Return the original handle on the main thread, including cancellation and session expiry.
    internal fun beginLogin(): LoginAttempt = center.beginLogin()
    internal fun authenticated(attempt: LoginAttempt, opaqueAccount: String) =
        center.authenticated(attempt, opaqueAccount)
    internal fun expired(attempt: LoginAttempt) = center.expired(attempt)
}
