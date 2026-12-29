package sample.inbox

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.salesforce.marketingcloud.MarketingCloudConfig
import com.salesforce.marketingcloud.inboxfeature.config.InboxFeatureConfig
import com.salesforce.marketingcloud.pushfeature.config.PushFeatureConfig
import com.salesforce.marketingcloud.pushfeature.notifications.NotificationCustomizationOptions
import com.salesforce.marketingcloud.pushfeature.notifications.NotificationManager
import com.salesforce.marketingcloud.sfmcsdk.SFMCSdkModuleConfig

internal fun Context.canNotify(): Boolean =
    (Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) &&
        NotificationManagerCompat.from(this).areNotificationsEnabled() &&
        getSystemService(android.app.NotificationManager::class.java)
            .getNotificationChannel(NotificationManager.DEFAULT_CHANNEL_ID)?.importance !=
            android.app.NotificationManager.IMPORTANCE_NONE

internal fun prepareMce(app: Application): SFMCSdkModuleConfig? {
    val url = Uri.parse(BuildConfig.MCE_URL)
    if (listOf(BuildConfig.MCE_APP_ID, BuildConfig.MCE_TOKEN, BuildConfig.MCE_MID).any { it.isBlank() } ||
        url.scheme != "https" || url.host.isNullOrBlank() || url.userInfo != null) return null
    val firebase = FirebaseOptions.fromResource(app) ?: return null
    if (firebase.apiKey.isNullOrBlank() || firebase.projectId.isNullOrBlank() ||
        firebase.gcmSenderId.isNullOrBlank()) return null

    val config = SFMCSdkModuleConfig.build {
        engagementModuleConfig = MarketingCloudConfig.builder()
            .setApplicationId(BuildConfig.MCE_APP_ID)
            .setAccessToken(BuildConfig.MCE_TOKEN)
            .setMarketingCloudServerUrl(BuildConfig.MCE_URL)
            .setMid(BuildConfig.MCE_MID)
            .setDelayRegistrationUntilContactKeyIsSet(true)
            .setAnalyticsEnabled(true)
            .setPiAnalyticsEnabled(false)
            .build(app)
        // The application owns FCM token retrieval. Do not set an SDK sender ID.
        pushFeatureModuleConfig = PushFeatureConfig.builder()
            .setNotificationCustomizationOptions(genericNotification())
            .setShouldShowNotificationListener { app.canNotify() }
            .build()
        inboxFeatureModuleConfig = InboxFeatureConfig.builder()
            .setInboxEnabled(true)
            .setMarkMessageReadOnInboxNotificationOpen(false)
            .build()
    }
    FirebaseApp.initializeApp(app, firebase)
    return config
}

private val launchProvider = NotificationManager.NotificationLaunchIntentProvider { context, message ->
    val token = launches.offer(parseTap(message.id, message.url), android.os.SystemClock.elapsedRealtime())
    val intent = Intent(context, MainActivity::class.java)
    if (token != null) {
        intent.action = "sample.inbox.OPEN.$token"
        intent.putExtra(LAUNCH_KEY, token)
    }
    PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
}

private fun genericNotification() = NotificationCustomizationOptions.create(
    NotificationManager.NotificationBuilder { context, message ->
        // Keep the generic builder. Do not expose title, payload, media or URL on the lock screen.
        val launch = launchProvider.getNotificationPendingIntent(context, message)
        NotificationCompat.Builder(context, NotificationManager.createDefaultNotificationChannel(context))
            .setSmallIcon(R.drawable.ic_notice)
            .setContentTitle(GENERIC_TITLE)
            .setContentText(GENERIC_BODY)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(launch)
            .setAutoCancel(true)
    }
)
