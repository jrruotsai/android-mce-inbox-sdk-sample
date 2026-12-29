# Android 推播與第三分頁的九步 API 對照

以 **Marketing Cloud Engagement（MCE）Android SDK 12.0.0** 為基準。以下將 SDK 提供的能力、App 的顯示政策及需要接入的服務分開說明。

**第三個分頁只顯示已確認發送時收件者的 MCE Inbox 訊息。**「所有通知」及「優惠通知」透過 `BankFeed` 接入原 App 的通知來源，預設為空。若無法確認歸屬，第三個分頁保持空白，不轉查其他資料庫、不合併兩個來源。

## 1　安裝套件並確認版本

Android App 的 `debugRuntimeClasspath` 解析到 `com.salesforce.marketingcloud:marketingcloudsdk:12.0.0`，帶入 `sfmcsdk:3.3.0`、`pushfeaturemodule:2.1.0`、`inboxfeaturemodule:1.0.0`。相依樹另有 `inappmessagingfeaturemodule:1.1.1`，未啟用。本專案不加入 MCN 的 `mobileappmessagingsdk`、Data Cloud 或 iOS。既有 App 移除額外套件前應先確認其他功能沒有使用。

### 整合步驟與實作位置

| 步驟 | 功能 | 對應程式 |
|---|---|---|
| 1 | Android 主套件包含 Push、Inbox | [相依套件](../app/build.gradle.kts)、[倉庫](../settings.gradle.kts) |
| 2 | 啟動設定與模組狀態 | [SampleApp.onCreate](../app/src/main/java/sample/inbox/InboxSource.kt)、[prepareMce](../app/src/main/java/sample/inbox/MceSetup.kt)、[startModules](../app/src/main/java/sample/inbox/FlavorSource.kt) |
| 3 | 權限、FCM 初取與輪替 | [權限回呼](../app/src/main/java/sample/inbox/MainActivity.kt)、[syncPermission、requestToken、newToken](../app/src/main/java/sample/inbox/FlavorSource.kt) |
| 4 | 登入成功、主動登出與工作階段逾時 | [bind、logout](../app/src/main/java/sample/inbox/FlavorSource.kt)、[endSession](../app/src/main/java/sample/inbox/Center.kt) |
| 5 | FCM 分流與通用通知 | [MessageRouter](../app/src/main/java/sample/inbox/MessageRouter.kt)、[genericNotification](../app/src/main/java/sample/inbox/MceSetup.kt) |
| 6 | 同機多帳戶。即使首次登入也要驗證 | [DeliveryAuthority、validGrant](../app/src/main/java/sample/inbox/DeliveryAuthority.kt) · [Recipient](../app/src/main/java/sample/inbox/Recipient.kt) |
| 7 | 讀取與更新 Inbox | [AuthorizedInbox.watch、attach、read、refresh、close](../app/src/main/java/sample/inbox/AuthorizedInbox.kt)、[NotificationScreen](../app/src/main/java/sample/inbox/NotificationScreen.kt) |
| 8 | 區分資料來源，第三分頁只讀 SDK Inbox | [Center.connect](../app/src/main/java/sample/inbox/Center.kt) |
| 9 | 授權後開啟詳情、已讀與追蹤 | [Center.selectItem、rendered](../app/src/main/java/sample/inbox/Center.kt)、[authorizeDetail、opened](../app/src/main/java/sample/inbox/AuthorizedInbox.kt) |

範例透過 `PushFeature.requestSdk` 取得 `getPushMessageManager()`。

範例使用 `com.google.firebase:firebase-messaging:25.0.1`。Salesforce 公布的 12.0.0 相容基準為 Android API 26 起，SDK 使用 API 36、Java 17、Kotlin 2.2.21 編譯。整合前核對實際建置變體解析到的套件及版本，包括 `marketingcloudsdk`、`sfmcsdk`、`pushfeaturemodule` 與 `inboxfeaturemodule`。單看 Gradle 變數名稱或某一段程式可編譯，無法確認相依版本。

