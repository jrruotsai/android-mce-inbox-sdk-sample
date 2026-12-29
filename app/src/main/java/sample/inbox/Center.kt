package sample.inbox

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.atomic.AtomicLong

enum class Section(val label: String) { ALL("所有通知"), OFFERS("優惠通知"), INBOX("MCE Inbox") }

fun interface BankFeed {
    fun notices(session: Session): List<Notice>
}

class Center(
    private val source: InboxSource,
    private val bank: BankFeed,
    private val onMain: (() -> Unit) -> Unit
) {
    private companion object { val generation = AtomicLong() }
    var session by mutableStateOf<Session?>(null)
        private set
    var section by mutableStateOf(Section.INBOX)
        private set
    var rows by mutableStateOf(emptyList<Notice>())
        private set
    var detail by mutableStateOf<Notice?>(null)
        private set
    var deposit by mutableStateOf<Notice?>(null)
        private set
    private data class Pending(val owner: Session, val tap: Tap, val until: Long)
    private var pending: Pending? = null
    private var listener: AutoCloseable? = null
    private var active = false
    private var revision = 0L
    private var selection = 0L
    private var attempt: LoginAttempt? = null
    private var dispatching = false
    private var outcome: OpenResult? = null
    private val bankReads = mutableSetOf<String>()

    internal fun beginLogin(): LoginAttempt {
        endSession()
        return LoginAttempt().also { attempt = it }
    }

    internal fun authenticated(original: LoginAttempt, account: String) {
        if (original !== attempt || session != null) return
        if (account.isBlank() || account != account.trim()) return endSession()
        val next = Session(account, generation.incrementAndGet())
        session = next
        launches.reset(next)
        source.login(next)
        connect()
    }

    internal fun expired(original: LoginAttempt) {
        if (original === attempt) endSession()
    }

    // Shared by explicit logout and authentication expiry.
    fun endSession() {
        attempt = null
        launches.reset(null)
        session = null
        disconnect()
        bankReads.clear()
        section = Section.INBOX
        source.logout()
    }

    fun select(next: Section) {
        if (next == section) return
        disconnect()
        section = next
        connect()
    }

    fun visibility(visible: Boolean) {
        if (active == visible) return
        active = visible
        if (visible) connect() else disconnect()
    }

    private fun disconnect() {
        revision++
        pending = null
        deposit = null
        listener?.close()
        listener = null
        rows = emptyList()
        detail = null
    }

    private fun connect() {
        val captured = session ?: return
        if (!active) return
        if (section != Section.INBOX) {
            publish(bank.notices(captured)
                .filter { section == Section.ALL || it.category == "優惠" }
                .map { it.copy(read = it.read || it.id in bankReads) })
            return
        }
        val ticket = ++revision
        listener = source.watch(captured) { items ->
            onMain {
                if (captured == session && revision == ticket && active) publish(items)
            }
        }
        source.refresh(captured)
    }

    private fun publish(items: List<Notice>) {
        val now = System.currentTimeMillis()
        rows = items.groupBy { it.id }.values.mapNotNull { it.singleOrNull() }
            .filter { it.id.isNotBlank() && it.validUntil > now }.sortedByDescending { it.sentAt }
        detail = detail?.let { open -> rows.singleOrNull { it.sameContent(open) } }
        deposit = deposit?.let { open -> rows.singleOrNull { it.sameContent(open) } }
        resolvePending()
    }

    fun route(owner: Session, tap: Tap) {
        if (!active || owner != session || tap.rawId.isBlank()) return
        select(Section.INBOX)
        back()
        pending = Pending(owner, tap, System.currentTimeMillis() + 60_000L)
        resolvePending()
    }

    private fun resolvePending() {
        val next = pending ?: return
        if (next.owner != session || System.currentTimeMillis() >= next.until) {
            pending = null
            return
        }
        val matches = rows.filter { row -> row.approvedTaps.any { it.rawId == next.tap.rawId } }
        if (matches.isEmpty()) return // Wait for this session's next successful PCTI refresh.
        pending = null
        val row = matches.singleOrNull()?.takeIf { it.approvedTaps.singleOrNull() == next.tap } ?: return
        open(next.owner, row, next.tap.target, next.until)
    }

    fun selectItem(item: Notice, owner: Session? = session) {
        open(owner ?: return, item, Target.DETAIL, Long.MAX_VALUE)
    }

    fun selectDeposit(owner: Session, item: Notice) {
        if (section != Section.INBOX || owner != session || !active || item !in rows) return
        val tap = item.approvedTaps.singleOrNull() ?: return
        if (tap.target != Target.DEPOSIT || tap.rawId.isBlank()) return
        if (rows.count { r -> r.approvedTaps.any { it.rawId == tap.rawId } } != 1) return
        open(owner, item, Target.DEPOSIT, Long.MAX_VALUE)
    }

    private fun open(user: Session, item: Notice, target: Target, until: Long) {
        if (!active || user != session || item !in rows) return
        pending = null
        val tick = revision
        val choice = ++selection
        val show = {
            val latest = rows.singleOrNull { it.sameContent(item) }
            if (active && tick == revision && choice == selection && user == session && latest != null &&
                System.currentTimeMillis() < minOf(item.validUntil, latest.validUntil, until)) {
                dispatching = false
                outcome = null
                detail = latest.takeIf { target == Target.DETAIL }
                deposit = latest.takeIf { target == Target.DEPOSIT }
            }
        }
        if (section == Section.INBOX) source.authorizeDetail(user, item, show) else show()
    }

    // Called only once the authorized detail has been composed and laid out.
    fun rendered(owner: Session, item: Notice) {
        if (!showing(owner, item) || dispatching || outcome != null) return
        if (section == Section.INBOX) {
            val choice = selection
            val ticket = revision
            dispatching = true
            // Submission and SDK read-back are different events. Only published rows drive counts.
            val complete = { result: OpenResult ->
                if (dispatching && ticket == revision && selection == choice && session == owner) {
                    dispatching = false
                    outcome = result.takeUnless { it == OpenResult.REJECTED }
                }
            }
            try {
                source.opened(owner, item, complete)
            } catch (_: Exception) {
                complete(OpenResult.SDK_ERROR)
            }
        } else {
            outcome = OpenResult.DISPATCHED
            bankReads += item.id
            publish(rows.map { if (it.id == item.id) it.copy(read = true) else it })
        }
    }

    fun showing(owner: Session, item: Notice) = active && owner == session && item == detail &&
        item in rows && System.currentTimeMillis() < item.validUntil

    fun authorizeAction(owner: Session, item: Notice, block: () -> Unit) {
        if (!showing(owner, item) || section != Section.INBOX) return
        val choice = selection
        val ticket = revision
        source.authorizeDetail(owner, item) {
            if (selection == choice && ticket == revision && showing(owner, item)) block()
        }
    }

    fun back() {
        val previous = detail
        val owner = session
        selection++
        pending = null
        detail = null
        deposit = null
        if (active && section == Section.INBOX && previous != null && owner != null &&
            (dispatching || outcome != null) && !previous.read) {
            source.returned(owner, previous)
        }
    }
}
