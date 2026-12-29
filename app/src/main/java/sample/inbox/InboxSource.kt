package sample.inbox

import android.app.Application

data class Session(val account: String, val epoch: Long)

// Object identity distinguishes pending logins before the bank has supplied an account.
internal class LoginAttempt

enum class OpenResult { REJECTED, DISPATCHED, SDK_ERROR }

data class Notice(
    val id: String,
    val category: String,
    val title: String,
    val summary: String,
    val body: String,
    val sentAt: Long,
    val read: Boolean,
    val link: String? = null,
    val approvedTaps: Set<Tap> = emptySet(),
    val image: String? = null,
    val validUntil: Long = Long.MAX_VALUE
)

interface InboxSource {
    fun login(session: Session)
    fun logout()
    fun syncPermission()
    fun watch(session: Session, deliver: (List<Notice>) -> Unit): AutoCloseable
    fun refresh(session: Session)
    fun authorizeDetail(session: Session, item: Notice, show: () -> Unit)
    fun opened(session: Session, item: Notice, complete: (OpenResult) -> Unit)
    fun returned(session: Session, item: Notice)
}

class SampleApp : Application() {
    lateinit var source: InboxSource
        private set

    override fun onCreate() {
        super.onCreate()
        source = FlavorSource(this)
    }
}
