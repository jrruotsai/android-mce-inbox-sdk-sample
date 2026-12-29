package sample.inbox

/** Untrusted transport hints. A verified mapping is always required, including for the first login. */
data class References(val ownerRef: String, val messageRef: String)

internal data class Candidate(val id: String, val refs: References?)

/** An empty set of hints can only use an independent, authoritative Inbox ID mapping.
 * A malformed pair or a conflict never falls back to another interpretation. */
internal fun candidate(
    id: String, inbox: Map<String, String>?, push: Map<String, String>?
): Candidate? {
    if (id.isBlank()) return null
    val format = Regex("[A-Za-z0-9_-]{1,128}")
    var pair: References? = null
    for (fields in listOfNotNull(inbox, push)) {
        val keys = fields.keys.filter { it.lowercase() in setOf("owner_ref", "msg_ref") }
        if (keys.isEmpty()) continue
        if (keys.toSet() != setOf("owner_ref", "msg_ref")) return null
        val owner = fields["owner_ref"] ?: return null
        val message = fields["msg_ref"] ?: return null
        if (!format.matches(owner) || !format.matches(message) || owner == message) return null
        val next = References(owner, message)
        if (pair != null && pair != next) return null
        pair = next
    }
    return Candidate(id, pair)
}

/** Reject ambiguous IDs before filtering. Missing an entry never makes a duplicate safe. */
internal fun <T> unambiguous(items: List<T>, id: (T) -> String, parse: (T) -> Candidate?): List<Pair<T, Candidate>> {
    val parsed = items.map { it to parse(it) }
    val ids = items.groupingBy(id).eachCount()
    val refs = parsed.mapNotNull { it.second?.refs?.messageRef }.groupingBy { it }.eachCount()
    return parsed.mapNotNull { (item, row) ->
        row ?: return@mapNotNull null
        if (ids[row.id] != 1 || row.refs?.let { refs[it.messageRef] != 1 } == true) null else item to row
    }
}

internal fun DeliveryAuthority.verify(
    session: Session, device: String, row: Candidate, now: Long
): DeliveryGrant? {
    val proof = runCatching { lookup(session, device, row.id, row.refs) }.getOrNull() ?: return null
    // An independent mapping must also agree with any received references.
    return proof.takeIf {
        it.references == row.refs && validGrant(it, session, device, row.id, now)
    }
}

/** A push ID is not assumed to be an Inbox ID. Require the exact verified route for this row. */
internal fun verifiedTap(
    pcti: Boolean, pushId: String?, pushUrl: String?, inboxUrl: String?, grant: DeliveryGrant
): Tap? {
    if (!pcti || pushId == null) return null
    return parseTap(pushId, pushUrl)?.takeIf { it == grant.tap && it.target.route == inboxUrl }
}

/** Read state and the effective grant deadline may change while work is in the FIFO. */
internal fun Notice.sameContent(other: Notice): Boolean =
    this == other.copy(read = read, validUntil = validUntil)

internal fun canCommitRead(
    active: Session?, expected: Session, actualDevice: String?, expectedDevice: String,
    revision: Long, ticket: Long, visible: Notice?, opened: Notice, fresh: Notice?, now: Long
): Boolean = active == expected && actualDevice == expectedDevice && expectedDevice.isNotBlank() &&
    revision == ticket && visible != null && fresh != null &&
    visible.sameContent(opened) && fresh.sameContent(opened) &&
    minOf(visible.validUntil, opened.validUntil, fresh.validUntil) > now
