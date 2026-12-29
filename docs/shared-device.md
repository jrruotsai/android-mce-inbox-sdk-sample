# 同機多人登入與通知點擊

第三分頁顯示通過授權的 SDK Inbox 訊息。清單列固定開啟該則詳情。若另有經核准的定存目的地，清單會提供獨立的「查看定存資訊」按鈕。開啟 App、顯示通知詳情和標記已讀分開處理。

## 為何只靠 SDK 不能分辨 A 和 B

[Salesforce 的共用裝置說明](https://help.salesforce.com/s/articleView?id=005132588&language=en_US&type=1)指出 Inbox 依裝置保存。同一台手機上，B 第一次下載的訊息可能是在 A 登入期間或登出後送達。下載時的個人化、目前 Contact Key、回呼當下的登入者、標題、時間或訊息出現順序都無法證明發送時的收件人。

[Android 12 的 Inbox API](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_upgrade_android_v12_inbox_messaging.html)提供 `id`、`customKeys`、`notificationMessage?.customKeys` 和內容。清單變動回呼只交付訊息與來源。FCM 到達、註冊回呼及點擊回呼均不能獨立驗證收件者。原始推播 ID 與 Inbox ID 各自保留，不假設相等。

## 可用的兩條授權路徑

| 路徑 | 最少需要 | 不足時的行為 |
|---|---|---|
| 發送時的資料可獨立驗證 | 發送方在發送時固定不含個資的 `owner_ref`、逐筆唯一的 `msg_ref`。既有可信機制必須能核實資料未被替換，綁定收件者、App、裝置、該次訊息和期限，並證明與 SDK ID 的關聯。 | 兩個字串本身不能證明歸屬。無法驗證、欄位衝突、無效、過期或重複時隱藏。 |
| 既有授權介面 | 同一登入工作階段可向既有授權介面確認此 App、帳戶、裝置、Inbox ID 與發送時收件人。若帶有自訂欄位，回傳結果也必須一致。 | 沒有有效結果就隱藏。沒有自訂欄位時僅能用已獨立核實的 Inbox ID 關聯。 |

[標準推播副本支援自訂欄位](https://help.salesforce.com/s/articleView?id=mktg.mc_mp_outbound_message.htm&language=en_US&type=5)，使用前仍要確認 App 和 Journey 設定，並實測同一欄位在延遲或離線下載時是否保持發送時的值。全體共用的固定代碼無法識別個別收件人。若推播早於下載到達，可在驗證成功後只保留有期限的必要關聯。不能用接收回呼替現在的登入者建立歸屬。遺失關聯時不得重建猜測。

範例不提供授權伺服器，也不回寫推播紀錄。[DeliveryAuthority](../app/src/main/java/sample/inbox/DeliveryAuthority.kt)是接入點，預設拒絕。不可直接把呼叫參數複製成核准結果。驗證撤銷及過期屬於整合方責任。收到主動撤銷或憑證失效時須立即結束工作階段。

## Android 的最小實作

| 階段 | 介面與程式位置 |
|---|---|
| 取得 Inbox | [FlavorSource](../app/src/main/java/sample/inbox/FlavorSource.kt)以 `InboxFeature.requestSdk` 取得 `getInboxMessageManager()`。登入更新 Contact Key，登出保留 SDK 身分但結束 App 工作階段。 |
| 更新與讀取 | [AuthorizedInbox](../app/src/main/java/sample/inbox/AuthorizedInbox.kt)註冊和解除 listener、節流 `refreshInbox`、背景 `getMessages()`。不要將整機未讀數直接顯示給當前帳戶。 |
| 歸戶與操作 | [Recipient](../app/src/main/java/sample/inbox/Recipient.kt)核對成對欄位、重複 ID、可信關聯、允許的點擊和寫入條件。收到附帶的欄位不代表授權成功。 |
| 系統點擊 | [MceSetup](../app/src/main/java/sample/inbox/MceSetup.kt)透過 `PushFeatureConfig.setNotificationCustomizationOptions` 的通用 builder 呼叫 `NotificationLaunchIntentProvider`。讀 `NotificationMessage.id` 與 `url`，不把原文、網址、帳戶或訊息 ID 寫入 Intent。[官方通知設定](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_push_notifications_android_customize_basic.html) |
| 路由 | [Routing](../app/src/main/java/sample/inbox/Routing.kt)與 [MainActivity](../app/src/main/java/sample/inbox/MainActivity.kt)。Intent 只持有一次性隨機代碼。代碼在程序內最多保留五分鐘，登出即清除。 |
| 登入與失效 | [MainActivity](../app/src/main/java/sample/inbox/MainActivity.kt) 在原 App 開始登入驗證前取得 `attempt`。成功或失效回呼必須使用該次物件。新登入、登出或逾時會使舊回呼失效。 |
| 呈現與已讀 | [Center](../app/src/main/java/sample/inbox/Center.kt) 只允許同一有效登入且唯一匹配的項目。重驗期限較短時，採較早的截止時間。詳情完成排版後由 [AuthorizedInbox](../app/src/main/java/sample/inbox/AuthorizedInbox.kt) 重查並呼叫開啟及單筆已讀操作。一般清單更新不會取消這次作業。 |
| 本機確認 | [ReadBack](../app/src/main/java/sample/inbox/ReadBack.kt) 有限次查核既有授權範圍。未讀數只隨 SDK 讀回的結果改變。回到清單時若仍未讀可再查一次。切帳、逾時或離頁即停止，不重送也不額外刷新。 |

## 定存優惠的兩種目的地

| 允許的路由 | 行為 |
|---|---|
| `bankapp://deposit/apply` | 開啟[唯讀定存資訊](../app/src/main/java/sample/inbox/NotificationScreen.kt)。不提供輸入、申請或扣款功能，不變更該則已讀。 |
| `bankapp://inbox/detail` | 只開啟[已驗證的同一則詳情](../app/src/main/java/sample/inbox/Center.kt)。無法唯一定位時不顯示內容。 |

上述兩個完整字串只在 App 內比對，無公開 URI 入口。不接受額外參數、大小寫變化或不明路徑。`DeliveryGrant.tap` 必須為已核實的原始推播 ID 與該則核准目的地。未授權點擊不會阻止已取得獨立收件授權的通知出現在清單。

Journey 可設定點擊目的地並勾選 Send Copy to Inbox。標準副本在下次刷新後才出現。Alert + Inbox 可能先只有部分資訊，本範例不讓這類訊息沿用 PCTI 的直接路由。實際點擊須同時匹配可信授權回傳的 `tap`、SDK 推播副本的 ID 和網址、Inbox 動作及目標列。原始推播 ID 與 Inbox ID 之間的關聯需另外驗證，禁止僅憑相同網址選取第一筆。

同一工作階段內暫待下載最多 60 秒，沒有背景輪詢。離開、登出、逾時、取消、查無有效關聯或更換帳戶時捨棄未完成操作。程序被回收或未登入時只回登入入口，登入成功後由使用者重新選取已授權通知。通用系統通知不含個人資料。Android 背景可能自行顯示 FCM notification payload，發送端也必須採通用文案且不得夾帶個資或私密圖片。

## 圖片與連結

[Pictures](../app/src/main/java/sample/inbox/Pictures.kt)預設空清單。需要圖文時由整合方核准固定公開 PNG 的完整 HTTPS 網址與 SHA-256。禁止查詢參數、帳戶路徑、重新導向、任意網頁、Cookie 和未核准主機。圖片限 512 KiB 及每邊 1536 像素。下載前及 UI 更新前重查授權。URL 僅可導向上述 App 路由或核准的 App 內大圖。已開始的網路請求可能完成，失效後不顯示結果。外部主機仍可能取得一般網路連線資訊。

## iOS 對照，僅供設計

系統通知回呼交給推播模組的 `setNotificationResponse`。OpenDirect 連結由 `URLHandlingDelegate` 接手，需套用相同的登入、收件者和目的地檢查。參見 [URL 處理指南](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_push_notifications_ios_urls_handle.html)與[推播模組回呼參考](https://salesforce-marketingcloud.github.io/MarketingCloudSDK-iOS/appledocs/MarketingCloudSdk/9.0/Classes/PushModule.html)。後者為較早版文件，最終簽名仍需核對專案實際使用的 PushFeatureSDK。

依 [iOS 12 Inbox 指南](https://developer.salesforce.com/docs/marketing/mobile-unified-sdk/guide/mc_engagement_upgrade_ios_v12_inbox_messaging.html)，使用 `InboxFeature.requestSdk`、`refreshMessages` 和 `getAllMessages`，核對唯一訊息後顯示。停用通知點擊自動已讀，詳情呈現後才用 `markMessageRead(id:)`，開啟統計另用 `trackMessageOpenEvent`。本專案未建置或執行 iOS。
