# 建置與設定

只參考函式寫法時不需要建置，直接看 [README](../README.md) 即可。

## 建置

使用 Android Studio 開啟專案根目錄。安裝 Android SDK Platform 36，選用與 Gradle 9.4.1、Android Gradle Plugin 9.2.1 相容的 JDK。Java 編譯目標為 17，最低支援 API 26，compileSdk 與 targetSdk 均為 36。參考 App 的 applicationId 是 `sample.inbox.reference.mce`。

命令列可使用 JDK 21。設定 `JAVA_HOME` 或確認 `PATH` 上的 Java 版本正確，並以 `ANDROID_HOME` 或根目錄 `local.properties` 的 `sdk.dir` 指定 SDK 位置。

已備妥 Gradle 與套件快取時，在 Windows PowerShell 執行下列命令。首次建置若沒有快取，先依組織規定連上核准套件庫，移除 `--offline` 取得依賴。macOS 與 Linux 使用 `./gradlew`。

```powershell
.\gradlew.bat --offline :app:assembleDebug
.\gradlew.bat --offline :app:dependencies --configuration debugRuntimeClasspath
```

APK 位於 `app/build/outputs/apk/debug/app-debug.apk`。只做建置可略過以下設定。

## 啟用 SDK 前先準備兩份本機檔案

從空白範本複製。若已有設定，請保留原檔。MCE 與 Firebase 登錄的 Android 套件名稱都要對應 `applicationId`。修改設定後須重新建置。

| 範本 → 本機位置 | 欄位及來源 |
| --- | --- |
| [mce.properties.example](../mce.properties.example) → `mce.properties` | 從 MobilePush App 取得 `MCE_APP_ID`、`MCE_TOKEN`、`MCE_URL`（HTTPS 端點）、`MCE_MID`。 |
| [firebase_config.xml.example](../firebase_config.xml.example) → `app/src/main/res/values/firebase_config.xml` | 從 Firebase Android App 填入 `google_app_id`、`google_api_key`、`project_id`、`gcm_defaultSenderId`。若 `values` 不存在，先建立資料夾。 |

此版由 `FirebaseOptions.fromResource` 讀取資源，不需要 Google Services 外掛。Firebase 的 Sender ID 仍須填入 XML。MobilePush 則不另外設定 Sender ID，由 App 交付 FCM Token。設定不齊時，這條初始化路徑會停止。

**兩份本機設定均不可提交。** [忽略規則](../.gitignore#L7-L19) 已列入檔名。App 內設定可從建置產物讀取，切勿放入伺服器端密鑰、服務帳戶、簽章私鑰或使用者憑證。不要把 Token、完整推播內容或帳戶識別寫入記錄。

## 常見問題

| 現象 | 優先檢查 |
| --- | --- |
| 建置出現 `No cached version` | 確認 [套件庫](../settings.gradle.kts) 可用，完成首次連線建置。檢查依賴樹是否仍標示 `FAILED`。 |
| 停在登入提示 | 單獨執行範例時這是預期畫面。若原 App 已登入，請核對開始驗證時的 `beginLogin()` 與成功時的 `authenticated(...)` 是否在主執行緒使用同一次 `attempt`。 |
| 登入後清單空白 | 依序查兩份設定、模組就緒、當前裝置、`DeliveryAuthority`、副本與到期時間。`DeliveryAuthority` 預設全部拒絕，未接入時清單本來就是空的。 |
| 系統通知未到或點擊無反應 | 查系統權限與頻道、FCM Token、MCE 裝置註冊、同意狀態及副本配對。 |
| 明明開啟過，返回仍未讀 | 已讀要求與 SDK 實際儲存有時間差。[ReadBack](../app/src/main/java/sample/inbox/ReadBack.kt#L7-L32) 以 100、300、750、1500 毫秒間隔有限次重讀，返回可再查一次。以讀回值更新，不重送開啟事件。 |
| 詳情無圖片 | 檢查 HTTPS 完整網址、PNG、檔案大小與摘要。圖片目錄預設為空。 |
