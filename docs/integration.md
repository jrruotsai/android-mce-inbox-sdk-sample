# 接入既有 App

本頁說明範例自訂的介面與檢查，供接入時參考。SDK 函式的寫法請先看 [README](../README.md)。

[登入與登出](#login) · [登出清理](#logout) · [收件人確認](#authority) · [點擊與訊息配對](#tap) · [已讀與開啟統計](#read) · [原有通知、推播及圖片](#existing) · [範例畫面行為](#screen) · [名詞](#terms)

```mermaid
flowchart TD
    A["既有 App 登入成功"] --> B["建立本次 Session，設定 Contact Key"]
    B --> C["進入 MCE Inbox"]
    C --> D["讀本機副本，視節流狀態要求刷新"]
    D --> E{"逐筆確認收件人、裝置、訊息及期限"}
    E -->|不符或不明| F["隱藏，不計入未讀"]
    E -->|通過| G["授權清單"]
    G -->|點選列| H["重驗後顯示詳情"]
    H --> I["排版完成再檢查，記錄開啟與要求已讀"]
    I --> J["重讀 SDK 本機狀態"]
    K["點系統通知"] --> L{"本次登入與唯一副本均相符"}
    L -->|詳情| H
    L -->|定存| N["重驗授權"] --> M["唯讀定存頁"]
    G -->|獨立定存按鈕| N
    L -->|不符或逾時| O["不直達內容"]
```

<a id="login"></a>
## 登入與登出的接入點

沿用既有 App 的登入、登出與逾時流程，不必重做登入畫面。在原本處理這些事件的位置，呼叫範例的[三個函式](../app/src/main/java/sample/inbox/MainActivity.kt#L62-L67)：

| 既有 App 的事件 | 呼叫 | 通知中心的處理 |
| --- | --- | --- |
| 開始登入驗證 | `val attempt = beginLogin()` | 結束舊的登入狀態，保留 `attempt` 供後續使用 |
| 登入成功 | `authenticated(attempt, opaqueAccount)` | 設定 Contact Key，準備讀取 Inbox |
| 登出、逾時、取消或登入失敗 | `expired(attempt)` | 清除清單、詳情與未讀數，停止監聽 |

- `opaqueAccount` 是登入驗證後取得的客戶識別碼，須與 MCE 發送名單的 Contact Key 相同，不要使用姓名、電話、電子郵件或身分證字號。
- 登出後可以沿用原本的 Splash 導頁。不需要清除 SDK 的 Contact Key。

### 由既有 App 提供的介面

以下是範例自訂的介面，不是 SDK 函式。

| 介面 | 用途 | 未接入時 |
| --- | --- | --- |
| [DeliveryAuthority](../app/src/main/java/sample/inbox/DeliveryAuthority.kt#L9-L34) | 確認每則 Inbox 訊息的收件人 | MCE Inbox 是空的 |
| [BankConnector](../app/src/main/java/sample/inbox/MessageRouter.kt#L27-L31) | 處理 MCE 以外的推播與 Token 更新 | 非 MCE 推播會被捨棄 |
| [BankFeed](../app/src/main/java/sample/inbox/Center.kt#L10-L12) | 提供「所有通知」與「優惠通知」的內容 | 兩個分頁是空的 |
| [Pictures](../app/src/main/java/sample/inbox/Pictures.kt#L9-L45) | 登錄允許顯示的圖片 | 不顯示圖片 |

<a id="logout"></a>
## 登出與逾時的清理

成功與失效回呼都要使用**該次驗證開始時保存的 `attempt`**。不要在回呼抵達時重新取得，這樣 [Center](../app/src/main/java/sample/inbox/Center.kt#L41-L58) 才能拒絕前一次登入遲到的結果。

**登出後可以沿用 Splash。** 主動登出和工作階段逾時都應先讓既有 App 的登入狀態失效，再清除通知中心的狀態。既有流程若已完成以下清理，可直接沿用。清空畫面不需要額外的 SDK 登出函式。

1. `expired(attempt)` 核對本次登入後會呼叫 [`Center.endSession()`](../app/src/main/java/sample/inbox/Center.kt#L56-L92)，清掉清單、詳情、未讀數的資料來源及待處理導頁。[範例選單](../app/src/main/java/sample/inbox/NotificationScreen.kt#L114-L119) 只示範這段本機清理。整合時沿用原 App 的登出服務，並確認受保護頁面已從返回堆疊移除，避免按返回鍵看到前一人的內容。
2. 若有註冊監聽，使用原實例解除。[AuthorizedInbox.close](../app/src/main/java/sample/inbox/AuthorizedInbox.kt#L77-L89) 呼叫 `unregisterInboxResponseListener`、`unregisterInboxRefreshListener`，[FlavorSource.logout](../app/src/main/java/sample/inbox/FlavorSource.kt#L181-L188) 會執行先前保存的 [解除註冊回呼](../app/src/main/java/sample/inbox/FlavorSource.kt#L157)。已排入的工作仍可能回來。每次登入使用新的 `Session.epoch`，畫面或監聽失效時更新 `revision`，用工作排入時保存的 `ticket` 拒絕過期結果。Activity 重建後也須重新確認身分。
3. 保留 [SDK Contact Key](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_register_contacts_devices_determine_key_strategy.html) 與 SDK Inbox 歷史，不填空字串或共用識別碼，也不因登出自行呼叫 `disablePush()`。下一位登入成功才更新身分。裝置仍可能收到通知，鎖定畫面只放通用文字。換人後須逐筆重新授權，無法驗證的資料連未讀數也不計入。

<a id="authority"></a>
## 逐筆確認發送時的收件人

在 [SampleApp.onCreate](../app/src/main/java/sample/inbox/InboxSource.kt#L41-L44) 建立 [FlavorSource](../app/src/main/java/sample/inbox/FlavorSource.kt#L20-L26) 時注入既有 App 實作的 [DeliveryAuthority](../app/src/main/java/sample/inbox/DeliveryAuthority.kt#L9-L34)。預設 `denyUnverified` 一律拒絕。下例的 `authority` 與 `bankConnector` 都由既有 App 提供，後者用於原有的推播通道。

```kotlin
// SampleApp.onCreate() 中，取得既有 App 提供的兩個實作之後
source = FlavorSource(this, authority, bankConnector)
```

- `lookup(session, deviceId, inboxId, hints)` 須從可信的發送時資料獨立確認應用程式、登入者、裝置和這筆副本。首次登入也要驗證。拒絕時回傳 `null`，查無資料、重複、撤銷、逾時或例外都不顯示。核准時結果必須綁定目前的 `session`（含 `epoch`）、`deviceId` 與 `inboxId`，不可沿用舊登入的授權。
- `owner_ref` 和 `msg_ref` 只供查找。收到時須成對，兩層資料不得矛盾。回傳的 `references` 必須和提示完全一致。提示為空時，必須另有可信的 ID 對應，且 `references` 也要為空。切勿直接複製提示當證明。
- `DeliveryGrant.expiresAt` 是 Unix epoch 毫秒，`category` 只接受「重要」或「優惠」。如需直接導頁，`tap` 還須獨立確認原始推播 ID 和目的地。副本 ID 重複或訊息參照有歧義時會排除。
- 查詢逐筆在同一背景執行緒執行。清單讀取、詳情、已讀提交與圖片操作都會重驗。同步介面目前沒有取消訊號，換人後先前的查詢仍可能佔用執行緒，請在既有 App 的實作中設定短逾時。

<a id="tap"></a>
## 點擊與訊息配對

1. **保存點擊意圖。** [通知建構程式](../app/src/main/java/sample/inbox/MceSetup.kt#L64-L86) 讀取 `NotificationMessage.id` 和 `NotificationMessage.url`。App 的 [parseTap](../app/src/main/java/sample/inbox/Routing.kt#L3-L12) 只接受 [README 列出的兩個完整字串](../README.md#journey)。它們是可替換的範例路由，未註冊成通用 Android 深層連結。更換時須同步調整發送端、App 和授權規則。
2. **回到同一個登入狀態。** 建立系統通知時須已登入。Intent 只帶[一次性票證](../app/src/main/java/sample/inbox/Routing.kt#L17-L39)，[consumeTap](../app/src/main/java/sample/inbox/MainActivity.kt#L38-L50) 只接受同一程序、同一工作階段且五分鐘內的點擊。登出、換人或程序重啟後不直達內容。
3. **等待副本同步。** 進入 Inbox 先讀本機，必要時透過 `refreshInbox(listener)` 要求同步，收到回呼後再用 `getMessages()` 讀取。[resolvePending](../app/src/main/java/sample/inbox/Center.kt#L121-L139) 最多等待 60 秒。已在該分頁時點通知不保證觸發新同步。
4. **只開啟唯一、仍獲授權的副本。** 原始推播 ID 與 `InboxMessage.id` **不保證相同**。範例檢查 [PCTI 類型、巢狀推播 ID 與 URL、Inbox 動作](../app/src/main/java/sample/inbox/AuthorizedInbox.kt#L288-L293)，再由 [verifiedTap](../app/src/main/java/sample/inbox/Recipient.kt#L51-L57) 核對授權的推播 ID 和路由。`action.value` 只採用 `OTHER` 或 `APP_URL`。若 ID 缺失、不符、重複或等待逾時，就停在已授權清單，讓使用者自行選取。未登入時先回登入入口。不可猜最新一列或用標題比對。

範例的更新間隔由所有帳戶共用，每 60 秒最多嘗試一次，失敗也計入。若更新受到節流，不會自動補排。間隔滿後可以切換分頁再回 Inbox，或讓 App 重新進入前景。重選當前分頁不觸發更新。

### 其他發送方式

- **Open the App** 讓範例回到 App，沒有核准路由就不自動選取訊息。**Go to Web URL** 不會讓範例啟動瀏覽器。只有核准的 HTTPS PNG 能透過 Media URL 顯示，或作為詳情中的「開啟活動大圖」。
- **Alert + Inbox** 是另一種訊息模式，可能先收到部分欄位。範例只對 `messageType == PCTI` 開放上述直達路由。單憑 `notificationMessage` 有值無法判斷類型。

<a id="read"></a>
## 已讀與開啟統計

若產品需要「本帳戶全部已讀」，先取得此帳戶有權查看的未讀列，逐筆重驗工作階段、裝置、收件人及有效期限，再對仍符合條件的訊息呼叫 `setMessageRead(message)`。換人或登出就停止。批次標記不代表使用者逐則開過詳情，請勿代送開啟事件。

**開啟統計與已讀分開處理。** `trackMessageOpenEvent(message)` 只記錄開啟。每次詳情呈現只嘗試一次。要求已讀後，App 用 [readLocal](../app/src/main/java/sample/inbox/AuthorizedInbox.kt#L247-L278) 重讀 SDK 的 `read`，確認後才更新計數。首次返回仍未讀時可[有限次重查](../app/src/main/java/sample/inbox/ReadBack.kt#L7-L32)，不重送開啟事件。

<a id="existing"></a>
## 原有通知、推播及圖片

| 接入點 | 既有 App 要負責的事 |
| --- | --- |
| [BankFeed 介面](../app/src/main/java/sample/inbox/Center.kt#L10-L12)／[空實作](../app/src/main/java/sample/inbox/Entry.kt#L3-L4) | 前兩個分頁目前在主執行緒同步呼叫，只能快速回傳本機快取。若需網路，另設可取消的非同步更新，在交付結果時重驗 Session 與畫面版本。 |
| [BankConnector](../app/src/main/java/sample/inbox/MessageRouter.kt#L28-L31) | 接受 FCM Token 更新與非 MCE 訊息。已有 Firebase 初始化或收件服務時，沿用單一入口。此範例的初次取 Token 依賴 MCE 啟動成功，正式接入須處理獨立初始化、失敗與輪替。 |
| [Pictures](../app/src/main/java/sample/inbox/Pictures.kt#L9-L45) | 在 `catalog` 登錄核准的公開 HTTPS PNG 完整網址與小寫 SHA-256。要求 `Content-Type: image/png` 與 `Content-Length`，上限 512 KiB，長寬各不超過 1536 px。預設目錄為空。拒絕重導、查詢參數及非 PNG 內容。有全域 CookieHandler 時不下載。 |

<a id="screen"></a>
## 範例畫面行為

| 使用者操作 | 範例行為 |
| --- | --- |
| 開啟「所有通知」或「優惠通知」 | 只取既有 App 的 `BankFeed`，預設為空。「所有通知」不包含 MCE 分頁。 |
| 開啟「MCE Inbox」 | 只以 SDK Inbox 為內容來源。按發送時間由新到舊顯示授權通過的訊息，不與其他來源合併，也不回寫推播紀錄。 |
| 點選通知列或清單 | 系統通知依授權決定目的地。點清單列會開本則詳情，詳情排版完成並重驗後會要求 SDK 記錄開啟，未讀時另要求標記已讀。 |
| 點選圖片或活動 | 可顯示核准的 PNG 及唯讀定存資訊。沒有交易、任意網頁瀏覽或外部瀏覽器功能。 |

<a id="terms"></a>
## 四種識別與訊息

- **Contact Key** 由既有 App 驗證登入後提供，使用不透明識別碼。它表示目前 SDK 的身分，不能證明歷史副本屬於誰。
- **Device ID** 是 SDK 的裝置識別。收件夾以裝置為範圍，換人後仍可能保留舊訊息。換機或重裝不可假設舊歷史會自動復原。
- **PCTI** 是 Push Copy to Inbox。Journey 發送時勾選 `Send Copy to Inbox`，系統推播與收件夾副本可能不同時到達。
- **Message ID** 要分辨原始推播 `NotificationMessage.id` 與副本 `InboxMessage.id`。兩者不保證相等。不可用標題、最新一列、下載時個人化或 `RequestId` 代替授權。
