package sample.inbox

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val ink = Color(0xFF152F43)
private val muted = Color(0xFF627587)
private val accent = Color(0xFF007A72)
private val rule = Color(0xFFE3E9EC)
private val page = Color(0xFFF3F7F8)
private val date = DateTimeFormatter.ofPattern("yyyy/MM/dd").withZone(ZoneId.of("Asia/Taipei"))
private val bold = FontWeight.Bold

@Composable
fun NotificationScreen(center: Center, requestPermission: () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(primary = accent, onSurface = ink)) {
        Surface(color = Color.White, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                val session = center.session
                val notice = center.detail
                Header(center, notice != null || center.deposit != null)
                HorizontalDivider(color = rule)
                if (session == null) {
                    SignIn(requestPermission)
                } else key(session, center.section) {
                    val scroll = rememberLazyListState()
                    if (center.deposit != null) {
                        BackHandler { center.back() }
                        DepositInformation()
                    } else if (notice != null) {
                        BackHandler { center.back() }
                        key(notice.id) { Detail(center, session, notice) }
                    } else {
                        Tabs(center)
                        val rows = center.rows
                        Row(Modifier.fillMaxWidth().background(page).padding(20.dp, 11.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            val source = if (center.section == Section.INBOX) "SDK 收件匣" else "銀行通知"
                            Text("$source  ·  共 ${rows.size} 則", color = muted, fontSize = 13.sp)
                            Spacer(Modifier.weight(1f))
                            Text("${rows.count { !it.read }} 則未讀", color = accent,
                                fontSize = 13.sp, fontWeight = bold)
                        }
                        LazyColumn(state = scroll) {
                            if (rows.isEmpty()) item {
                                Text(
                                    if (center.section == Section.INBOX) "目前沒有可顯示的通知"
                                    else "待接入銀行通知服務",
                                    Modifier.padding(28.dp), color = muted
                                )
                            }
                            items(rows, key = { it.id }) { row ->
                                NotificationRow(row) { center.selectItem(row, session) }
                                if (center.section == Section.INBOX &&
                                    row.approvedTaps.singleOrNull()?.target == Target.DEPOSIT) {
                                    OutlinedButton(
                                        onClick = { center.selectDeposit(session, row) },
                                        modifier = Modifier.padding(start = 20.dp, bottom = 14.dp)
                                    ) { Text("查看定存資訊") }
                                }
                                HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = rule)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(center: Center, detail: Boolean) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 66.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (detail) IconButton(onClick = center::back) { Chevron(true) }
        else Spacer(Modifier.width(12.dp))
        Text(if (center.deposit != null) "定存資訊" else if (detail) "通知詳情" else "通知中心", Modifier.weight(1f),
            color = ink, fontSize = if (detail) 21.sp else 25.sp, fontWeight = bold)
        val session = center.session
        if (session != null) Box {
            TextButton(onClick = { menu = true }) {
                Text("帳戶  ▾", fontSize = 14.sp)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("登出") }, onClick = { menu = false; center.endSession() })
            }
        }
    }
}

@Composable
private fun SignIn(requestPermission: () -> Unit) {
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("請由銀行 App 登入", fontSize = 21.sp, fontWeight = bold)
        Text("登入後僅顯示已確認收件人的通知。", color = muted)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            OutlinedButton(onClick = requestPermission) { Text("允許系統通知") }
        }
    }
}

@Composable
private fun Tabs(center: Center) {
    Row(Modifier.fillMaxWidth()) {
        Section.entries.forEach { section ->
            val chosen = section == center.section
            Column(Modifier.weight(1f).clickable { center.select(section) },
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(section.label, Modifier.padding(vertical = 14.dp), color = if (chosen) accent else muted,
                    fontWeight = if (chosen) bold else FontWeight.Normal, fontSize = 16.sp)
                Box(Modifier.width(82.dp).height(3.dp).background(if (chosen) accent else Color.Transparent,
                    RoundedCornerShape(4.dp)))
            }
        }
    }
}

