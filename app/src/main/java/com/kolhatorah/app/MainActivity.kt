package com.kolhatorah.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.viewinterop.AndroidView
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

private val Ink = Color(0xFF0B1018)
private val Panel = Color(0xFF151E2B)
private val Panel2 = Color(0xFF1C2938)
private val Gold = Color(0xFFD6B56D)
private val Muted = Color(0xFF9EADBD)
private val Cream = Color(0xFFF7F1E5)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(11,16,24)
        window.navigationBarColor = android.graphics.Color.rgb(11,16,24)
        setContent { KolHaravApp() }
    }
}

private data class Rabbi(val name: String, val channelId: String = "", val channelUrl: String = "", val countryCode: String = "")
private data class RabbiVideo(
    val id: String,
    val title: String,
    val channelName: String,
    val durationSeconds: Int,
    val thumbnailUrl: String = ""
) {
    val durationLabel: String
        get() = "%d:%02d".format(durationSeconds / 60, durationSeconds % 60)
}

private enum class Tab(val label: String) {
    HOME("ראשי"), ADD("ניהול רבנים"), FAVORITES("מועדפים"), SETTINGS("הגדרות"), PLAYER("נגן")
}

@Composable
private fun KolHaravApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("kol_hatorah", Context.MODE_PRIVATE) }
    var selectedTab by remember { mutableStateOf(Tab.HOME) }
    var approved by remember { mutableStateOf(loadRabbis(prefs)) }
    var favorites by remember { mutableStateOf(prefs.getStringSet("favorites", emptySet())?.toSet() ?: emptySet()) }
    var apiKey by remember { mutableStateOf(prefs.getString("youtube_api_key", "") ?: "") }
    var searchProvider by remember { mutableStateOf(prefs.getString("search_provider", "public") ?: "public") }
    var monidKey by remember { mutableStateOf(prefs.getString("monid_api_key", "") ?: "") }
    var invidiousUrl by remember { mutableStateOf(prefs.getString("invidious_url", "https://inv.nadeko.net") ?: "https://inv.nadeko.net") }
    var cloudflareWorkerUrl by remember { mutableStateOf(prefs.getString("cloudflare_worker_url", "") ?: "") }
    var videoQuality by remember { mutableStateOf(prefs.getString("video_quality", "אוטומטית") ?: "אוטומטית") }
    var audioQuality by remember { mutableStateOf(prefs.getString("audio_quality", "אוטומטית") ?: "אוטומטית") }
    var playbackMode by remember { mutableStateOf(prefs.getString("playback_mode", "בחירה בכל סרטון") ?: "בחירה בכל סרטון") }
    var volumePercent by remember { mutableIntStateOf(prefs.getInt("volume_percent", 100).coerceIn(0, 200)) }
    var playerUrl by remember { mutableStateOf("") }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Gold, onPrimary = Ink, secondary = Gold,
            background = Ink, surface = Panel, onSurface = Cream,
            onBackground = Cream, surfaceVariant = Panel2
        )
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) {
            Scaffold(
                containerColor = Ink,
                bottomBar = {
                    NavigationBar(containerColor = Panel, contentColor = Cream) {
                        Tab.entries.filter { it != Tab.ADD && it != Tab.PLAYER }.forEach { tab ->
                            NavigationBarItem(
                                selected = selectedTab == tab,
                                onClick = { selectedTab = tab },
                                icon = {
                                    Icon(
                                        when (tab) {
                                            Tab.HOME -> Icons.Default.Home
                                            Tab.ADD -> Icons.Default.PersonAdd
                                            Tab.FAVORITES -> Icons.Default.Bookmark
                                            Tab.SETTINGS -> Icons.Default.Settings
                                            Tab.PLAYER -> Icons.Default.PlayArrow
                                        }, contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label, fontSize = 11.sp) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Gold, selectedTextColor = Gold,
                                    indicatorColor = Panel2, unselectedIconColor = Muted,
                                    unselectedTextColor = Muted
                                )
                            )
                        }
                    }
                }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    when (selectedTab) {
                        Tab.HOME -> HomeScreen(approved, cloudflareWorkerUrl, onAdd = { selectedTab = Tab.ADD }, onOpenVideo = { playerUrl = it; selectedTab = Tab.PLAYER })
                        Tab.ADD -> AddRabbiScreen(
                            onBack = { selectedTab = Tab.SETTINGS },
                            apiKey = apiKey,
                            searchProvider = searchProvider,
                            monidKey = monidKey,
                            invidiousUrl = invidiousUrl,
                            cloudflareWorkerUrl = cloudflareWorkerUrl,
                            approved = approved,
                            onApprove = { rabbi ->
                                approved = (approved + rabbi).distinctBy { it.name }
                                saveRabbis(prefs, approved)
                            }
                        )
                        Tab.FAVORITES -> FavoritesScreen(
                            approved.filter { favorites.contains(it.name) },
                            onOpenVideo = { playerUrl = it; selectedTab = Tab.PLAYER }
                        )
                        Tab.PLAYER -> InAppPlayerScreen(playerUrl, onBack = { selectedTab = Tab.HOME })
                        Tab.SETTINGS -> SettingsScreen(
                            apiKey, { apiKey = it; prefs.edit().putString("youtube_api_key", it).apply() },
                            searchProvider, { searchProvider = it; prefs.edit().putString("search_provider", it).apply() },
                            monidKey, { monidKey = it; prefs.edit().putString("monid_api_key", it).apply() },
                            invidiousUrl, { invidiousUrl = it; prefs.edit().putString("invidious_url", it).apply() },
                            cloudflareWorkerUrl, { cloudflareWorkerUrl = it; prefs.edit().putString("cloudflare_worker_url", it).apply() },
                            videoQuality, { videoQuality = it; prefs.edit().putString("video_quality", it).apply() },
                            audioQuality, { audioQuality = it; prefs.edit().putString("audio_quality", it).apply() },
                            playbackMode, { playbackMode = it; prefs.edit().putString("playback_mode", it).apply() },
                            approved, onAddRabbi = { selectedTab = Tab.ADD }, volumePercent = volumePercent, onVolumeChange = { volumePercent = it; prefs.edit().putInt("volume_percent", it).apply() }, onRemove = { rabbi ->
                                approved = approved.filterNot { it.name == rabbi.name }
                                favorites = favorites - rabbi.name
                                saveRabbis(prefs, approved)
                                prefs.edit().putStringSet("favorites", favorites).apply()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    rabbis: List<Rabbi>,
    workerUrl: String,
    onAdd: () -> Unit,
    onOpenVideo: (String) -> Unit
) {
    var selectedCategory by remember { mutableIntStateOf(-1) }
    var videos by remember { mutableStateOf<List<RabbiVideo>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun loadCategory(category: Int) {
        selectedCategory = category
        videos = emptyList()
        if (workerUrl.isBlank() || !workerUrl.trim().startsWith("https://")) {
            status = "כדי לטעון שיעורים, יש להזין כתובת HTTPS תקינה של Worker בהגדרות. התוכן ייטען רק מהערוצים שאישרת."
            return
        }
        val channelIds = rabbis.map { it.channelId }.filter { it.startsWith("UC") }.distinct()
        if (channelIds.isEmpty()) {
            status = "עדיין אין רבנים מאושרים עם מזהה ערוץ תקין. הוסף ואשר רבנים תחילה."
            return
        }
        loading = true
        status = "טוען שיעורים מהערוצים שאישרת..."
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { fetchApprovedRabbiVideos(workerUrl, channelIds) }
            }
            result.fold(
                onSuccess = { all ->
                    videos = all.filter { video ->
                        when (category) {
                            0 -> video.durationSeconds < 180
                            1 -> video.durationSeconds >= 180 && video.durationSeconds <= 1200
                            else -> video.durationSeconds > 1200
                        }
                    }
                    status = if (videos.isEmpty()) "לא נמצאו כרגע סרטונים בקטגוריה הזו מהערוצים שאישרת. אפשר לנסות שוב מאוחר יותר."
                        else "נמצאו ${videos.size} שיעורים מהערוצים המאושרים."
                },
                onFailure = { status = "טעינת השיעורים נכשלה: ${it.message ?: "שגיאת חיבור"}" }
            )
            loading = false
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("קול הרב", color = Cream, fontSize = 29.sp, fontWeight = FontWeight.Bold)
                    Text("השיעורים שבחרת. במקום אחד.", color = Muted, fontSize = 13.sp)
                }
                Box(Modifier.size(46.dp).clip(CircleShape).background(Panel2), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.AutoStories, null, tint = Gold, modifier = Modifier.size(25.dp))
                }
            }
        }
        item {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF26374A), Color(0xFF171F2C))))
                    .padding(20.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("לימוד שמתחבר ליום שלך", color = Gold, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("התוכן שלך מתחיל כאן", color = Cream, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("יוצגו רק סרטונים מהערוצים שאישרת.", color = Muted, fontSize = 13.sp)
                }
            }
        }
        item {
            Text("הספרייה שלך", color = Cream, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CategoryCard("שיעורים קצרים", "עד 3 דקות", Icons.Default.Bolt, Modifier.weight(1f), selectedCategory == 0) { loadCategory(0) }
                CategoryCard("שיעורים בינוניים", "3–20 דקות", Icons.Default.Schedule, Modifier.weight(1f), selectedCategory == 1) { loadCategory(1) }
                CategoryCard("שיעורים מלאים", "מעל 20 דקות", Icons.Default.MenuBook, Modifier.weight(1f), selectedCategory == 2) { loadCategory(2) }
            }
        }
        if (selectedCategory >= 0) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(listOf("שיעורים קצרים", "שיעורים בינוניים", "שיעורים מלאים")[selectedCategory],
                        color = Cream, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { loadCategory(selectedCategory) }, enabled = !loading) {
                        Icon(Icons.Default.Refresh, null, tint = Gold)
                        Text("רענון", color = Gold)
                    }
                }
                if (loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Gold)
                }
                if (status.isNotBlank()) Text(status, color = Muted, fontSize = 12.sp)
            }
            items(videos, key = { it.id }) { video ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel)
                        .clickable { onOpenVideo("https://www.youtube.com/embed/${video.id}?autoplay=1") }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(video.title, color = Cream, fontWeight = FontWeight.SemiBold, maxLines = 2)
                        Text(video.channelName, color = Muted, fontSize = 12.sp)
                        Text(video.durationLabel, color = Gold, fontSize = 12.sp)
                    }
                    Icon(Icons.Default.PlayCircle, null, tint = Gold, modifier = Modifier.size(34.dp))
                }
            }
        } else {
            item {
                Text("בחר אחת משלוש הקטגוריות כדי לטעון שיעורים מהערוצים שאישרת.", color = Muted, fontSize = 12.sp)
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("הרבנים שאישרת", color = Cream, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("${rabbis.size} רבנים", color = Muted, fontSize = 12.sp)
            }
            if (rabbis.isEmpty()) {
                EmptyState(Icons.Default.PersonSearch, "עדיין לא הוספת רבנים",
                    "חפש רב, אמת את הערוץ ואשר אותו. רק הערוצים שאישרת ישמשו להצגת שיעורים.", null, {})
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rabbis.forEach { rabbi ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Person, null, tint = Gold)
                            Spacer(Modifier.width(10.dp))
                            Text(rabbi.name, color = Cream, modifier = Modifier.weight(1f))
                            Text("מאושר", color = Muted, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InAppPlayerScreen(url: String, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Ink)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null, tint = Gold) }
            Text("נגן קול הרב", color = Cream, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        if (url.isBlank()) {
            Text("לא נבחר תוכן להפעלה.", color = Muted, modifier = Modifier.padding(20.dp))
        } else {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    webViewClient = WebViewClient()
                    loadUrl(url)
                }
            }, update = { webView -> if (webView.url != url) webView.loadUrl(url) })
        }
    }
}
@Composable
private fun CategoryCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: () -> Unit = {}
) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(if (selected) Panel2 else Panel)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 13.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Icon(icon, null, tint = Gold, modifier = Modifier.size(20.dp))
        Text(title, color = Cream, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2)
        Text(subtitle, color = Muted, fontSize = 10.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun AddRabbiScreen(
    onBack: () -> Unit,
    apiKey: String,
    searchProvider: String,
    monidKey: String,
    invidiousUrl: String,
    cloudflareWorkerUrl: String,
    approved: List<Rabbi>,
    onApprove: (Rabbi) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Rabbi>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("רק ערוצים ששמם מתחיל בדיוק ב״הרב״ ושמדינת הערוץ שלהם מוגדרת ישראל (IL) יוצגו.") }
    var showInAppSearch by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null, tint = Gold) }
            Text("ניהול רבנים", color = Cream, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        Text("הסינון קבוע ואינו ניתן לביטול: שם הערוץ חייב להתחיל ב״הרב״ ומדינת הערוץ חייבת להיות ישראל.", color = Muted, fontSize = 13.sp)
        OutlinedTextField(
            value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("לדוגמה: יגאל כהן או הרב יגאל כהן") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            singleLine = true, shape = RoundedCornerShape(16.dp)
        )
        Button(
            onClick = {
                searching = true
                results = emptyList()
                message = "מחפש ערוצים שעומדים בכללי הסינון..."
                scope.launch {
                    val found = withContext(Dispatchers.IO) {
                        runCatching {
                            val normalizedQuery = query.trim().let { if (it.startsWith("הרב")) it else "הרב $it" }
                            when (searchProvider) {
                                "cloudflare" -> searchWithCloudflare(cloudflareWorkerUrl, normalizedQuery)
                                "monid" -> searchWithMonid(monidKey, normalizedQuery)
                                "invidious" -> searchWithInvidious(invidiousUrl, normalizedQuery)
                                "youtube" -> searchIsraeliRabbiChannels(apiKey, normalizedQuery)
                                else -> searchIsraeliRabbisAutomatically(query)
                            }
                        }.getOrElse { error ->
                            emptyList<Rabbi>() to "החיפוש נכשל: ${error.message ?: "שגיאת חיבור"}. אפשר לנסות שוב."
                        }
                    }
                    results = found.first
                    message = found.second
                    searching = false
                }
            },
            enabled = query.trim().length >= 2 && !searching,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
        ) {
            if (searching) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            else Text("חיפוש ערוצים מאושרים בלבד")
        }
        Surface(color = Panel, shape = RoundedCornerShape(16.dp)) {
            Text("החיפוש מתבצע אוטומטית דרך כמה שירותים ציבוריים. אין צורך במפתח, בחשבון או בהגדרה ידנית. רק ערוץ עם מדינת ישראל מפורשת יאושר.", color = Muted, modifier = Modifier.padding(14.dp), fontSize = 12.sp)
        }
        Text(message, color = Muted, fontSize = 12.sp)
        OutlinedButton(
            onClick = { showInAppSearch = !showInAppSearch },
            enabled = query.trim().length >= 2,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Search, null)
            Spacer(Modifier.width(8.dp))
            Text(if (showInAppSearch) "הסתר תוצאות YouTube" else "חיפוש YouTube בתוך האפליקציה")
        }
        if (showInAppSearch && query.trim().length >= 2) {
            Surface(color = Panel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("תוצאות YouTube בתוך קול הרב", color = Cream, fontWeight = FontWeight.SemiBold)
                    Text("התוצאות מוצגות כאן בלי לצאת לאפליקציית YouTube. הן אינן מאושרות אוטומטית; אישור רבנים נשאר כפוף לסינון ישראל ושם ערוץ.", color = Muted, fontSize = 11.sp)
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(440.dp),
                        factory = { viewContext ->
                            WebView(viewContext).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                webViewClient = WebViewClient()
                                val term = query.trim().let { if (it.startsWith("הרב")) it else "הרב $it" }
                                val url = "https://www.youtube.com/results?search_query=" +
                                    java.net.URLEncoder.encode(term, "UTF-8")
                                loadUrl(url)
                            }
                        },
                        update = { webView ->
                            val term = query.trim().let { if (it.startsWith("הרב")) it else "הרב $it" }
                            val url = "https://www.youtube.com/results?search_query=" +
                                java.net.URLEncoder.encode(term, "UTF-8")
                            if (webView.url != url) webView.loadUrl(url)
                        }
                    )
                }
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            items(results, key = { it.channelId }) { rabbi ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(rabbi.name, color = Cream, fontWeight = FontWeight.SemiBold)
                        Text("ישראל · ערוץ עומד בתנאי הסף", color = Muted, fontSize = 11.sp)
                    }
                    Button(
                        onClick = { onApprove(rabbi); results = results.filterNot { it.channelId == rabbi.channelId } },
                        enabled = approved.none { it.channelId == rabbi.channelId },
                        colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
                    ) { Text(if (approved.any { it.channelId == rabbi.channelId }) "אושר" else "אישור") }
                }
            }
        }
    }
}


