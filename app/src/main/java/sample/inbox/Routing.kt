package sample.inbox

enum class Target(val route: String) {
    DEPOSIT("bankapp://deposit/apply"), DETAIL("bankapp://inbox/detail")
}

data class Tap(val rawId: String, val target: Target)

internal fun parseTap(id: String, url: String?): Tap? {
    if (id.isBlank() || id.length > 256) return null
    return Target.entries.singleOrNull { it.route == url }?.let { Tap(id, it) }
}

/** An opaque one-use handle is the only value placed in the explicit launch intent.
 * Process death, logout or a different login invalidate the handle. This does not prove ownership.
 */
internal class LaunchQueue {
    private data class Entry(val session: Session, val tap: Tap, val until: Long)
    private var current: Session? = null
    private val entries = linkedMapOf<String, Entry>()

    @Synchronized fun reset(owner: Session?) {
        entries.clear()
        current = owner
    }

    @Synchronized fun offer(tap: Tap?, now: Long): String? {
        val owner = current ?: return null
        if (tap == null) return null
        if (entries.size >= 32) entries.remove(entries.keys.first())
        val token = java.util.UUID.randomUUID().toString()
        entries[token] = Entry(owner, tap, now + 300_000)
        return token
    }

    @Synchronized fun take(token: String?, owner: Session?, now: Long): Tap? {
        val entry = entries.remove(token ?: return null) ?: return null
        return entry.tap.takeIf { current == owner && owner == entry.session && now < entry.until }
    }
}

internal val launches = LaunchQueue()
internal const val LAUNCH_KEY = "sample.inbox.action"
internal const val GENERIC_TITLE = "通知中心"
internal const val GENERIC_BODY = "您有新通知，請登入查看。"

