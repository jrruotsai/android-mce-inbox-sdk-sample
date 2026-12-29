package sample.inbox

/**
 * One per active watch, touched only on the main thread. Follow-up reads never issue
 * a second write. A separate local check may be requested when leaving a detail.
 */
internal class ReadBack {
    private data class Pending(val opened: Notice, var index: Int = 0)
    private val pending = mutableMapOf<String, Pending>()
    private val delays = longArrayOf(100L, 300L, 750L, 1500L)

    fun requested(item: Notice) {
        if (!item.read) pending.putIfAbsent(item.id, Pending(item))
    }

    fun observe(rows: List<Notice>, now: Long) {
        pending.entries.removeAll { (id, entry) ->
            val current = rows.singleOrNull { it.id == id }
            current == null || current.read || !current.sameContent(entry.opened) ||
                minOf(entry.opened.validUntil, current.validUntil) <= now
        }
    }

    fun nextDelay(): Long? = pending.values.minOfOrNull { delays[it.index] }

    fun consume(): Boolean {
        if (pending.isEmpty()) return false
        pending.entries.removeAll { ++it.value.index == delays.size }
        return true
    }

    fun clear() = pending.clear()
}

// Dispatch is not evidence of persistence. Keep the two SDK operations independent.
// An exception may occur after a side effect, so neither operation is replayed.
internal fun dispatchOpen(
    alreadyRead: Boolean, track: () -> Unit, requestRead: () -> Unit
): OpenResult {
    var error = false
    try { track() } catch (_: Exception) { error = true }
    if (!alreadyRead) {
        try { requestRead() } catch (_: Exception) { error = true }
    }
    return if (error) OpenResult.SDK_ERROR else OpenResult.DISPATCHED
}