private fun searchWithMonid(apiKey: String, query: String): Pair<List<Rabbi>, String> {
    if (apiKey.isBlank()) return emptyList<Rabbi>() to "חסר מפתח Monid."
    if (!query.trim().startsWith("הרב") || query.trim().length <= 3) return emptyList<Rabbi>() to "החיפוש חסום: יש להתחיל ב״הרב״."
    return try {
        val url = URL("https://api.monid.ai/v1/run")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
        }
        val body = JSONObject()
            .put("provider", "sft")
            .put("endpoint", "/free/youtube/search")
            .put("input", JSONObject().put("query", query.trim()).put("limit", 25))
        val response = try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val raw = stream.bufferedReader().use { it.readText() }
            if (conn.responseCode !in 200..299) throw IllegalStateException("Monid HTTP ${conn.responseCode}")
            JSONObject(raw)
        } finally { conn.disconnect() }
        val output = response.opt("output")
        val arr = when (output) {
            is JSONArray -> output
            is JSONObject -> output.optJSONArray("items") ?: output.optJSONArray("results") ?: JSONArray()
            else -> JSONArray()
        }
        val matches = (0 until arr.length()).mapNotNull { i ->
            val item = arr.optJSONObject(i) ?: return@mapNotNull null
            val channel = item.optJSONObject("channel") ?: item.optJSONObject("authorInfo") ?: JSONObject()
            val name = (channel.optString("name").takeIf { it.isNotBlank() }
                ?: item.optString("channelName").takeIf { it.isNotBlank() }
                ?: item.optString("author").takeIf { it.isNotBlank() }
                ?: item.optString("channelTitle")).trim()
            val country = (channel.optString("countryCode").takeIf { it.isNotBlank() }
                ?: channel.optString("country").takeIf { it.isNotBlank() }
                ?: item.optString("countryCode").takeIf { it.isNotBlank() }
                ?: item.optString("country")).uppercase()
            val id = channel.optString("id").takeIf { it.isNotBlank() }
                ?: item.optString("channelId").takeIf { it.isNotBlank() }
                ?: item.optString("authorId")
            if (name.startsWith("הרב") && country == "IL" && !id.isNullOrBlank()) {
                Rabbi(name, id, "https://www.youtube.com/channel/$id", "IL")
            } else null
        }.distinctBy { it.channelId }
        matches to if (matches.isEmpty()) "Monid לא החזיר נתוני מדינה IL מפורשים לערוצים. לפי כללי הסינון, לא אושרו תוצאות."
        else "נמצאו ${matches.size} ערוצים שעברו את שני תנאי הסינון."
    } catch (e: Exception) {
        emptyList<Rabbi>() to "חיפוש Monid נכשל: ${e.message ?: "שגיאה לא ידועה"}"
    }
}



