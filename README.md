# MCE MobilePush SDK 12 函式寫法參考（Android）

這份 Kotlin 範例示範 Marketing Cloud Engagement（MCE）SDK 12.0.0 的常用函式怎麼寫，供 App 開發人員參考。內容涵蓋初始化、FCM Token、Contact Key、接收推播、Inbox 與已讀。

[整體流程](#flow) · [1 初始化](#init) · [2 Token](#token) · [3 Contact Key](#contact-key) · [4 接收推播](#push) · [5 Inbox](#inbox) · [6 已讀](#read-state) · [7 點擊推播](#journey) · [不要使用的寫法](#avoid) · [執行範例](#build)

**怎麼看這份文件：** 每一節先列函式，再附範例中的程式片段。片段直接取自本專案，點「範例位置」可以看完整程式。定存、優惠等名稱只是示範內容，請換成自己的功能。

> 本專案用來參考寫法，不是可以直接上線的成品。

<a id="flow"></a>
<a id="functions"></a>
<a id="sdk12"></a>
## 整體流程

| 順序 | 什麼時候 | 做什麼 | 主要函式 |
| --- | --- | --- | --- |
| 1 | App 啟動 | 初始化 SDK | `SFMCSdk.configure()` |
| 2 | 初始化成功，或 Token 更新 | 把 FCM Token 交給 SDK | `setPushToken()` |
| 3 | 登入成功 | 設定 Contact Key | `identity.edit { profileId = key }` |
| 4 | 收到推播 | 把 MCE 推播交給 SDK | `isMarketingCloudPush()`、`handleMessage()` |
| 5 | 進入通知中心 | 更新並讀取 Inbox | `refreshInbox()`、`getMessages()` |
| 6 | 詳情顯示後 | 記錄開啟、標為已讀 | `trackMessageOpenEvent()`、`setMessageRead()` |

使用的套件是 `com.salesforce.marketingcloud:marketingcloudsdk:12.0.0`，見 [Gradle 設定](app/build.gradle.kts#L43-L44)。

<a id="init"></a>
## 1　初始化

在 `Application.onCreate()` 執行一次。

| 函式 | 用途 |
| --- | --- |
| `MarketingCloudConfig.builder()` | 設定 App ID、Access Token、Server URL、MID |
| `setDelayRegistrationUntilContactKeyIsSet(true)` | 等 Contact Key 設定後才首次註冊裝置 |
| `setAnalyticsEnabled(true)`、`setPiAnalyticsEnabled(false)` | 啟用分析追蹤，關閉 PI Analytics |
| `PushFeatureConfig.builder()` | 設定 Push 模組與通知樣式 |
| `InboxFeatureConfig.builder()`、`setInboxEnabled(true)` | 啟用 Inbox |
| `setMarkMessageReadOnInboxNotificationOpen(false)` | 點系統推播時不自動標為已讀 |
| `SFMCSdk.configure()` | 用以上設定初始化 SDK |

先組合設定（[MceSetup.kt](app/src/main/java/sample/inbox/MceSetup.kt#L40-L59)）：

```kotlin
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
```

再初始化（[FlavorSource.kt](app/src/main/java/sample/inbox/FlavorSource.kt#L42-L47)）。初始化成功後才能使用 Push 與 Inbox：

```kotlin
SFMCSdk.configure(app, config) { result ->
    main.post {
        if (result.status == InitializationStatus.SUCCESS) startModules()
        else registrationState = RegistrationState.FAILED
    }
}
```

<a id="token"></a>
## 2　FCM Token

首次取得，以及 Firebase 通知 Token 更新時，都要交給 SDK。

| 函式 | 用途 |
| --- | --- |
| `PushFeature.requestSdk`、`getPushMessageManager()` | 取得 Push 管理器 |
| `setPushToken(token)` | 把 FCM Token 交給 SDK |

取得 Push 管理器（[FlavorSource.kt](app/src/main/java/sample/inbox/FlavorSource.kt#L54-L60)）：

```kotlin
PushFeature.requestSdk { feature ->
    main.post {
        push = feature.getPushMessageManager()
        syncPermission()
        requestToken()
    }
}
```

首次取得 Token（[FlavorSource.kt](app/src/main/java/sample/inbox/FlavorSource.kt#L83-L88)）：

```kotlin
FirebaseMessaging.getInstance().token.addOnSuccessListener { value ->
    if (revision == tokenRevision && value.isNotBlank()) {
        bankConnector?.tokenChanged(value)
        push?.setPushToken(value)
    }
}
```

Token 更新時，由 `onNewToken` 接收（[MessageRouter.kt](app/src/main/java/sample/inbox/MessageRouter.kt#L14-L16)），再交給 SDK（[FlavorSource.kt](app/src/main/java/sample/inbox/FlavorSource.kt#L97-L101)）：

```kotlin
PushFeature.requestSdk { feature ->
    main.post {
        if (revision == tokenRevision) feature.getPushMessageManager().setPushToken(value)
    }
}
```

`bankConnector` 是範例自訂的介面，用來把 Token 同時交給 App 原有的推播服務。

<a id="contact-key"></a>
<a id="ownership"></a>
## 3　Contact Key

登入成功後設定。

| 函式 | 用途 | 範例位置 |
| --- | --- | --- |
| `SFMCSdk.requestSdk` | 取得 SDK | [FlavorSource.kt](app/src/main/java/sample/inbox/FlavorSource.kt#L123) |
| `identity.edit { profileId = key }` | 設定 Contact Key | [FlavorSource.kt](app/src/main/java/sample/inbox/FlavorSource.kt#L159) |
| `MarketingCloudSdk.requestSdk`、`registrationManager` | 取得註冊管理器 | [FlavorSource.kt](app/src/main/java/sample/inbox/FlavorSource.kt#L122-L128) |
| `registerForRegistrationEvents()`、`unregisterForRegistrationEvents()` | 選用。觀察裝置註冊事件 | [FlavorSource.kt](app/src/main/java/sample/inbox/FlavorSource.kt#L139-L157) |

在 `SFMCSdk.requestSdk { sdk -> … }` 的回呼內設定：

```kotlin
val accepted = runCatching { sdk.identity.edit { profileId = key } }.getOrDefault(false)
if (!accepted) {
    registrationState = RegistrationState.FAILED
    return@post
}
```

- `key` 要與 MCE 發送名單使用的 Contact Key 相同。
- **登出時不需要清除 Contact Key。** 清掉畫面上的通知即可，下一位客戶登入時再更新。
- **`registerForRegistrationEvents()` 不是必要函式。** 設定 Contact Key 後，SDK 會自動處理註冊，[失敗時也會自行重試](https://salesforce-marketingcloud.github.io/MarketingCloudSDK-Android/sdk-implementation/device-contact-registration.html)，App 不需要重新註冊。
- 這個監聽可用於除錯或觀察註冊資料變更。範例用回呼內的註冊資料核對目前登入者的 Contact Key，再銜接 Inbox 讀取；它不代表 MCE 伺服器已完成註冊或 Inbox 歸戶。若不使用，需由 App 既有登入與通知中心流程在 SDK 就緒且身分核對後執行讀取，仍須驗證每封訊息歸屬。

<a id="push"></a>
## 4　接收推播

| 函式 | 用途 | 範例位置 |
| --- | --- | --- |
| `PushMessageManager.isMarketingCloudPush(message)` | 判斷是否為 MCE 推播 | [MessageRouter.kt](app/src/main/java/sample/inbox/MessageRouter.kt#L19) |
| `handleMessage(message)` | 把 MCE 推播交給 SDK | [FlavorSource.kt](app/src/main/java/sample/inbox/FlavorSource.kt#L105-L109) |
| `isPushEnabled()`、`enablePush()`、`disablePush()` | 依系統通知權限啟用或停用推播 | [FlavorSource.kt](app/src/main/java/sample/inbox/FlavorSource.kt#L72-L78) |
| `setShouldShowNotificationListener()` | 控制是否顯示系統通知 | [MceSetup.kt](app/src/main/java/sample/inbox/MceSetup.kt#L53) |
| `NotificationCustomizationOptions.create()`、`createDefaultNotificationChannel()` | 自訂通知樣式與頻道 | [MceSetup.kt](app/src/main/java/sample/inbox/MceSetup.kt#L74-L86) |

收到推播後先判斷來源（[MessageRouter.kt](app/src/main/java/sample/inbox/MessageRouter.kt#L18-L24)）：

```kotlin
override fun onMessageReceived(message: RemoteMessage) {
    if (PushMessageManager.isMarketingCloudPush(message)) {
        source.receive(message)
    } else {
        source.bankConnector?.receive(message)
    }
}
```

MCE 推播交給 SDK（[FlavorSource.kt](app/src/main/java/sample/inbox/FlavorSource.kt#L105-L109)）：

```kotlin
internal fun receive(message: RemoteMessage) {
    if (configured) PushFeature.requestSdk { feature ->
        feature.getPushMessageManager().handleMessage(message)
    }
}
```

<a id="inbox"></a>
## 5　Inbox 清單與更新

| 函式 | 用途 | 範例位置 |
| --- | --- | --- |
| `InboxFeature.isReady()`、`InboxFeature.requestSdk` | 確認模組就緒並取得 Inbox 模組 | [FlavorSource.kt](app/src/main/java/sample/inbox/FlavorSource.kt#L61) |
| `isInboxEnabled()`、`getInboxMessageManager()` | 確認已啟用並取得 Inbox 管理器 | [FlavorSource.kt](app/src/main/java/sample/inbox/FlavorSource.kt#L63-L64) |
| `registerInboxResponseListener()` | 監聽 Inbox 更新 | [AuthorizedInbox.kt](app/src/main/java/sample/inbox/AuthorizedInbox.kt#L61) |
| `refreshInbox(listener)` | 向 MCE 要求更新，每分鐘最多一次 | [AuthorizedInbox.kt](app/src/main/java/sample/inbox/AuthorizedInbox.kt#L109) |
| `getMessages()` | 讀取整支手機的 Inbox 訊息，須在背景執行緒呼叫 | [AuthorizedInbox.kt](app/src/main/java/sample/inbox/AuthorizedInbox.kt#L195-L206) |
| `unregisterInboxResponseListener()`、`unregisterInboxRefreshListener()` | 離開畫面時解除監聽 | [AuthorizedInbox.kt](app/src/main/java/sample/inbox/AuthorizedInbox.kt#L84-L88) |

取得 Inbox 管理器（[FlavorSource.kt](app/src/main/java/sample/inbox/FlavorSource.kt#L61-L68)）：

```kotlin
if (InboxFeature.isReady()) InboxFeature.requestSdk { feature ->
    main.post {
        if (feature.isInboxEnabled()) {
            inbox = feature.getInboxMessageManager()
            connect()
        }
    }
}
```

定義更新完成後的處理（[AuthorizedInbox.kt](app/src/main/java/sample/inbox/AuthorizedInbox.kt#L32-L40)）。收到回呼後，再用 `getMessages()` 重新讀取清單：

```kotlin
val changed = InboxMessageManager.InboxResponseListener { _, _ -> main.post { read(this) } }
@Volatile var refreshing = false
val completed = InboxMessageManager.InboxRefreshListener { success, _ ->
    main.post {
        refreshing = false
        // Keep the authorized snapshot on a failed/throttled refresh. Its expiry still runs.
        if (success && active === this) read(this)
    }
}
```

註冊監聽並要求更新（[第 61 行](app/src/main/java/sample/inbox/AuthorizedInbox.kt#L61)、[第 109 行](app/src/main/java/sample/inbox/AuthorizedInbox.kt#L109)）。`item` 是範例用來保存監聽器的物件：

```kotlin
manager.registerInboxResponseListener(item.changed)
```

```kotlin
runCatching { manager.refreshInbox(item.completed) }.onFailure { item.refreshing = false }
```

在背景執行緒讀取清單（[AuthorizedInbox.kt](app/src/main/java/sample/inbox/AuthorizedInbox.kt#L197-L206)）。`unambiguous`、`candidate`、`authority` 與 `authorizedRow` 是範例自訂的篩選與欄位轉換，不是 SDK 函式：

```kotlin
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
```

離開畫面時解除監聽（[AuthorizedInbox.kt](app/src/main/java/sample/inbox/AuthorizedInbox.kt#L84-L88)）：

```kotlin
item.manager?.let { manager ->
    manager.unregisterInboxResponseListener(item.changed)
    // Serialized with any already queued refresh.
    worker.execute { manager.unregisterInboxRefreshListener(item.completed) }
}
```

- **`getMessages()` 沒有 Contact Key 參數。** 它會回傳整支手機的訊息。若手機會登入不同客戶，App 要自行判斷哪些訊息可以顯示。
- 範例把這個判斷留給 [DeliveryAuthority](app/src/main/java/sample/inbox/DeliveryAuthority.kt#L9-L12)，預設全部不顯示，所以直接執行時清單是空的。
- 標題、內文、日期等欄位怎麼取，請看 [Inbox 清單與欄位](docs/inbox-list.md#list)。

<a id="read-state"></a>
## 6　已讀與未讀

| 函式 | 用途 | 範例狀態 |
| --- | --- | --- |
| `trackMessageOpenEvent(message)` | 記錄開啟事件，不會改變已讀狀態 | [已實作](app/src/main/java/sample/inbox/AuthorizedInbox.kt#L225) |
| `setMessageRead(message)` | 單筆標為已讀 | [已實作](app/src/main/java/sample/inbox/AuthorizedInbox.kt#L232) |
| `getUnreadMessages()` | 取得整支手機的未讀清單 | 未實作 |
| `getUnreadMessageCount()` | 取得整支手機的未讀數 | 未實作，改由[畫面上的清單計算](app/src/main/java/sample/inbox/NotificationScreen.kt#L67-L74) |
| `markAllMessagesRead()` | 整支手機全部標為已讀 | 未實作 |

詳情顯示後，記錄開啟與標為已讀分開呼叫（[AuthorizedInbox.kt](app/src/main/java/sample/inbox/AuthorizedInbox.kt#L224-L233)）：

```kotlin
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
```

`dispatchOpen` 與 `canCommitRead` 是範例自訂的檢查，不是 SDK 函式。

未實作的三個函式都以整支手機為範圍。若手機會登入不同客戶，請只對目前客戶看得到的訊息逐筆呼叫 `setMessageRead(message)`。

<a id="journey"></a>
## 7　點擊推播後開啟頁面

Journey 設定 **Go to App URL** 並勾選 **Send Copy to Inbox**。App 依網址決定開哪一頁。

| 項目 | 開啟功能頁 | 開啟通知詳情 |
| --- | --- | --- |
| 範例網址 | `bankapp://deposit/apply` | `bankapp://inbox/detail` |
| 點系統推播 | 開啟功能頁 | 開啟同一則 Inbox 詳情 |
| 點 Inbox 清單 | 開啟通知詳情 | 開啟通知詳情 |
| 已讀時機 | 開功能頁不標已讀 | 詳情顯示後標已讀 |

用 `NotificationLaunchIntentProvider` 定義點擊入口，從 `message.id` 與 `message.url` 取得推播 ID 與網址（[MceSetup.kt](app/src/main/java/sample/inbox/MceSetup.kt#L64-L72)）：

```kotlin
private val launchProvider = NotificationManager.NotificationLaunchIntentProvider { context, message ->
    val token = launches.offer(parseTap(message.id, message.url), android.os.SystemClock.elapsedRealtime())
    val intent = Intent(context, MainActivity::class.java)
    if (token != null) {
        intent.action = "sample.inbox.OPEN.$token"
        intent.putExtra(LAUNCH_KEY, token)
    }
    PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
}
```

- 片段中的 `token` 是範例產生的一次性點擊代碼，不是 FCM Token。
- 網址由 App 的 [parseTap](app/src/main/java/sample/inbox/Routing.kt#L3-L12) 比對，不會自動成為 Android 深層連結。
- **推播 ID 不保證等於 `InboxMessage.id`。** 不能用 ID 相等、標題相同或最新一則來找訊息。範例的配對方式請看[點擊與訊息配對](docs/integration.md#tap)。

<a id="avoid"></a>
## 不要使用的套件與寫法

| 不要用 | 改用 | 原因 |
| --- | --- | --- |
| `mobileappmessagingsdk` | `marketingcloudsdk` | 前者用於 Marketing Cloud Next，不是 MCE。 |
| `sdk.mp` | `PushFeature.requestSdk`、`InboxFeature.requestSdk` | `sdk.mp` 是舊版寫法。 |
| 在 `MarketingCloudConfig` 啟用 Inbox | `InboxFeatureConfig` | 12 版已將 Inbox 設定移到獨立模組。 |
| 登出時清空 Contact Key | 下一位客戶登入時再更新 | SDK 不接受空值，也不能清除 Contact Key。 |

<a id="build"></a>
<a id="checks"></a>
## 執行範例

只參考寫法時，直接看程式即可，不需要建置。要在本機建置，請看[建置與設定](docs/setup.md)。

單獨執行會停在登入提示，這是正常畫面。範例沒有內建帳號或假通知，須接上自己的登入流程才會往下進行。