[12.0.0 版本說明](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_changelog.html) · [Android 12 版升級指南](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_upgrade_android_v12.html)

## 2　在 Application 初始化 SDK

| 時機 | Android 函式與設定 | 檢查重點 |
|---|---|---|
| App 程序啟動 | `Application.onCreate()` → `SFMCSdk.configure(...)` | 每次程序啟動初始化，依初始化結果與各模組的就緒狀態才開始後續操作。 |
| 建立 MCE 設定 | `MarketingCloudConfig.builder()`、`setApplicationId(...)`、`setAccessToken(...)`、`setMarketingCloudServerUrl(...)`、`setMid(...)`、`build(app)` | 將設定傳入 `engagementModuleConfig`。使用同一 MCE App 的設定，Access Token 是 MobilePush App 設定值，不可放入伺服器整合用的 Client Secret。 |
| 延後初次註冊 | `setDelayRegistrationUntilContactKeyIsSet(true)` | 首次取得有效身分後才註冊。此設定不會清除先前的註冊或快取。 |
| 啟用 Inbox | `InboxFeatureConfig.builder()`、`setInboxEnabled(true)`、`setMarkMessageReadOnInboxNotificationOpen(false)`、`build()` | 將建好的設定傳入 `inboxFeatureModuleConfig`。關閉通知點擊時自動已讀，讓第 9 步在授權後處理。 |
| 由 App 統一管理 FCM | 省略 `setSenderId(...)` | 避免 SDK 與 App 分別取得 Token。此作法要求 App 負責第 3、5 步。 |

12 版的 Inbox 設定已移至 `InboxFeatureConfig`。即使依賴已存在，未提供模組設定也不會啟動 Inbox。曾在執行期關閉 Inbox 時，還須檢查保留的啟用狀態。

[延後註冊](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_register_contacts_devices_contact_dissociation_delay_android.html) · [同機多推播來源](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_troubleshooting_android_multiple_push_sdks.html) · [Inbox 12 版設定](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_upgrade_android_v12_inbox_messaging.html)

## 3　交付 FCM Token，分開處理系統權限與行銷同意

首次透過 `FirebaseMessaging.getInstance().token` 非同步取值。之後在 `FirebaseMessagingService.onNewToken(token)` 接收輪替。兩條路徑都要把最新有效值交給 `PushMessageManager.setPushToken(token)`，也要通知既有的推播整合。若 Token 先於 SDK 就緒到達，等模組可用再交付。避免在日誌或畫面顯示 Token。

**如何取得 PushMessageManager？** 已回報可編譯的寫法是 `PushFeature.requestSdk { feature -> … }`，在回呼內呼叫 `feature.getPushMessageManager()`。保留這條可用路徑。若 `sdk.mp` 無法解析，先確認接收物件型別、匯入套件與當前變體的解析版本。官方 [PushFeature](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/references/engagement-mobile-sdk-reference/pushfeature_PushFeature.html) 說明如何取得管理器，而 [PushMessageManager 參考頁](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/references/engagement-mobile-sdk-reference/pushfeature-push_PushMessageManager.html) 標示模組版本 2.0.0。這個頁面不足以保證每一版 Kotlin 的 getter 可見性。應以實際版本的公開介面為準。

| 事件 | App 的動作 |
|---|---|
| Android 13 以上首次請求權限 | Manifest 宣告 `POST_NOTIFICATIONS`，以 `ActivityResultContracts.RequestPermission()` 請求。系統授權與行銷同意分開保存。 |
| 使用者允許通知 | 範例的 `syncPermission()` 以系統權限和 App 通知開關決定是否呼叫 `enablePush()`。行銷同意須由既有偏好服務及發送端另外核實，範例未代接該服務。 |
| 使用者拒絕，或稍後到設定撤銷 | 於權限回呼及 `onResume()` 重查通知設定。依本範例政策呼叫 `disablePush()`，保留獨立的行銷同意紀錄。 |
| 系統允許但行銷同意尚未取得或已撤回 | 不開啟行銷推播。若相同 MCE 註冊還承載必要通知，須先釐清通知類別與伺服器分流政策，避免以單一裝置開關控制所有類別。 |