/**
 * Automatic no-key search chain. Only uses public instances listed by the
 * Invidious project; every candidate is subsequently checked against YouTube.
 */
private fun searchIsraeliRabbisAutomatically(query: String): Pair<List<Rabbi>, String> {
    val typedQuery = query.trim()
    if (typedQuery.isBlank() || typedQuery.length < 2) {
        return emptyList<Rabbi>() to "יש להקליד שם או חלק משם הרב."
    }
    val cleanQuery = if (typedQuery.startsWith("הרב")) typedQuery else "הרב $typedQuery"
    val candidateIds = linkedMapOf<String, String>()
    val failures = mutableListOf<String>()

    val pipedInstances = listOf(
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.leptons.xyz",
        "https://pipedapi.nosebs.ru"
    )
    for (base in pipedInstances) {
        if (candidateIds.size >= 12) break
        try {
            val url = URL(base + "/search?q=" +
                java.net.URLEncoder.encode(cleanQuery, "UTF-8") + "&filter=channels")
            val json = JSONObject(readApiWithTimeout(url, 4500, 5500))
            val items = json.optJSONArray("items") ?: JSONArray()
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                if (!item.optString("type").equals("channel", true)) continue
                val name = (item.optString("name").takeIf { it.isNotBlank() }
                    ?: item.optString("title")).trim()
                val channelPath = item.optString("url").ifBlank { item.optString("uploaderUrl") }
                val id = channelPath.substringAfter("/channel/", "").substringBefore("/")
                    .substringBefore("?").trim()
                if (name.startsWith("הרב") && id.startsWith("UC") && id.length > 10) {
                    candidateIds.putIfAbsent(id, name)
                }
            }
        } catch (error: Exception) {
            failures.add("Piped " + base.substringAfter("://") + ": " + (error.message ?: "לא זמין"))
        }
    }

    val invidiousInstances = listOf(
        "https://inv.nadeko.net",
        "https://invidious.nerdvpn.de",
        "https://yt.chocolatemoo53.com",
        "https://invidious.tiekoetter.com"
    )
    for (base in invidiousInstances) {
        if (candidateIds.size >= 12) break
        try {
            val url = URL(base + "/api/v1/search?q=" +
                java.net.URLEncoder.encode(cleanQuery, "UTF-8") +
                "&type=channel&region=IL")
            val array = JSONArray(readApiWithTimeout(url, 4500, 5500))
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                if (item.optString("type") != "channel") continue
                val name = item.optString("author").trim()
                val id = item.optString("authorId").trim()
                if (name.startsWith("הרב") && id.startsWith("UC") && id.length > 10) {
                    candidateIds.putIfAbsent(id, name)
                }
            }
        } catch (error: Exception) {
            failures.add("Invidious " + base.substringAfter("://") + ": " + (error.message ?: "לא זמין"))
        }
    }

    if (candidateIds.size < 12) {
        runCatching {
            val searchUrl = URL("https://www.youtube.com/results?search_query=" +
                java.net.URLEncoder.encode(cleanQuery, "UTF-8"))
            val html = readApiWithTimeout(searchUrl, 7000, 9000)
            val initialData = extractYtInitialData(html)
                ?: throw IllegalStateException("YouTube לא החזיר נתוני חיפוש קריאים")
            collectYouTubeChannelCandidates(initialData).forEach { (name, id) ->
                if (candidateIds.size < 12 && name.startsWith("הרב") &&
                    id.startsWith("UC") && id.length > 10) {
                    candidateIds.putIfAbsent(id, name)
                }
            }
        }.onFailure { failures.add("YouTube Search: " + (it.message ?: "לא זמין")) }
    }

    if (candidateIds.isEmpty()) {
        return emptyList<Rabbi>() to
            "לא התקבלו תוצאות מאף שירות חיפוש. בדוק חיבור אינטרנט ונסה שוב. פירוט: " +
            failures.take(3).joinToString(" · ").take(260)
    }

    val verified = mutableListOf<Rabbi>()
    var checked = 0
    for ((channelId, _) in candidateIds) {
        if (checked >= 12) break
        checked++
        val accepted = runCatching {
            val page = readYouTubeAboutPage(channelId)
            val officialTitle = extractYouTubeMetaContent(page, "og:title")
                ?.replace(" - YouTube", "")
                ?.trim()
                ?: return@runCatching null
            if (!officialTitle.startsWith("הרב")) return@runCatching null
            val initialData = extractYtInitialData(page) ?: return@runCatching null
            val countryValues = collectYouTubeCountryValues(initialData)
            val hasIsraeliCountry = countryValues.any { value ->
                when (value.trim().uppercase()) {
                    "IL", "ISRAEL", "ישראל" -> true
                    else -> false
                }
            }
            if (!hasIsraeliCountry) return@runCatching null
            Rabbi(officialTitle, channelId, "https://www.youtube.com/channel/$channelId", "IL")
        }.getOrNull()
        if (accepted != null) verified.add(accepted)
    }

    val results = verified.distinctBy { it.channelId }
    return results to if (results.isEmpty()) {
        "נמצאו $checked ערוצים בחיפוש, אבל YouTube לא הציג עבורם מדינת ישראל באופן מפורש. לכן לא אושרו תוצאות."
    } else {
        "נמצאו ${results.size} ערוצים מאומתים מתוך ${checked} שנבדקו. אפשר לאשר את הרבנים מהרשימה."
    }
}

