package sample.inbox

import android.app.Application
import android.os.Handler
import android.os.Looper
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.RemoteMessage
import com.salesforce.marketingcloud.MarketingCloudSdk
import com.salesforce.marketingcloud.inboxfeature.InboxFeature
import com.salesforce.marketingcloud.inboxfeature.InboxMessageManager
import com.salesforce.marketingcloud.pushfeature.PushFeature
import com.salesforce.marketingcloud.pushfeature.push.PushMessageManager
import com.salesforce.marketingcloud.registration.RegistrationManager
import com.salesforce.marketingcloud.sfmcsdk.InitializationStatus
import com.salesforce.marketingcloud.sfmcsdk.SFMCSdk

enum class RegistrationState { UNAVAILABLE, SIGNED_OUT, PENDING, LOCAL_ONLY, CALLBACK_RECEIVED, FAILED }

/** Application-scoped. The host invokes the InboxSource methods on the main thread. */
class FlavorSource(
    private val app: Application,
    authority: DeliveryAuthority = denyUnverified,
    internal val bankConnector: BankConnector? = null
) : InboxSource {
    private val main = Handler(Looper.getMainLooper())
    private val feed = AuthorizedInbox(app, authority)
    private var ready = false
    private var push: PushMessageManager? = null
    private var inbox: InboxMessageManager? = null
    private var tokenRevision = 0L
    private var current: Login? = null
    var registrationState = RegistrationState.UNAVAILABLE
        private set

    private class Login(val session: Session) {
        var unregister: (() -> Unit)? = null
        var device: (() -> String?)? = null
    }

    private val configured = runCatching {
        val config = prepareMce(app) ?: return@runCatching false
        SFMCSdk.configure(app, config) { result ->
            main.post {
                if (result.status == InitializationStatus.SUCCESS) startModules()
                else registrationState = RegistrationState.FAILED
            }
        }
        true
    }.getOrDefault(false)

    private fun startModules() {
        ready = true
        registrationState = RegistrationState.SIGNED_OUT
        PushFeature.requestSdk { feature ->
            main.post {
                push = feature.getPushMessageManager()
                syncPermission()
                requestToken()
            }
        }
        if (InboxFeature.isReady()) InboxFeature.requestSdk { feature ->
            main.post {
                if (feature.isInboxEnabled()) {
                    inbox = feature.getInboxMessageManager()
                    connect()
                }
            }
        }
        current?.let(::bind)
    }

    override fun syncPermission() {
        // This mirrors OS delivery capability only. Server-side marketing consent is separate.
        val manager = push ?: return
        val allowPush = app.canNotify()
        if (allowPush == manager.isPushEnabled()) return
        if (allowPush) manager.enablePush() else manager.disablePush()
    }

    // Registration is device-scoped. A token rotation must win over a stale getToken task.
    private fun requestToken() {
        val revision = tokenRevision
        FirebaseMessaging.getInstance().token.addOnSuccessListener { value ->
            if (revision == tokenRevision && value.isNotBlank()) {
                bankConnector?.tokenChanged(value)
                push?.setPushToken(value)
            }
        }
    }

    internal fun newToken(value: String) {
        if (value.isBlank()) return
        bankConnector?.tokenChanged(value)
        if (!configured) return
        main.post {
            val revision = ++tokenRevision
            PushFeature.requestSdk { feature ->
                main.post {
                    if (revision == tokenRevision) feature.getPushMessageManager().setPushToken(value)
                }
            }
        }
    }

    internal fun receive(message: RemoteMessage) {
        if (configured) PushFeature.requestSdk { feature ->
            feature.getPushMessageManager().handleMessage(message)
        }
    }

    override fun login(session: Session) {
        logout()
        if (!configured || session.account.isBlank() || session.account != session.account.trim()) return
        val login = Login(session)
        current = login
        registrationState = RegistrationState.PENDING
        if (ready) bind(login)
    }

    private fun bind(login: Login) {
        registrationState = RegistrationState.PENDING
        MarketingCloudSdk.requestSdk { engagement ->
            SFMCSdk.requestSdk { sdk ->
                main.post {
                    if (current !== login) return@post
                    val key = login.session.account
                    val reg = engagement.registrationManager
                    val device = reg.deviceId
                    if (device.isBlank()) {
                        registrationState = RegistrationState.FAILED
                        return@post
                    }
                    login.device = {
                        device.takeIf {
                            current === login && reg.deviceId == device &&
                                sdk.identity.profileId == key && reg.contactKey == key
                        }
                    }
                    val listener = RegistrationManager.RegistrationEventListener { event ->
                        main.post callback@{
                            if (current !== login) return@callback
                            if (login.device?.invoke() == null) {
                                feed.invalidate()
                                registrationState = RegistrationState.PENDING
                                return@callback
                            }
                            if (event.contactKey == key && event.deviceId == device &&
                                event.appId == BuildConfig.MCE_APP_ID &&
                                event.pushEnabled == reg.isPushEnabled &&
                                event.systemToken == reg.systemToken) {
                                registrationState = RegistrationState.CALLBACK_RECEIVED
                                connect()
                            }
                        }
                    }
                    reg.registerForRegistrationEvents(listener)
                    login.unregister = { reg.unregisterForRegistrationEvents(listener) }
                    if (login.device?.invoke() == null) {
                        val accepted = runCatching { sdk.identity.edit { profileId = key } }.getOrDefault(false)
                        if (!accepted) {
                            registrationState = RegistrationState.FAILED
                            return@post
                        }
                    }
                    if (login.device?.invoke() != null) {
                        registrationState = RegistrationState.LOCAL_ONLY
                        connect()
                    }
                }
            }
        }
    }

    private fun connect() {
        val login = current ?: return
        val manager = inbox ?: return
        val device = login.device ?: return
        if (device() != null) feed.attach(login.session, manager, device)
    }

    override fun logout() {
        val previous = current
        current = null
        feed.close()
        previous?.unregister?.invoke()
        // The SDK cannot clear a contact key. Never substitute a shared or anonymous profile.
        registrationState = if (ready) RegistrationState.SIGNED_OUT else RegistrationState.UNAVAILABLE
    }

    override fun watch(session: Session, deliver: (List<Notice>) -> Unit): AutoCloseable {
        deliver(emptyList())
        if (current?.session != session) return AutoCloseable {}
        return feed.watch(session, deliver).also { connect() }
    }

    override fun refresh(session: Session) = feed.refresh(session)

    override fun authorizeDetail(session: Session, item: Notice, show: () -> Unit) =
        feed.authorizeDetail(session, item, show)

    override fun opened(session: Session, item: Notice, complete: (OpenResult) -> Unit) =
        feed.opened(session, item, complete)

    override fun returned(session: Session, item: Notice) = feed.returned(session, item)
}
