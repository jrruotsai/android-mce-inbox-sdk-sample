package sample.inbox

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.salesforce.marketingcloud.inboxfeature.InboxMessageManager
import com.salesforce.marketingcloud.inboxmodels.InboxMessage
import java.util.concurrent.Executors

/** One visible Inbox at a time. Reads and bank lookups run on a serial worker. */
internal class AuthorizedInbox(app: Application, private val authority: DeliveryAuthority) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs = app.getSharedPreferences("inbox_rate", 0)
    private var lastRefresh: Long? = null
    @Volatile private var active: Watch? = null

    private inner class Watch(val owner: Session, val deliver: (List<Notice>) -> Unit) {
        var manager: InboxMessageManager? = null
        var device: () -> String? = { null }
        var pendingRefresh = false
        var visible = emptyMap<String, Row>()
        // Only invalidation advances this generation. Ordinary SDK changes stay in FIFO order.
        var revision = 0L
        val pending = ReadBack()
        var scheduled = false
        val probe = Runnable {
            scheduled = false
            if (active === this && pending.consume()) readLocal(this)
        }
        val changed = InboxMessageManager.InboxResponseListener { _, _ -> main.post { read(this) } }
        @Volatile var refreshing = false
        val completed = InboxMessageManager.InboxRefreshListener { success, _ ->
            main.post {
                refreshing = false
                // Keep the authorized snapshot on a failed/throttled refresh. Its expiry still runs.
                if (success && active === this) read(this)
            }
        }
        val expire = Runnable {
            if (active === this) {
                invalidate()
                read(this)
            }
        }
    }

    fun watch(owner: Session, deliver: (List<Notice>) -> Unit): AutoCloseable {
        close()
        val next = Watch(owner, deliver)
        active = next
        return AutoCloseable { if (active === next) close() }
    }

    fun attach(owner: Session, manager: InboxMessageManager, device: () -> String?) {
        val item = active?.takeIf { it.owner == owner } ?: return
        item.device = device
        if (item.manager == null) {
            item.manager = manager
            manager.registerInboxResponseListener(item.changed)
        }
        read(item)
        if (item.pendingRefresh) refresh(owner)
    }

    fun invalidate() {
        val item = active ?: return
        item.revision++
        item.pending.clear()
        cancelProbe(item)
        main.removeCallbacks(item.expire)
        item.visible = emptyMap()
        item.deliver(emptyList())
    }

    fun close() {
        val item = active ?: return
        active = null
        item.pending.clear()
        cancelProbe(item)
        main.removeCallbacks(item.expire)
        item.visible = emptyMap()
        item.manager?.let { manager ->
            manager.unregisterInboxResponseListener(item.changed)
            // Serialized with any already queued refresh.
            worker.execute { manager.unregisterInboxRefreshListener(item.completed) }
        }
    }

    fun refresh(session: Session) {
        val item = active?.takeIf { it.owner == session } ?: return
        val manager = item.manager
        if (manager == null) {
            item.pendingRefresh = true
            return
        }
        item.pendingRefresh = false
        if (item.currentDevice() == null) return invalidate()
        worker.execute {
            if (active !== item || item.refreshing) return@execute
            val elapsed = SystemClock.elapsedRealtime()
            val wall = System.currentTimeMillis()
            if (lastRefresh?.let { elapsed - it < 60_000L } == true ||
                wall - prefs.getLong("last", 0L) < 60_000L) return@execute
            if (!prefs.edit().putLong("last", wall).commit() || active !== item) return@execute
            lastRefresh = elapsed
            item.refreshing = true
            runCatching { manager.refreshInbox(item.completed) }.onFailure { item.refreshing = false }
        }
    }

    fun authorizeDetail(session: Session, row: Notice, show: () -> Unit) {
        val item = active?.takeIf { it.owner == session } ?: return
        val shown = item.visible[row.id]?.takeIf { it.value == row } ?: return
        val device = item.currentDevice() ?: return invalidate()
        val ticket = item.revision
        worker.execute {
            if (active !== item) return@execute
            val proof = authority.verify(session, device, shown.candidate, System.currentTimeMillis())
            main.post {
                if (active !== item || ticket != item.revision) return@post
                val latest = item.visible[row.id] ?: return@post
                if (latest.candidate != shown.candidate || !latest.value.sameContent(row)) return@post
                val now = System.currentTimeMillis()
                if (item.currentDevice() == device && minOf(shown.expires, latest.expires) > now &&
                    proof != null && proof.category == row.category &&
                    (row.approvedTaps.isEmpty() || proof.tap in row.approvedTaps) &&
                    validGrant(proof, session, device, row.id, now)) {
                    // A shorter reauthorization must reach the timer, list, detail and media checks.
                    if (proof.expiresAt < latest.expires) {
                        publish(item, item.visible.values.map {
                            if (it === latest) it.clamp(proof.expiresAt) else it
                        })
                    }
                    show()
                } else invalidate()
            }
        }
    }

    fun opened(session: Session, row: Notice, complete: (OpenResult) -> Unit) {
        val item = active?.takeIf { it.owner == session } ?: return complete(OpenResult.REJECTED)
        val shown = item.visible[row.id]?.takeIf { it.value == row }
            ?: return complete(OpenResult.REJECTED)
        read(item, Opening(shown, complete))
    }

    fun returned(session: Session, row: Notice) {
        val item = active?.takeIf { it.owner == session } ?: return
        val shown = item.visible[row.id] ?: return
        if (!shown.value.read && shown.value.sameContent(row) &&
            minOf(row.validUntil, shown.expires) > System.currentTimeMillis()) readLocal(item)
    }

    private fun Watch.currentDevice(): String? = runCatching { device() }.getOrNull()?.takeIf { it.isNotBlank() }

    private data class Opening(val row: Row, val complete: (OpenResult) -> Unit)
    private data class Row(
        val value: Notice, val message: InboxMessage, val expires: Long, val candidate: Candidate,
        val proof: DeliveryGrant
    ) {
        fun clamp(deadline: Long): Row = if (deadline >= expires) this else
            copy(value = value.copy(validUntil = deadline), expires = deadline)
    }

    private fun cancelProbe(item: Watch) {
        main.removeCallbacks(item.probe)
        item.scheduled = false
    }

    private fun publish(item: Watch, rows: List<Row>) {
        if (active !== item) return
        val now = System.currentTimeMillis()
        val valid = rows.filter { it.expires > now }
        item.visible = valid.associateBy { it.value.id }
        main.removeCallbacks(item.expire)
        valid.minOfOrNull { it.expires }?.let { main.postDelayed(item.expire, it - now) }
        val values = valid.map { it.value }
        item.pending.observe(values, now)
        val delay = item.pending.nextDelay()
        if (delay == null) cancelProbe(item)
        else if (!item.scheduled) {
            item.scheduled = true
            main.postDelayed(item.probe, delay)
        }
        item.deliver(values)
    }

    private fun read(item: Watch, opening: Opening? = null) {
        if (active !== item) return
        val manager = item.manager ?: return
        val device = item.currentDevice() ?: return invalidate()
        val ticket = item.revision
        worker.execute {
            if (active !== item) return@execute
            val rows = runCatching {
                unambiguous(manager.getMessages(), { it.id }) {
                    candidate(it.id, it.customKeys, it.notificationMessage?.customKeys)
                }.mapNotNull { (message, candidate) ->
                    if (message.deleted) return@mapNotNull null
                    val grant = authority.verify(item.owner, device, candidate, System.currentTimeMillis())
                        ?: return@mapNotNull null
                    authorizedRow(item.owner, device, message, grant, candidate)
                }
            }.getOrElse { emptyList() }
            main.post {
                if (active !== item) return@post
                if (ticket != item.revision) return@post
                if (item.currentDevice() != device) return@post invalidate()
                val now = System.currentTimeMillis()
                val valid = rows.map { fresh ->
                    val previous = item.visible[fresh.value.id]
                    if (previous?.candidate == fresh.candidate) fresh.clamp(previous.expires) else fresh
                }.filter { it.expires > now }
                if (opening != null) {
                    val opened = opening.row
                    val hit = valid.singleOrNull { it.candidate == opened.candidate }
                    val visible = item.visible[opened.value.id]
                    if (hit != null && visible?.candidate == opened.candidate && canCommitRead(
                            active?.owner, item.owner, item.currentDevice(), device, item.revision, ticket,
                            visible.value, opened.value, hit.value, now
                        )) {
                        val outcome = dispatchOpen(hit.value.read,
                            { manager.trackMessageOpenEvent(hit.message) },
                            {
                                // Tracking can take time. Recheck identity and grant immediately before writing.
                                if (active === item && canCommitRead(
                                        active?.owner, item.owner, item.currentDevice(), device,
                                        item.revision, ticket, item.visible[hit.value.id]?.value,
                                        opened.value, hit.value, System.currentTimeMillis()
                                    )) manager.setMessageRead(hit.message)
                            })
                        if (active !== item || item.revision != ticket) return@post
                        if (item.currentDevice() != device) return@post invalidate()
                        item.pending.requested(hit.value)
                        opening.complete(outcome)
                    } else opening.complete(OpenResult.REJECTED)
                }
                publish(item, valid)
            }
        }
    }

    // Read the SDK store only. No refreshInbox, grant lookup, event or write. A local probe
    // can remove an invalid row or reflect SDK read state, never grant or extend visibility.
    private fun readLocal(item: Watch) {
        val manager = item.manager ?: return
        val device = item.currentDevice() ?: return invalidate()
        val ticket = item.revision
        val before = item.visible
        worker.execute {
            if (active !== item) return@execute
            val snapshot = runCatching {
                unambiguous(manager.getMessages(), { it.id }) {
                    candidate(it.id, it.customKeys, it.notificationMessage?.customKeys)
                }.mapNotNull { (message, key) ->
                    val prior = before[key.id] ?: return@mapNotNull null
                    if (message.deleted || key != prior.candidate) return@mapNotNull null
                    authorizedRow(item.owner, device, message, prior.proof, key)
                }.associateBy { it.value.id }
            }.getOrNull()
            main.post {
                if (active !== item || item.revision != ticket) return@post
                if (item.currentDevice() != device) return@post invalidate()
                val values = item.visible.values.mapNotNull { current ->
                    val old = before[current.value.id]
                    if (snapshot == null || old?.candidate != current.candidate ||
                        !old.value.sameContent(current.value)) return@mapNotNull current
                    val fresh = snapshot[current.value.id] ?: return@mapNotNull null
                    if (!current.value.sameContent(fresh.value)) return@mapNotNull null
                    current.copy(value = current.value.copy(read = fresh.value.read))
                        .clamp(fresh.expires)
                }
                publish(item, values)
            }
        }
    }

    private fun authorizedRow(
        session: Session, device: String, message: InboxMessage, grant: DeliveryGrant, candidate: Candidate
    ): Row? {
        val now = System.currentTimeMillis()
        if (!validGrant(grant, session, device, message.id, now)) return null
        val expires = minOf(grant.expiresAt, message.endDateUtc?.time ?: Long.MAX_VALUE)
        if (expires <= now || (message.startDateUtc?.time ?: 0) > now) return null
        val sent = message.sendDateUtc?.time ?: return null
        val push = message.notificationMessage
        val url = message.action?.takeIf {
            it.type == InboxMessage.InboxAction.Type.OTHER || it.type == InboxMessage.InboxAction.Type.APP_URL
        }?.value
        val tap = verifiedTap(message.messageType == InboxMessage.InboxMessageType.PCTI,
            push?.id, push?.url, url, grant)
        val content = message.inboxMessage?.text?.takeIf { it.isNotBlank() }
        val excerpt = message.subtitle?.text ?: push?.subtitle ?: push?.alert ?: content.orEmpty().take(60)
        if (content == null && excerpt.isBlank()) return null
        return Row(
            Notice(
                id = message.id, category = grant.category,
                title = message.subject?.text ?: push?.title.orEmpty(),
                summary = excerpt,
                body = content ?: "$excerpt\n\n本則通知僅提供摘要。",
                sentAt = sent, read = message.read,
                link = (url ?: push?.url)?.takeIf { approvedPicture(it) != null },
                approvedTaps = setOfNotNull(tap),
                image = (message.media?.url ?: push?.mediaUrl)?.takeIf { approvedPicture(it) != null },
                validUntil = expires
            ), message, expires, candidate, grant
        )
    }
}