private fun collectYouTubeChannelCandidates(root: JSONObject): List<Pair<String, String>> {
    val found = linkedMapOf<String, String>()
    fun walk(value: Any?) {
        when (value) {
            is JSONObject -> {
                // YouTube search results expose channelRenderer objects with a
                // browseId and a title. Ignore video renderers and other entities.
                val browseId = value.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
                    .ifBlank { value.optString("channelId") }
                val titleObject = value.optJSONObject("title")
                val title = titleObject?.optString("simpleText").orEmpty().ifBlank {
                    titleObject?.optJSONArray("runs")?.let { runs ->
                        (0 until runs.length()).mapNotNull { runs.optJSONObject(it)?.optString("text") }
                            .joinToString("")
                    }.orEmpty()
                }.trim()
                if (browseId.startsWith("UC") && browseId.length > 10 && title.isNotBlank()) {
                    found.putIfAbsent(browseId, title)
                }
                val keys = value.keys()
                while (keys.hasNext()) walk(value.opt(keys.next()))
            }
            is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i))
        }
    }
    walk(root)
    return found.map { (id, name) -> name to id }
}

private fun readApiWithTimeout(url: URL, connectTimeout: Int, readTimeout: Int): String {
    val connection = (url.openConnection() as HttpURLConnection)
    connection.connectTimeout = connectTimeout
    connection.readTimeout = readTimeout
    connection.requestMethod = "GET"
    connection.setRequestProperty("User-Agent", "KolHaTorah-Android/2.0")
    return try {
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw IllegalStateException("HTTP " + code)
        body
    } finally {
        connection.disconnect()
    }
}