`isPushEnabled()` 供檢查 SDK 狀態。另查 Android 系統權限、App 通知開關及通知頻道，並獨立確認 MCE 註冊結果。關閉系統通知後，App 仍可能下載 Inbox 訊息，第 6 步的歸戶檢查仍然必要。

[Android 通知權限](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_push_notifications_android.html) · [Token 更新與消息轉交](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_troubleshooting_android_multiple_push_sdks.html)

## 4　登入、主動登出和工作階段逾時

沿用 App 已有的登入、登出及逾時處理。以下三個函式由 [MainActivity](../app/src/main/java/sample/inbox/MainActivity.kt#L62-L67) 提供，呼叫位置見 [登入與登出的接入點](integration.md#login)。

在主執行緒上，於既有驗證開始前呼叫 `beginLogin()`，保留回傳的 `attempt`。驗證成功時呼叫 `authenticated(attempt, opaqueAccount)`。登出、逾時、取消、失敗或撤銷時呼叫 `expired(attempt)`。每次回呼都帶入原來的物件，避免延遲回呼影響新帳戶或同一人重登後的工作階段。

1. 登入成功後，由已驗證的帳戶取得穩定識別碼。在 `SFMCSdk.requestSdk` 回呼內執行 `sdk.identity.edit { profileId = account }`，由 SDK 自動處理註冊。
2. **選用：** 需要除錯或觀察註冊資料變更時，透過 `MarketingCloudSdk.requestSdk` 取得 `registrationManager`，呼叫 `registerForRegistrationEvents(listener)`，用完以 `unregisterForRegistrationEvents(listener)` 解除。它不是註冊的必要步驟，也不用來觸發重試，[SDK 會自行重試](https://salesforce-marketingcloud.github.io/MarketingCloudSDK-Android/sdk-implementation/device-contact-registration.html)。範例另外用它在 Contact Key 生效後載入 Inbox。後台資料可能延遲，必要時在 Contact Builder 的 MobilePush 通道確認裝置與 Opt In。
3. 主動登出與工作階段逾時在核對 `attempt` 後共用 `Center.endSession()`。立即使舊工作階段失效，清除清單、詳情、未讀顯示及監聽，拒收前次登入的非同步結果。沿用原有導頁（例如回到 Splash），確認按返回鍵無法看到舊內容。保留 SDK 的 `profileId` 與 Inbox 歷史，不寫入空字串或共用識別碼，也不因登出而關閉推播。
4. 下一次登入建立新工作階段，更新新帳戶的 `profileId`。沿用的裝置註冊可能仍收到通知，登出後的點擊須先登入再驗證。若業務要求登出立即停送，還需要發送端配合，不能只靠 SDK 開關。

[Identity](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/references/engagement-mobile-sdk-reference/sfmcsdk-components-identity_Identity.html) · [RegistrationManager](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/references/engagement-mobile-sdk-reference/registration_RegistrationManager.html) · [後台註冊可見時間](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_troubleshooting_initialization_registration.html)

## 5　FCM 分流、通知顯示與點擊

在 `FirebaseMessagingService.onMessageReceived(message)` 用 `PushMessageManager.isMarketingCloudPush(message)` 判斷來源。MCE 訊息將完整 `RemoteMessage` 交給 `manager.handleMessage(message)` 一次，其他訊息由既有處理器接手。來源判斷只決定由誰處理，不能授予使用者讀取權。

初始化時以 `PushFeatureConfig.builder().setNotificationCustomizationOptions(...)` 設定圖示與點擊入口，將結果放入 `pushFeatureModuleConfig`。系統通知只顯示可公開內容。範例的 `PendingIntent` 回到 App，不夾帶私密明細。冷啟動及已開啟狀態都走同一套登入與歸戶檢查。若使用者取消登入、已換人或授權失效，不顯示原帳戶詳情、不標為已讀。不在允許清單內的連結不執行。

[多來源訊息處理](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_troubleshooting_android_push_delivery_analytics.html) · [通知自訂](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/references/engagement-mobile-sdk-reference/notifications_NotificationCustomizationOptions.html)

## 6　第一次登入也必須驗證發送時收件者

MCE Inbox 依裝置保存訊息，SDK 不會自動替同一裝置的不同登入者切換訊息清單。即使只見過一個登入帳戶，也可能存在前一位使用者的舊訊息。

範例透過 `DeliveryAuthority.lookup(session, deviceId, inboxId, hints)` 詢問可信來源。發送端須能驗證這筆訊息發送當時的收件者，以及與目前 App、裝置和訊息之間的對應。若使用 `owner_ref`，必須獨立驗證。單靠推播欄位、當前 `profileId`、下載當下的 `%%_subscriberkey%%`、標題或時間都不足以判定收件者。

**缺少可信歸戶、同機帳戶狀態不明、證據過期或結果不唯一時，一律隱藏。** 範例在未接入可信授權規則前預設拒絕。清單、未讀數、通知點擊及詳情都必須使用相同條件，避免透過計數或延遲回呼洩漏其他帳戶的訊息。

同一裝置會登入不同帳戶。每一筆都須驗證發送當時的歸屬。登入紀錄與目前註冊狀態無法代替逐筆授權。詳見[多帳戶與定存導頁](shared-device.md)。

[Salesforce 對共用裝置和切換帳戶的說明](https://help.salesforce.com/s/articleView?id=005132588&language=en_US&type=1) · [範例歸戶介面](../app/src/main/java/sample/inbox/DeliveryAuthority.kt)

## 7　第三個分頁讀取與更新 MCE Inbox

| 操作 | 12 版函式及限制 |
|---|---|
| 取得管理器 | 先檢查 `InboxFeature.isReady()`。透過 `InboxFeature.requestSdk` 取得模組後呼叫 `getInboxMessageManager()`。模組未成功初始化時可能沒有回呼，畫面須能結束等待。 |
| 訂閱清單變更 | `registerInboxResponseListener(listener)`。成功擷取才會在主執行緒收到 `onInboxMessagesChanged(messages, source)`，其中只含該來源的訊息。 |
| 手動更新 | `refreshInbox(listener)`。本範例由 App 控制兩次手動更新至少間隔 60 秒，且不並行。主執行緒的 `onRefreshComplete(successful, source)` 可能回報失敗，包括節流、已有更新、服務錯誤或 Inbox 停用。保留仍有權看的內容，避免連續重試。 |
| 讀取完整清單 | 在背景執行緒呼叫 `getMessages()`，依第 6 步逐筆驗證，再檢查工作階段是否仍有效才更新 UI。以通過驗證的清單計算未讀，避免直接顯示整機計數。 |
| 離開與清理 | 解除同一個 listener 的 `unregisterInboxResponseListener(...)` 及 `unregisterInboxRefreshListener(...)`。即使更新完成，SDK 仍可能保留刷新監聽器。 |

**欄位對照**　Inbox 標題與內文讀 `subject?.text`、`inboxMessage?.text`。推播副本讀 `notificationMessage?.title`、`notificationMessage?.alert`。Inbox-only 訊息可以沒有 `notificationMessage`。依 `action.type` 判斷是否有可用的 `action.value`，只執行核准的連結。若發送設定提供自訂鍵，可透過 `customKeys?.get("msg_ref")` 和 `customKeys?.get("category")` 讀取標記與分類，均不得當作身分憑證。本範例使用可信歸戶服務回傳的分類。以 `sendDateUtc` 顯示發送時間，範例會排除該值缺漏的訊息。保留 `id` 作為 SDK 單筆操作的識別碼。

推播複製至 Inbox（PCTI）需等下一次更新才會出現在清單。Alert + Inbox 則可能先出現部分欄位，之後才補齊內容。兩者皆須先完成歸戶。依下方 12 版欄位表，Engagement 有連結時是 `OTHER`，沒有連結時是 `NONE`。此版只解析 `OTHER` 或 `APP_URL` 的動作值。系統通知直接導頁或顯示定存按鈕前，須驗證同一則 PCTI 的原始推播 ID、推播網址、Inbox 動作值及授權目的地。參見[點擊條件](shared-device.md)。

[Android Inbox 指南](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_inbox_messages_android.html) · [12 版函式、回呼及欄位](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_upgrade_android_v12_inbox_messaging.html)

## 8　第三分頁的資料邊界

第三分頁由 SDK 提供內容，不需要推播發送紀錄、ENS、Automation 或 DE。前兩個分頁的資料與已讀狀態不帶入第三分頁。保留 `InboxMessage.id` 做同一則訊息的清單、詳情與已讀操作。不可用 `RequestId`、訊息代碼或發送日猜測歸屬。

圖文訊息需分開確認 SDK 欄位、畫面呈現與實際開啟。圖片來源使用 `media?.url` 和 `action?.value`，缺少時才查推播副本的 `notificationMessage?.mediaUrl`、`notificationMessage?.url`。此圖片規則不可用於替代導頁所需的 Inbox 動作。靜態圖檔須經[精確網址及檔案摘要檢查](../app/src/main/java/sample/inbox/Pictures.kt)，預設不允許任何網址。圖片載入前與呈現前重查當次登入、裝置、訊息和有效期限。登出、逾時或切換帳戶時丟棄未完成的圖片及導頁結果。

Salesforce 的 [Android Inbox 公開屬性指南](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_inbox_messages_android_public_properties.html) 將 Inbox 字典的 `requestId` 列為內部保留欄位。[12 版欄位表](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_upgrade_android_v12_inbox_messaging.html) 則列出巢狀 `notificationMessage.requestId` 可以為空。兩者都沒有提供本範例所需的跨來源歸戶保證。

## 9　詳情顯示後分開記錄開啟及已讀

詳情顯示前再次確認當次工作階段、訊息及歸戶。若重驗得到更早的截止時間，清單、詳情、圖片檢查與到期計時共同採用較短期限。詳情完成排版後，重查有效工作階段、裝置、訊息內容和收件授權。一般清單更新與這次操作循序處理，換人、失效或離開分頁會取消舊操作。

每次詳情呈現只嘗試一次 `trackMessageOpenEvent(message)`。若該筆仍未讀，再獨立嘗試 `setMessageRead(message)`。兩項各自處理例外，避免其一失敗導致另一項無法執行。任一項拋出例外時，不自動重送。`DISPATCHED` 只表示 SDK 呼叫正常返回。畫面及計數只依本機 SDK 實際讀到的 `read` 更新。

[ReadBack](../app/src/main/java/sample/inbox/ReadBack.kt) 依序安排最多四次本機檢查，各次等待 100、300、750、1500 毫秒。這些時間是排程間隔，未保證 SDK 完成寫入的時點。在已呈現的詳情返回清單時，若仍未讀，另做一次本機檢查。[readLocal](../app/src/main/java/sample/inbox/AuthorizedInbox.kt) 只用 `getMessages()` 核對既有授權範圍，不能新增可見訊息或延長授權。它不呼叫 `refreshInbox`、不再查詢既有授權服務，也不重送開啟或已讀。已確認、訊息移除、過期、退出或切帳即停止追查。若到上限仍未確認，保留 SDK 回報的狀態，等下一次正常更新。

使用者只點擊通知、未通過登入或未進入詳情時，不應產生此筆詳情開啟或已讀操作。已刪除的訊息不會因呼叫 `setMessageRead` 恢復。

[開啟事件與已讀行為](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_upgrade_android_v12_inbox_messaging.html) · [分頁、工作階段與詳情顯示](../app/src/main/java/sample/inbox/Center.kt)
