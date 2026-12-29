package sample.inbox

/**
 * Bank integration point. Consult authenticated, unexpired send-time evidence for
 * this session, recipient, application and device. Reject duplicate, revoked,
 * ambiguous or missing evidence. Never infer the recipient from SDK payload fields.
 * Called on the Inbox worker, including a fresh check when a detail is opened.
 */
fun interface DeliveryAuthority {
    // Hints are untrusted. Never echo them as proof. Null requires an independent ID binding.
    fun lookup(session: Session, deviceId: String, inboxId: String, hints: References?): DeliveryGrant?
}

data class DeliveryGrant(
    val session: Session,
    val deviceId: String,
    val inboxId: String,
    val category: String,
    val expiresAt: Long,
    val references: References? = null,
    // Optional separately verified raw push ID and destination, bound to this exact Inbox ID.
    val tap: Tap? = null
)

internal val denyUnverified = DeliveryAuthority { _, _, _, _ -> null }

/** Validate the bank's verified result against the exact active login and local Inbox row. */
internal fun validGrant(
    grant: DeliveryGrant?, active: Session?, device: String?, inboxId: String?, now: Long
): Boolean =
    grant != null && active != null && active.account.isNotBlank() && active.epoch > 0 &&
        !device.isNullOrBlank() && !inboxId.isNullOrBlank() && now > 0 &&
        grant.session == active && grant.deviceId == device && grant.inboxId == inboxId &&
        grant.expiresAt > now && (grant.category == "重要" || grant.category == "優惠")