private fun searchWithPublicYouTube(baseUrl: String, query: String): Pair<List<Rabbi>, String> {
    if (baseUrl.isBlank()) return emptyList<Rabbi>() to "חסרה כתובת שירות האיתור הציבורי."
    val cleanQuery = query.trim()
    if (!cleanQuery.startsWith("הרב") || cleanQuery.length <= 3) {
        return emptyList<Rabbi>() to "החיפוש חסום: יש להתחיל ב״הרב״."
    }

    return try {
        val base = baseUrl.trim().trimEnd('/')
        val searchUrl = URL(base + "/api/v1/search?q=" +
            java.net.URLEncoder.encode(cleanQuery, "UTF-8") + "&type=channel&region=IL")
        val searchArray = JSONArray(readApi(searchUrl))
        val candidates = (0 until searchArray.length()).mapNotNull { index ->
            val item = searchArray.optJSONObject(index) ?: return@mapNotNull null
            if (item.optString("type") != "channel") return@mapNotNull null
            val name = item.optString("author").trim()
            val id = item.optString("authorId").trim()
            if (name.startsWith("הרב") && id.startsWith("UC") && id.length > 10) name to id else null
        }.distinctBy { it.second }.take(8)

        val verified = candidates.mapNotNull { (_, channelId) ->
            runCatching {
                val page = readYouTubeAboutPage(channelId)
                val officialTitle = extractYouTubeMetaContent(page, "og:title")
                    ?.replace(" - YouTube", "")
                    ?.trim()
                    ?: return@runCatching null
                if (!officialTitle.startsWith("הרב")) return@runCatching null

                val initialData = extractYtInitialData(page) ?: return@runCatching null
                val countryValues = collectYouTubeCountryValues(initialData)
                val isIsrael = countryValues.any { value ->
                    val normalized = value.trim().uppercase()
                    normalized == "IL" || normalized == "ISRAEL" || normalized == "ישראל"
                }
                if (!isIsrael) return@runCatching null

                Rabbi(officialTitle, channelId, "https://www.youtube.com/channel/$channelId", "IL")
            }.getOrNull()
        }.distinctBy { it.channelId }

        verified to if (verified.isEmpty()) {
            "לא נמצאו ערוצים שעברו אימות בדף הרשמי. רק שם שמתחיל ב״הרב״ ומדינה שמופיעה במפורש כישראל יאושרו."
        } else {
            "נמצאו " + verified.size + " ערוצים שאומתו מול דפי YouTube הרשמיים."
        }
    } catch (e: Exception) {
        emptyList<Rabbi>() to ("החיפוש הציבורי נכשל: " + (e.message ?: "בדוק זמינות של שירות האיתור"))
    }
}

private fun readYouTubeAboutPage(channelId: String): String {
    val connection = (URL("https://www.youtube.com/channel/$channelId/about?hl=en").openConnection() as HttpURLConnection)
    connection.connectTimeout = 6000
    connection.readTimeout = 7000
    connection.requestMethod = "GET"
    connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
    connection.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
    return try {
        val code = connection.responseCode
        if (code !in 200..299) throw IllegalStateException("YouTube returned HTTP $code")
        connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
            val output = StringBuilder()
            val buffer = CharArray(8192)
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                output.append(buffer, 0, count)
                if (output.length > 8 * 1024 * 1024) {
                    throw IllegalStateException("YouTube page is too large to inspect safely")
                }
            }
            output.toString()
        }
    } finally {
        connection.disconnect()
    }
}

private fun extractYouTubeMetaContent(html: String, property: String): String? {
    val escaped = Regex.escape(property)
    val patterns = listOf(
        Regex("""<meta[^>]*property=["']$escaped["'][^>]*content=["']([^"']*)["'][^>]*>""", RegexOption.IGNORE_CASE),
        Regex("""<meta[^>]*content=["']([^"']*)["'][^>]*property=["']$escaped["'][^>]*>""", RegexOption.IGNORE_CASE)
    )
    val raw = patterns.firstNotNullOfOrNull { it.find(html)?.groupValues?.getOrNull(1) } ?: return null
    return raw.replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}

private fun extractYtInitialData(html: String): JSONObject? {
    val marker = html.indexOf("ytInitialData")
    if (marker < 0) return null
    val start = html.indexOf('{', marker)
    if (start < 0) return null

    var depth = 0
    var inString = false
    var escaped = false
    for (index in start until html.length) {
        val character = html[index]
        if (inString) {
            if (escaped) escaped = false
            else if (character == '\\') escaped = true
            else if (character == '"') inString = false
        } else {
            when (character) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        return runCatching { JSONObject(html.substring(start, index + 1)) }.getOrNull()
                    }
                }
            }
        }
        if (index - start > 8 * 1024 * 1024) return null
    }
    return null
}

private fun collectYouTubeCountryValues(root: Any?): List<String> {
    val values = mutableListOf<String>()
    fun directCountryFields(obj: JSONObject) {
        listOf("country", "countryCode", "countryName").forEach { key ->
            val value = obj.opt(key)
            if (value is String && value.isNotBlank()) values.add(value.trim())
            if (value is JSONObject) {
                val simple = value.optString("simpleText")
                if (simple.isNotBlank()) values.add(simple.trim())
            }
        }
    }
    fun walk(value: Any?) {
        when (value) {
            is JSONObject -> {
                val keys = value.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val child = value.opt(key)
                    if ((key == "channelMetadataRenderer" || key == "aboutChannelViewModel") &&
                        child is JSONObject) directCountryFields(child)
                    walk(child)
                }
            }
            is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i))
        }
    }
    walk(root)
    return values.distinct()
}

private fun searchWithInvidious(baseUrl: String, query: String): Pair<List<Rabbi>, String> {
    if (baseUrl.isBlank()) return emptyList<Rabbi>() to "חסרה כתובת שרת Invidious."
    if (!query.trim().startsWith("הרב") || query.trim().length <= 3) return emptyList<Rabbi>() to "החיפוש חסום: יש להתחיל ב״הרב״."
    return try {
        val base = baseUrl.trim().trimEnd('/')
        val search = URL("$base/api/v1/search?q=${java.net.URLEncoder.encode(query.trim(), "UTF-8")}&type=channel&region=IL")
        val arr = JSONArray(readApi(search))
        val candidates = (0 until arr.length()).mapNotNull { i ->
            val item = arr.optJSONObject(i) ?: return@mapNotNull null
            if (item.optString("type") != "channel") return@mapNotNull null
            val name = item.optString("author").trim()
            val id = item.optString("authorId")
            if (name.startsWith("הרב") && id.isNotBlank()) Pair(name, id) else null
        }
        val verified = candidates.mapNotNull { (name, id) ->
            val details = JSONObject(readApi(URL("$base/api/v1/channels/$id")))
            val country = (details.optString("countryCode").takeIf { it.isNotBlank() }
                ?: details.optString("country")).uppercase()
            if (country == "IL") Rabbi(name, id, "https://www.youtube.com/channel/$id", "IL") else null
        }.distinctBy { it.channelId }
        verified to if (verified.isEmpty()) "Invidious לא סיפק מדינת ערוץ IL מאומתת. לא אושרו תוצאות."
        else "נמצאו ${verified.size} ערוצים שעברו את שני תנאי הסינון."
    } catch (e: Exception) {
        emptyList<Rabbi>() to "חיפוש Invidious נכשל: ${e.message ?: "בדוק כתובת שרת וזמינות"}"
    }
}