@Composable
private fun Metadata(row: Notice) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val tint = if (row.category == "優惠") accent else Color(0xFF9B501A)
        Text(row.category, Modifier.background(tint.copy(alpha = .09f), RoundedCornerShape(5.dp))
            .padding(8.dp, 2.dp), color = tint, fontSize = 12.sp, fontWeight = bold)
        Spacer(Modifier.width(10.dp))
        Text(date.format(Instant.ofEpochMilli(row.sentAt)), fontSize = 13.sp, color = muted)
        if (!row.read) {
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(8.dp).background(accent, CircleShape)
                .semantics { contentDescription = "未讀" })
        }
    }
}

@Composable
private fun NotificationRow(row: Notice, open: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = open).padding(20.dp, 16.dp)) {
        Metadata(row)
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(row.title, color = if (row.read) muted else ink, fontSize = 18.sp, lineHeight = 26.sp,
                    fontWeight = if (row.read) FontWeight.Normal else bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (row.summary.isNotBlank()) Text(row.summary, Modifier.padding(top = 4.dp),
                    fontSize = 15.sp, lineHeight = 22.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (row.read) Color(0xFF74828D) else muted)
            }
            Spacer(Modifier.width(14.dp))
            Chevron(false)
        }
    }
}

@Composable
private fun Chevron(back: Boolean) {
    Canvas(Modifier.size(16.dp).semantics { contentDescription = if (back) "返回" else "查看詳情" }) {
        val start = if (back) size.width * .75f else size.width * .25f
        val mid = Offset(size.width - start, size.height / 2)
        for (y in listOf(.1f, .9f)) drawLine(if (back) ink else Color(0xFF93A6B0),
            Offset(start, size.height * y), mid, 1.8.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
private fun Detail(center: Center, owner: Session, row: Notice) {
    var laidOut by remember { mutableStateOf(false) }
    // A shortened grant or SDK read update can replace the row before this effect runs.
    // Center deduplicates calls for the current selection, independently of recomposition.
    LaunchedEffect(laidOut, owner, row) { if (laidOut) center.rendered(owner, row) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp)
        .onGloballyPositioned { if (it.size.height > 0) laidOut = true }) {
        Metadata(row)
        Text(row.title, Modifier.padding(vertical = 16.dp), color = ink,
            fontWeight = bold, fontSize = 24.sp, lineHeight = 34.sp)
        if (row.summary != row.body && row.summary.isNotBlank())
            Text(row.summary, Modifier.padding(bottom = 14.dp), color = muted, fontSize = 15.sp)
        row.image?.let { key(row) { Picture(center, owner, row, it, false) } }
        HorizontalDivider(color = rule)
        Spacer(Modifier.height(16.dp))
        for (line in row.body.lines()) {
            val heading = line.startsWith("# ")
            Text(line.removePrefix("# "), color = ink, fontSize = if (heading) 18.sp else 16.sp,
                fontWeight = if (heading) bold else FontWeight.Normal, lineHeight = 26.sp)
        }
        row.link?.takeIf { approvedPicture(it) != null }?.let {
            key(row) { Picture(center, owner, row, it, true) }
        }
    }

}

@Composable
private fun Picture(center: Center, owner: Session, row: Notice, url: String, button: Boolean) {
    var image by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun request() = center.authorizeAction(owner, row) {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { readPicture(url) }
            center.authorizeAction(owner, row) {
                image = loaded
                failed = loaded == null
            }
        }
    }
    if (button) TextButton(onClick = { request() }) { Text("開啟活動大圖") }
    else LaunchedEffect(url) { request() }
    if (failed) Text("暫時無法載入圖片", color = muted)
    image?.takeIf { center.showing(owner, row) }?.let { bitmap ->
        if (button) AlertDialog(onDismissRequest = { image = null },
            text = { Image(bitmap.asImageBitmap(), "活動大圖") },
            confirmButton = { TextButton(onClick = { image = null }) { Text("關閉") } })
        else Image(bitmap.asImageBitmap(), "通知圖片", Modifier.fillMaxWidth().heightIn(max = 240.dp))
    }
}

@Composable
private fun DepositInformation() {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("新臺幣定期存款", fontSize = 24.sp, fontWeight = bold, color = ink)
        Text("此頁僅供查閱定存通知。辦理定存請使用銀行 App 的定期存款服務。", color = muted,
            fontSize = 16.sp, lineHeight = 26.sp)
        HorizontalDivider(color = rule)
        Text("本頁無法建立定存或進行扣款。", color = ink, fontSize = 15.sp)
    }
}
