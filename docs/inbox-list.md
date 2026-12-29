# Contact Key 與 Inbox 清單

SDK 函式的寫法請先看 [README](../README.md)。本頁說明兩件事：Contact Key 對 Inbox 的影響，以及推播如何呈現在清單上。

## 1　Contact Key 怎麼寫

### 設定與讀取是兩個不同的動作

| 動作 | SDK 函式 | 與 Contact Key 的關係 |
|---|---|---|
| 登入成功 | `identity.edit { profileId = key }` | 告訴 MCE 這支手機目前屬於誰，之後的推播才會送到這支手機。 |
| 讀取 Inbox | `getMessages()` | **[沒有 Contact Key 參數](https://salesforce-marketingcloud.github.io/MarketingCloudSDK-Android/javadocs/SFMCSdk/12.0/inboxfeaturemodule/com.salesforce.marketingcloud.inboxfeature/-inbox-message-manager/index.html)。** 回傳這支手機上所有有效的訊息，包含前一位客戶的。 |

程式中設定 Contact Key 的寫法如下，節錄自 [FlavorSource.kt 第 159 行](../app/src/main/java/sample/inbox/FlavorSource.kt#L159)：

```kotlin
val accepted = runCatching { sdk.identity.edit { profileId = key } }.getOrDefault(false)
```

`key` 使用原 App 驗證登入後取得的穩定識別碼，並與 MCE 發送名單使用的 Contact Key 完全相同。不要使用姓名、電話、電子郵件或身分證字號。

### 每個事件要做什麼

| 事件 | Contact Key | Inbox 畫面 |
|---|---|---|
| 登入成功 | 設為這位客戶的識別碼 | 重新讀取，只顯示確認屬於這位客戶的訊息 |
| 同一位客戶重新登入 | 不變 | 重新讀取 |
| 登出或逾時 | **保留，不清空** | 清空清單、詳情與未讀數，停止監聽 |
| 換另一位客戶登入 | 改為新客戶的識別碼 | 先清空，再重新讀取與確認 |

換人後，MCE 後台更新裝置歸屬需要時間，期間仍可能收到前一位客戶的推播。

### 怎麼判斷一則訊息屬於誰

Salesforce 說明 Inbox 依裝置保存，SDK 不支援多使用者篩選，要由 App 自行處理。以下做法**不能**用來判斷：

| 做法 | 為什麼不行 |
|---|---|
| 比對目前的 Contact Key | 它只代表現在登入的人，不代表訊息當初發給誰。 |
| 在 Custom Key 放 `%%_subscriberkey%%` | Inbox 在下載時才代入，會變成下載當下的登入者。 |
| 用標題、日期或最新一則推測 | 不同客戶可能收到相同內容。 |

本範例透過 [DeliveryAuthority](../app/src/main/java/sample/inbox/DeliveryAuthority.kt) 逐則確認，無法確認就隱藏。**預設全部拒絕，所以接入判斷來源之前，清單會是空的。** 判斷方式須由 App 依自己的發送流程決定。細節請看[同機換人規則](shared-device.md)。

<a id="list"></a>
## 2　推播怎麼變成清單

### 進入清單的條件

1. Journey 的推播活動要勾選 **Send Copy to Inbox**。沒有勾選的推播只會出現在系統通知。
2. 副本要等下一次 `refreshInbox()` 成功後才會出現，收到推播不等於清單已更新。
3. SDK 限制每分鐘最多更新一次。更新未成功時保留原清單，不要清空。

推播與 Inbox 副本的先後順序不固定。

### 呼叫順序

```mermaid
sequenceDiagram
    participant UI as Inbox 分頁
    participant App as App 程式
    participant SDK as InboxMessageManager
    UI->>App: 進入分頁
    App->>SDK: registerInboxResponseListener(listener)
    App->>SDK: getMessages()，在背景執行緒
    SDK-->>App: 整支手機的訊息
    App->>App: 只留下屬於目前客戶的訊息
    App-->>UI: 依發送時間由新到舊顯示
    App->>SDK: refreshInbox(listener)
    SDK-->>App: onInboxMessagesChanged，更新成功
    App->>SDK: 再次 getMessages()，取得完整清單
    App-->>UI: 更新清單與未讀數
    UI->>App: 離開分頁
    App->>SDK: unregisterInboxResponseListener、unregisterInboxRefreshListener
```

監聽回呼帶回的可能只是這次更新的訊息，因此要再呼叫一次 `getMessages()` 取得完整清單。

### 畫面呈現

依已驗證收件人的 Inbox 資料呈現清單、未讀數及詳情；看不到訊息時顯示空清單，不使用假資料。

### 清單每一列的欄位

| 畫面位置 | SDK 欄位（`InboxMessage`） | 沒有值時 |
|---|---|---|
| 標題 | `subject?.text` | `notificationMessage?.title` |
| 摘要 | `subtitle?.text` | 依序取 `notificationMessage` 的 `subtitle`、`alert`，再取內文前 60 字 |
| 日期 | `sendDateUtc`，轉為台北時間 | 不顯示這一則 |
| 未讀圓點、粗體 | `read == false` | 不適用 |
| 分類標籤 | **SDK 沒有分類欄位**，由 App 決定 | 本範例取自 `DeliveryAuthority` 的結果，只接受「重要」或「優惠」 |
| 每列的識別 | `id` | 不適用 |

點開後的詳情另外使用 `inboxMessage?.text`（內文）、`media?.url`（圖片）與 `action?.value`（連結）。欄位轉換請看 [authorizedRow](../app/src/main/java/sample/inbox/AuthorizedInbox.kt#L280-L310)，列的畫面請看 [NotificationRow](../app/src/main/java/sample/inbox/NotificationScreen.kt#L168-L184)。

| 詳情項目 | 來源與規則 |
|---|---|
| 詳情 | `inboxMessage.text` 為正文，無正文則顯示摘要及提示。正文與摘要都沒有就隱藏。`# ` 開頭的行以標題呈現，不執行 HTML。 |
| 圖片與活動大圖 | 圖片取 `media.url` → 推播 `mediaUrl`。大圖按鈕取允許的 `action.value` → 推播 `url`。兩者都要符合圖片目錄。 |
| 期限 | 授權期限與 `endDateUtc` 取較早者，尚未開始、已過期或已刪除的訊息不顯示。 |

### 清單的規則

| 項目 | 做法 |
|---|---|
| 排序 | 依 `sendDateUtc` 由新到舊，見 [publish](../app/src/main/java/sample/inbox/Center.kt#L112-L119)。 |
| 則數與未讀數 | 用篩選後的清單計算。`getUnreadMessageCount()` 計算的是整支手機，多人共用時會算到其他客戶。 |
| 空清單 | 顯示「目前沒有可顯示的通知」。 |
| 已讀 | 詳情顯示後呼叫 `setMessageRead(message)`，再用 `getMessages()` 讀回，確認 `read` 為 `true` 才更新畫面。 |
| 不顯示 | 已刪除、尚未開始、已過期、缺少發送時間，或無法確認收件人的訊息。 |

### 不同推播點開後的結果

| Journey 設定 | 點清單列 | 點系統通知 |
|---|---|---|
| Open the App，純文字或圖片 | 開啟該則詳情 | 本版只回到 App，不自動開啟某一則 |
| Go to App URL | 開啟該則詳情 | 確認收件人與目的地後，開啟指定頁面 |
| Go to Web URL | 開啟該則詳情 | 本版只回到 App，不開啟瀏覽器 |

**不要用推播的 ID 直接找 Inbox 訊息。** 兩者不保證相同。找不到對應訊息時顯示清單即可，不要改開最新一則。

## 官方文件

- [Android 12 版 Inbox 函式與欄位](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_upgrade_android_v12_inbox_messaging.html)
- [Inbox 與同機換人的限制](https://help.salesforce.com/s/articleView?id=005132588&language=en_US&type=1)
- [Contact Key 的選擇方式](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_register_contacts_devices_determine_key_strategy.html)
- [Custom Keys 設定](https://help.salesforce.com/s/articleView?id=mktg.mc_mp_custom_keys.htm&language=en_US&type=5)