private fun searchWithCloudflare(workerUrl: String, query: String): Pair<List<Rabbi>, String> {
    if (workerUrl.isBlank()) return emptyList<Rabbi>() to "חסרה כתובת Cloudflare Worker."
    if (!query.trim().startsWith("הרב") || query.trim().length <= 3) return emptyList<Rabbi>() to "החיפוש חסום: יש להתחיל ב״הרב״."
    return try {
        val separator = if (workerUrl.contains("?")) "&" else "?"
        val url = URL(workerUrl.trim() + separator + "q=" + java.net.URLEncoder.encode(query.trim(), "UTF-8"))
        val json = JSONObject(readApi(url))
        if (!json.optBoolean("ok", true)) {
            val serverError = json.optString("message").takeIf { it.isNotBlank() }
                ?: json.optString("error").takeIf { it.isNotBlank() }
                ?: "השרת החזיר שגיאה ללא פירוט"
            throw IllegalStateException(serverError)
        }
        val arr = json.optJSONArray("items") ?: json.optJSONArray("results") ?: JSONArray()
        val matches = (0 until arr.length()).mapNotNull { i ->
            val item = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = (item.optString("channelName").takeIf { it.isNotBlank() }
                ?: item.optString("author").takeIf { it.isNotBlank() }
                ?: item.optString("title")).trim()
            val country = (item.optString("countryCode").takeIf { it.isNotBlank() }
                ?: item.optString("country")).uppercase()
            val id = item.optString("channelId").takeIf { it.isNotBlank() } ?: item.optString("authorId")
            if (name.startsWith("הרב") && country == "IL" && id.isNotBlank()) {
                Rabbi(name, id, "https://www.youtube.com/channel/$id", "IL")
            } else null
        }.distinctBy { it.channelId }
        matches to if (matches.isEmpty()) "ה־Worker לא החזיר תוצאות עם שם מתאים וקוד מדינה IL מפורש. לא אושרו ערוצים."
        else "נמצאו ${matches.size} ערוצים שעברו את שני תנאי הסינון."
    } catch (e: Exception) {
        emptyList<Rabbi>() to "חיפוש Cloudflare נכשל: ${e.message ?: "בדוק את כתובת ה־Worker"}"
    }
}

private suspend fun searchIsraeliRabbiChannels(apiKey: String, query: String): Pair<List<Rabbi>, String> {
    if (apiKey.isBlank()) return emptyList<Rabbi>() to "חסר מפתח API."
    if (!query.trim().startsWith("הרב") || query.trim().length <= 3) {
        return emptyList<Rabbi>() to "החיפוש חסום: יש להתחיל את שם הרב במילים ״הרב״."
    }
    return try {
        val searchUrl = URL("https://www.googleapis.com/youtube/v3/search?part=snippet&type=channel&maxResults=25&q=" +
            java.net.URLEncoder.encode(query.trim(), "UTF-8") + "&key=" + java.net.URLEncoder.encode(apiKey, "UTF-8"))
        val searchJson = JSONObject(readApi(searchUrl))
        val ids = searchJson.optJSONArray("items") ?: JSONArray()
        val channelIds = (0 until ids.length()).mapNotNull { i ->
            ids.optJSONObject(i)?.optJSONObject("id")?.optString("channelId")?.takeIf { it.isNotBlank() }
        }.distinct()
        if (channelIds.isEmpty()) return emptyList<Rabbi>() to "לא נמצאו ערוצים שעומדים בתנאי החיפוש."
        val channelUrl = URL("https://www.googleapis.com/youtube/v3/channels?part=snippet&id=" +
            channelIds.joinToString(",") + "&key=" + java.net.URLEncoder.encode(apiKey, "UTF-8"))
        val channelJson = JSONObject(readApi(channelUrl))
        val items = channelJson.optJSONArray("items") ?: JSONArray()
        val matches = (0 until items.length()).mapNotNull { i ->
            val item = items.optJSONObject(i) ?: return@mapNotNull null
            val snippet = item.optJSONObject("snippet") ?: return@mapNotNull null
            val name = snippet.optString("title").trim()
            val country = snippet.optString("country")
            val id = item.optString("id")
            if (name.startsWith("הרב") && country == "IL" && id.isNotBlank()) {
                Rabbi(name, id, "https://www.youtube.com/channel/$id", country)
            } else null
        }
        matches to if (matches.isEmpty()) "לא נמצאו ערוצים עם שם שמתחיל ב״הרב״ ומדינת ערוץ IL. ערוצים ללא מדינה מוגדרת נדחים."
        else "נמצאו ${matches.size} ערוצים שעברו את שני תנאי הסינון."
    } catch (e: Exception) {
        emptyList<Rabbi>() to "החיפוש נכשל. בדוק את מפתח ה-API, חיבור האינטרנט והמכסה. פרטים: ${e.message ?: "שגיאה לא ידועה"}"
    }
}

private fun fetchApprovedRabbiVideos(workerUrl: String, channelIds: List<String>): List<RabbiVideo> {
    require(workerUrl.startsWith("https://")) { "כתובת Worker חייבת להתחיל ב-HTTPS." }
    val ids = channelIds.distinct().take(20)
    require(ids.isNotEmpty()) { "אין ערוצים מאושרים לטעינה." }
    val encodedIds = java.net.URLEncoder.encode(ids.joinToString(","), "UTF-8")
    val response = JSONObject(readApi(URL(workerUrl.trimEnd('/') + "/videos?channelIds=" + encodedIds)))
    if (!response.optBoolean("ok")) {
        throw IllegalStateException(response.optString("message").ifBlank { response.optString("error", "שירות הסרטונים לא זמין") })
    }
    val items = response.optJSONArray("items") ?: JSONArray()
    return (0 until items.length()).mapNotNull { index ->
        val item = items.optJSONObject(index) ?: return@mapNotNull null
        val id = item.optString("videoId")
        val channelId = item.optString("channelId")
        val duration = item.optInt("durationSeconds", -1)
        if (id.isBlank() || channelId !in ids || duration <= 0) null
        else RabbiVideo(id, item.optString("title", "שיעור"), item.optString("channelName", "רב מאושר"), duration, item.optString("thumbnailUrl"))
    }.distinctBy { it.id }
}

private fun readApi(url: URL): String {
    val connection = (url.openConnection() as HttpURLConnection)
    connection.connectTimeout = 15000
    connection.readTimeout = 15000
    connection.requestMethod = "GET"
    return try {
        val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
        val body = stream.bufferedReader().use { it.readText() }
        if (connection.responseCode !in 200..299) throw IllegalStateException("YouTube API: $body")
        body
    } finally {
        connection.disconnect()
    }
}

