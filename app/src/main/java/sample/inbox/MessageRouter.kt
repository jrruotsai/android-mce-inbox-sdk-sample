package sample.inbox

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.salesforce.marketingcloud.pushfeature.push.PushMessageManager

/**
 * Use data-only messages on the bank channel. An FCM notification payload can be
 * displayed by Android in the background without calling onMessageReceived.
 */
class MessageRouter : FirebaseMessagingService() {
    private val source get() = (application as SampleApp).source as FlavorSource

    override fun onNewToken(token: String) {
        source.newToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (PushMessageManager.isMarketingCloudPush(message)) {
            source.receive(message)
        } else {
            source.bankConnector?.receive(message)
        }
    }
}

// Replace with the bank's existing FCM connector. Provider routing does not authenticate a sender.
interface BankConnector {
    fun tokenChanged(token: String)
    fun receive(message: RemoteMessage)
}