@Composable
private fun FavoritesScreen(rabbis: List<Rabbi>, onOpenVideo: (String) -> Unit) {
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("מועדפים", color = Cream, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        if (rabbis.isEmpty()) {
            EmptyState(Icons.Default.BookmarkBorder, "אין עדיין מועדפים", "אפשר יהיה לסמן רבנים כמועדפים לאחר הוספתם.", null, {})
        } else {
            rabbis.forEach { rabbi ->
                ListItem(
                    headlineContent = { Text(rabbi.name, color = Cream) },
                    supportingContent = { Text("רב מועדף", color = Muted) },
                    leadingContent = { Icon(Icons.Default.Person, null, tint = Gold) },
                    colors = ListItemDefaults.colors(containerColor = Panel)
                )
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    apiKey: String, onApiKey: (String) -> Unit,
    searchProvider: String, onSearchProvider: (String) -> Unit,
    monidKey: String, onMonidKey: (String) -> Unit,
    invidiousUrl: String, onInvidiousUrl: (String) -> Unit,
    cloudflareWorkerUrl: String, onCloudflareWorkerUrl: (String) -> Unit,
    videoQuality: String, onVideoQuality: (String) -> Unit,
    audioQuality: String, onAudioQuality: (String) -> Unit,
    playbackMode: String, onPlaybackMode: (String) -> Unit,
    rabbis: List<Rabbi>, onAddRabbi: () -> Unit, volumePercent: Int, onVolumeChange: (Int) -> Unit, onRemove: (Rabbi) -> Unit
) {
    var showKey by remember { mutableStateOf(false) }
    var workerStatus by remember { mutableStateOf("עדיין לא נבדק") }
    var workerChecking by remember { mutableStateOf(false) }
    val workerScope = rememberCoroutineScope()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text("הגדרות", color = Cream, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("התאמה אישית של קול הרב", color = Muted, fontSize = 13.sp)
        }
        item {
            SettingsSection("שירות חיפוש רבנים", "אפשר לבחור שירות אחד בכל פעם. תנאי הסינון נשארים קבועים.") {
                ChoiceRow(
                    listOf("חיפוש ציבורי ללא מפתח", "YouTube רשמי", "Monid", "Invidious", "Cloudflare"),
                    when (searchProvider) {
                        "public" -> "חיפוש ציבורי ללא מפתח"
                        "monid" -> "Monid"
                        "invidious" -> "Invidious"
                        "cloudflare" -> "Cloudflare"
                        else -> "YouTube רשמי"
                    },
                    { selected ->
                        onSearchProvider(when (selected) {
                            "חיפוש ציבורי ללא מפתח" -> "public"
                            "Monid" -> "monid"
                            "Invidious" -> "invidious"
                            "Cloudflare" -> "cloudflare"
                            else -> "youtube"
                        })
                    }
                )
                when (searchProvider) {
                    "public" -> {
                        OutlinedTextField(
                            value = invidiousUrl, onValueChange = onInvidiousUrl,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("כתובת שירות איתור ציבורי") },
                            singleLine = true
                        )
                        Text("לא נדרש מפתח או חשבון. השירות מאתר ערוצים ציבורית, ואז האפליקציה בודקת את מדינת הערוץ בדף הרשמי של YouTube. ערוץ ללא מדינה מפורשת יידחה.", color = Muted, fontSize = 11.sp)
                    }
                    "monid" -> {
                        OutlinedTextField(
                            value = monidKey, onValueChange = onMonidKey,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("מפתח Monid") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                        )
                        Text("מסלול חינמי: עד 50 קריאות בשעה ו־200 ביום. נדרש מפתח Monid.", color = Muted, fontSize = 11.sp)
                    }
                    "invidious" -> {
                        OutlinedTextField(
                            value = invidiousUrl, onValueChange = onInvidiousUrl,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("כתובת שרת Invidious") },
                            singleLine = true
                        )
                        Text("שרתים ציבוריים עשויים להיות לא זמינים. תוצאות ללא מדינה מאומתת לא יאושרו.", color = Muted, fontSize = 11.sp)
                    }
                    "cloudflare" -> {
                        OutlinedTextField(
                            value = cloudflareWorkerUrl, onValueChange = onCloudflareWorkerUrl,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("כתובת ה־Worker שלך") },
                            singleLine = true
                        )
                        Text("נדרש לפרוס את השרת ולהזין את כתובתו. מפתח YouTube נשמר כ־Secret ב־Cloudflare ולא באפליקציה.", color = Muted, fontSize = 11.sp)
                        Button(
                            onClick = {
                                workerChecking = true
                                workerStatus = "בודק חיבור לשרת..."
                                workerScope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val base = cloudflareWorkerUrl.trim().trimEnd('/')
                                            require(base.startsWith("https://")) { "יש להזין כתובת HTTPS מלאה של Worker." }
                                            val health = JSONObject(readApi(URL("$base/health")))
                                            if (!health.optBoolean("ok")) throw IllegalStateException(health.optString("error", "השרת לא תקין"))
                                            health.optBoolean("apiKeyConfigured")
                                        }
                                    }
                                    workerStatus = result.fold(
                                        onSuccess = { configured ->
                                            if (configured) "השרת פעיל ומפתח YouTube מוגדר." else "השרת פעיל, אבל חסר בו Secret בשם YOUTUBE_API_KEY."
                                        },
                                        onFailure = { "בדיקת השרת נכשלה: ${it.message ?: "שגיאה לא ידועה"}" }
                                    )
                                    workerChecking = false
                                }
                            },
                            enabled = cloudflareWorkerUrl.startsWith("https://") && !workerChecking,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
                        ) {
                            Text(if (workerChecking) "בודק..." else "בדיקת חיבור לשרת")
                        }
                        Text(workerStatus, color = if (workerStatus.contains("פעיל") && workerStatus.contains("מפתח")) Gold else Muted, fontSize = 11.sp)
                    }
                    else -> {
                        Text("מצב בדיקה ישיר: מזינים כאן את מפתח YouTube Data API v3 והשירות פועל מתוך האפליקציה. המפתח נשמר במכשיר בלבד באופן זמני; בהמשך נעביר אותו לשרת מאובטח.", color = Muted, fontSize = 11.sp)
                        OutlinedTextField(
                            value = apiKey, onValueChange = onApiKey, modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("מפתח YouTube Data API v3") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                        )
                    }
                }
                Text("אישור רבנים מחייב תמיד שם שמתחיל ב״הרב״ וגם קוד מדינה IL מפורש. שירות שלא מספק את שני הנתונים לא יוכל להוסיף ערוץ.", color = Gold, fontSize = 11.sp)
            }
        }
        item {
            SettingsSection("איכות הפעלה", "ברירת מחדל: אוטומטית · ניתן לשנות בכל עת") {
                ChoiceRow(listOf("אוטומטית", "רגילה", "גבוהה"), videoQuality, onVideoQuality)
                Divider(color = Panel2)
                Text("איכות שמע", color = Cream, fontWeight = FontWeight.Medium)
                ChoiceRow(listOf("אוטומטית", "רגילה", "גבוהה"), audioQuality, onAudioQuality)
                Divider(color = Panel2)
                Text("הפעלת הרצאות", color = Cream, fontWeight = FontWeight.Medium)
                ChoiceRow(listOf("וידאו", "אודיו", "בחירה בכל סרטון"), playbackMode, onPlaybackMode)
                Text("באפשרות אוטומטית הנגן מתאים את האיכות לחיבור ולמכשיר. בחירה ידנית תישמר כהעדפה, אך הנגן עשוי להגביל אותה.", color = Muted, fontSize = 11.sp)
            }
        }
        item {
            SettingsSection("עוצמת שמע", "בחירה בין 0% ל־200% בקפיצות של 25%") {
                Text("$volumePercent%", color = Gold, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Slider(value = volumePercent.toFloat(), onValueChange = { onVolumeChange((it / 25f).toInt() * 25) }, valueRange = 0f..200f, steps = 7)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("0%", color = Muted, fontSize = 10.sp)
                    Text("100% רגיל", color = Muted, fontSize = 10.sp)
                    Text("200%", color = Muted, fontSize = 10.sp)
                }
                Text("הנגן המוטמע של YouTube מוגבל לעוצמה של עד 100%; מדרגות מעל 100% יישמרו כהעדפה אך לא יוכלו להגביר את הנגן הזה.", color = Muted, fontSize = 11.sp)
            }
        }
        item {
            SettingsSection("ניהול רבנים וערוצים", "${rabbis.size} ערוצים מאושרים") {
                Button(onClick = onAddRabbi, colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink), modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.PersonAdd, null)
                    Spacer(Modifier.width(8.dp))
                    Text("חיפוש והוספת רב")
                }
                if (rabbis.isEmpty()) Text("עדיין אין רבנים ברשימה.", color = Muted)
                rabbis.forEach { rabbi ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(rabbi.name, color = Cream, modifier = Modifier.weight(1f))
                        TextButton(onClick = { onRemove(rabbi) }) { Text("הסר", color = Color(0xFFE58D83)) }
                    }
                }
            }
        }
        item {
            SettingsSection("עדכוני אפליקציה", "בדיקה אוטומטית מול מאגר GitHub הרשמי") {
                var updateStatus by remember { mutableStateOf("בודק את הגרסה האחרונה במאגר...") }
                var releaseUrl by remember { mutableStateOf("https://github.com/a0556750456-eng/kol-hatorah-android/releases") }
                var checking by remember { mutableStateOf(false) }
                val updateContext = LocalContext.current
                val scope = rememberCoroutineScope()
                fun checkForUpdates() {
                    checking = true
                    updateStatus = "בודק עדכונים..."
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                val json = JSONArray(readApi(URL("https://api.github.com/repos/a0556750456-eng/kol-hatorah-android/releases")))
                                val release = (0 until json.length())
                                    .mapNotNull { json.optJSONObject(it) }
                                    .firstOrNull { !it.optBoolean("draft") && !it.optBoolean("prerelease") }
                                if (release == null) null
                                else Pair(release.optString("tag_name"), release.optString("html_url"))
                            }
                        }
                        result.onSuccess { release ->
                            if (release == null) {
                                updateStatus = "אין עדיין גרסה שפורסמה ב-GitHub. החיבור למאגר תקין."
                            } else {
                                if (release.second.isNotBlank()) releaseUrl = release.second
                                updateStatus = "הגרסה האחרונה במאגר: ${release.first} · הגרסה המותקנת: ${BuildConfig.VERSION_NAME}"
                            }
                        }.onFailure { error ->
                            updateStatus = when (error) {
                                is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException ->
                                    "אין חיבור לרשת כרגע. בדוק Wi‑Fi או נתונים סלולריים ונסה שוב."
                                else -> "בדיקת העדכונים נכשלה מול GitHub. נסה שוב מאוחר יותר."
                            }
                        }
                        checking = false
                    }
                }
                LaunchedEffect(Unit) { checkForUpdates() }
                Text(updateStatus, color = Muted, fontSize = 12.sp)
                Button(onClick = { checkForUpdates() }, enabled = !checking, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)) {
                    Text(if (checking) "בודק..." else "בדוק עדכון עכשיו")
                }
                OutlinedButton(onClick = { openYouTube(updateContext, releaseUrl) }, modifier = Modifier.fillMaxWidth()) {
                    Text("פתיחת גרסאות המאגר")
                }
                Text("הבדיקה מתבצעת אוטומטית בכניסה להגדרות. התקנת APK מחייבת אישור משתמש, והעדכון יפעל רק אם קובץ ההתקנה פורסם וחתום באותו מפתח של האפליקציה המותקנת.", color = Muted, fontSize = 11.sp)
            }
        }
        item {
            Text("קול הרב · גרסה ${BuildConfig.VERSION_NAME}", color = Muted, fontSize = 11.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun SettingsSection(title: String, subtitle: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Cream, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(subtitle, color = Gold, fontSize = 12.sp)
        }
        content()
    }
}

@Composable
private fun ChoiceRow(options: List<String>, selected: String, onSelected: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { option ->
            FilterChip(
                selected = selected == option,
                onClick = { onSelected(option) },
                label = { Text(option, fontSize = 11.sp) },
                modifier = Modifier.weight(1f),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Gold, selectedLabelColor = Ink,
                    labelColor = Muted
                )
            )
        }
    }
}

@Composable
private fun EmptyState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String, body: String, button: String?, onClick: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel).padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Icon(icon, null, tint = Gold, modifier = Modifier.size(34.dp))
        Text(title, color = Cream, fontWeight = FontWeight.Bold, fontSize = 17.sp, textAlign = TextAlign.Center)
        Text(body, color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
        if (button != null) {
            Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)) {
                Text(button)
            }
        }
    }
}

private fun openYouTube(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}


private fun loadRabbis(prefs: android.content.SharedPreferences): List<Rabbi> {
    val json = prefs.getString("approved_rabbis", "[]") ?: "[]"
    return runCatching {
        val array = JSONArray(json)
        (0 until array.length()).map { i ->
            val item = array.getJSONObject(i)
            Rabbi(item.optString("name"), item.optString("channelId"), item.optString("channelUrl"), item.optString("countryCode")).takeIf { it.name.startsWith("הרב") && it.countryCode == "IL" }
        }
    }.getOrDefault(emptyList()).filter { it != null }.map { it!! }
}

private fun saveRabbis(prefs: android.content.SharedPreferences, rabbis: List<Rabbi>) {
    val array = JSONArray()
    rabbis.forEach { rabbi ->
        array.put(JSONObject().put("name", rabbi.name).put("channelId", rabbi.channelId).put("channelUrl", rabbi.channelUrl).put("countryCode", rabbi.countryCode))
    }
    prefs.edit().putString("approved_rabbis", array.toString()).apply()
}
