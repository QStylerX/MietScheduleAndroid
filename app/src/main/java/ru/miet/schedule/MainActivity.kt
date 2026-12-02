package ru.miet.schedule

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.os.Bundle
import android.widget.RemoteViews
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment as ComposeAlignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.*
import androidx.glance.appwidget.*
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.lazy.LazyColumn as GlanceLazyColumn
import androidx.glance.appwidget.lazy.items as glanceItems
import androidx.glance.layout.*
import androidx.glance.text.Text as GlanceText
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import java.time.*
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

data class Lesson(val day:Int,val week:Int,val code:Int,val from:String,val to:String,val title:String,val kind:String,val teacher:String,val room:String)

object Store {
    private const val PREF="miet"
    fun prefs(c:Context)=c.getSharedPreferences(PREF,Context.MODE_PRIVATE)
    fun group(c:Context)=prefs(c).getString("group","ИВТ-42") ?: "ИВТ-42"
    fun theme(c:Context)=WidgetTheme.fromId(prefs(c).getString("widgetTheme", "classic") ?: "classic")
    fun showFinishedMeme(c:Context)=prefs(c).getBoolean("showFinishedMeme",false)
    fun widgetDayOffset(c:Context)=prefs(c).getInt("widgetDayOffset",0).coerceIn(-7,7)
    fun anchor(c:Context)=prefs(c).getString("anchor","") ?: ""
    fun effectiveAnchor(c:Context)=anchor(c).ifBlank { prefs(c).getString("autoAnchor", "") ?: "" }
    fun lessons(c:Context):List<Lesson> = runCatching {
        val a=org.json.JSONArray(prefs(c).getString("lessons","[]")); (0 until a.length()).map { i -> val o=a.getJSONObject(i); Lesson(o.getInt("day"),o.getInt("week"),o.getInt("code"),o.getString("from"),o.getString("to"),o.getString("title"),o.getString("kind"),o.getString("teacher"),o.getString("room")) }
    }.getOrDefault(emptyList())
    fun save(c:Context, group:String, raw:String) {
        val root=JSONObject(raw); val times=root.optJSONArray("Times") ?: org.json.JSONArray(); val byCode=mutableMapOf<Int,Pair<String,String>>()
        for(i in 0 until times.length()){ val t=times.getJSONObject(i); byCode[t.optInt("Code")]=hm(t.optString("TimeFrom")) to hm(t.optString("TimeTo")) }
        val data=root.optJSONArray("Data") ?: org.json.JSONArray(); val out=org.json.JSONArray()
        for(i in 0 until data.length()) { val x=data.getJSONObject(i); val cl=x.optJSONObject("Class") ?: JSONObject(); val tm=x.optJSONObject("Time") ?: JSONObject(); val code=tm.optInt("Code"); val slot=byCode[code] ?: ("" to ""); val full=cl.optString("Name"); val kind=Regex("\\[([^]]+)]\\s*$").find(full)?.groupValues?.get(1) ?: ""; val title=full.replace(Regex("\\s*\\[[^]]+]\\s*$"),"").ifBlank { "Занятие" }
            out.put(JSONObject().put("day",x.optInt("Day")).put("week",x.optInt("DayNumber")).put("code",code).put("from",hm(tm.optString("TimeFrom")).ifBlank{slot.first}).put("to",hm(tm.optString("TimeTo")).ifBlank{slot.second}).put("title",title).put("kind",kind).put("teacher",cl.optString("Teacher")).put("room",x.optJSONObject("Room")?.optString("Name") ?: ""))
        }
        prefs(c).edit().putString("group",group).putString("lessons",out.toString()).putString("semester",root.optString("Semestr")).putLong("saved",System.currentTimeMillis()).apply()
    }
    private fun hm(s:String)=Regex("T(\\d{2}:\\d{2})").find(s)?.groupValues?.get(1) ?: ""
}

data class WidgetTheme(
    val id:String, val title:String, val shortTitle:String,
    val background:Int, val hero:Int, val chip:Int,
    val accent:Long, val accentSoft:Long, val text:Long, val muted:Long,
    val rowColors:List<Long>
) {
    companion object {
        fun fromId(id:String)=when(id) {
            "persona5" -> WidgetTheme("persona5","Persona 5","Persona 5",R.drawable.widget_persona5_miet,R.drawable.widget_hero_background_persona5,R.drawable.widget_chip_background_persona5,0xFF101010,0xFFFFF4F4,0xFFFFFBFB,0xFFE5E5E5,listOf(0xFFFFD400,0xFF35D9FF,0xFFE44DFF,0xFFFFFBFB,0xFFFFD400))
            "persona3" -> WidgetTheme("persona3","Persona 3 Reload","P3 Reload",R.drawable.widget_background_p3,R.drawable.widget_hero_background_p3,R.drawable.widget_chip_background_p3,0xFF22D9F2,0xFFF0FCFF,0xFFFFFFFF,0xFFD5E7FF,listOf(0xFF27E1FF,0xFFFFFFFF,0xFFFF58CF,0xFF78A8FF,0xFF22D9F2))
            "metaphor" -> WidgetTheme("metaphor","Metaphor: ReFantazio","Metaphor",R.drawable.widget_background_metaphor,R.drawable.widget_hero_background_metaphor,R.drawable.widget_chip_background_metaphor,0xFFE94B43,0xFFF2E5C4,0xFFFFF4D8,0xFFD4C7A3,listOf(0xFFE94B43,0xFFE9C76B,0xFF8CC9BF,0xFFF2E5C4,0xFFE94B43))
            "mono" -> WidgetTheme("mono","Чёрно-белая","Ч/Б",R.drawable.widget_background_mono,R.drawable.widget_hero_background_mono,R.drawable.widget_chip_background_mono,0xFFFFFFFF,0xFFFFFFFF,0xFFFFFFFF,0xFFFFFFFF,listOf(0xFFFFFFFF,0xFFFFFFFF))
            "winter" -> WidgetTheme("winter","Зима","Зима",R.drawable.widget_background_winter,R.drawable.widget_hero_background_winter,R.drawable.widget_chip_background_winter,0xFFBCEBFF,0xFFFFFFFF,0xFFF5FCFF,0xFFD2E7F2,listOf(0xFFBCEBFF,0xFFFFFFFF,0xFF8DD8FF,0xFFFFFFFF))
            "gta6" -> WidgetTheme("gta6","GTA VI","GTA VI",R.drawable.widget_background_gta6,R.drawable.widget_hero_background_gta6,R.drawable.widget_chip_background_gta6,0xFFFF8AB8,0xFFFFE8ED,0xFFFFF8F6,0xFFFFD0C4,listOf(0xFFFF8AB8,0xFFFFE8ED,0xFFFFC56F,0xFFFF9673,0xFFF5D0FF))
            else -> WidgetTheme("classic","Фиолетовая","Фиолетовая",R.drawable.widget_background,R.drawable.widget_hero_background,R.drawable.widget_chip_background,0xFFC1AAFF,0xFFD8C9FF,0xFFF6F3FF,0xFFA9A5BA,listOf(0xFFFFC66D,0xFF8DAAFF,0xFFC19AFF,0xFF68D9B3,0xFFFF8FAB))
        }
    }
}

object ScheduleNet {
    private fun syncAutoAnchor(c: Context, semester: String) {
        val p = Store.prefs(c)
        if (Store.anchor(c).isNotBlank() || p.getString("autoSemester", "") == semester) return
        runCatching {
            val conn = URL("https://orioks.ru/schedule/api/meta").openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val weekStart = json.optString("week_start")
                LocalDate.parse(weekStart)
                p.edit().putString("autoAnchor", weekStart).putString("autoSemester", semester).apply()
            } finally {
                conn.disconnect()
            }
        }
    }

    fun refresh(c:Context, force:Boolean=false):String {
        val p=Store.prefs(c); val old=p.getLong("saved",0)
        if(!force && old>0 && System.currentTimeMillis()-old < TimeUnit.DAYS.toMillis(7)) return "Расписание уже обновлено недавно"
        val g=Store.group(c); val conn=URL("https://miet.ru/schedule/data").openConnection() as HttpURLConnection
        try { conn.requestMethod="POST"; conn.connectTimeout=15000; conn.readTimeout=20000; conn.doOutput=true; conn.setRequestProperty("Content-Type","application/x-www-form-urlencoded; charset=UTF-8"); conn.setRequestProperty("User-Agent","Mozilla/5.0 MIET-Android-Widget"); conn.outputStream.use { it.write(("group="+URLEncoder.encode(g,"UTF-8")).toByteArray()) }
            var body=conn.inputStream.bufferedReader().use{it.readText()}
            if(!body.trimStart().startsWith("{") && !body.trimStart().startsWith("[")) { val cookie=Regex("cookie\\s*=\\s*[\"']([^\"';]+)",RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1); if(cookie!=null){conn.disconnect(); val retry=URL("https://miet.ru/schedule/data").openConnection() as HttpURLConnection; retry.requestMethod="POST"; retry.connectTimeout=15000; retry.readTimeout=20000; retry.doOutput=true; retry.setRequestProperty("Content-Type","application/x-www-form-urlencoded; charset=UTF-8"); retry.setRequestProperty("Cookie",cookie); retry.outputStream.use{it.write(("group="+URLEncoder.encode(g,"UTF-8")).toByteArray())}; body=retry.inputStream.bufferedReader().use{it.readText()}; retry.disconnect() } }
            Store.save(c,g,body)
            syncAutoAnchor(c, JSONObject(body).optString("Semestr"))
            WidgetRefresh.update(c)
            return "Расписание обновлено"
        } finally { conn.disconnect() }
    }
}

class RefreshWorker(c:Context,p:WorkerParameters):Worker(c,p) { override fun doWork():Result=runCatching{ScheduleNet.refresh(applicationContext);Result.success()}.getOrElse{Result.retry()} }
fun scheduleWeekly(c:Context) { val constraints=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(); val req=PeriodicWorkRequestBuilder<RefreshWorker>(7,TimeUnit.DAYS).setConstraints(constraints).build(); WorkManager.getInstance(c).enqueueUniquePeriodicWork("miet-weekly",ExistingPeriodicWorkPolicy.KEEP,req) }
fun saveSettings(c:Context,group:String,anchor:String){ val p=Store.prefs(c); val changed=group.trim()!=Store.group(c); p.edit().putString("group",group.trim()).putString("anchor",anchor.trim()).apply(); if(changed) p.edit().putString("lessons","[]").putLong("saved",0).apply() }
fun cycleWeek(c:Context,date:LocalDate):Int { val a=runCatching{LocalDate.parse(Store.effectiveAnchor(c))}.getOrNull() ?: run { val today=LocalDate.now(ZoneId.of("Europe/Moscow")); val year=if(today.monthValue>=8) today.year else today.year-1; LocalDate.of(year,9,1).with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }; val d=ChronoUnit.WEEKS.between(a.with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)),date.with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))); return ((d%4+4)%4).toInt() }
fun lessonsForDate(c:Context, day:LocalDate):List<Lesson> = Store.lessons(c).filter{it.day==day.dayOfWeek.value && it.week==cycleWeek(c,day)}.sortedBy{it.from}
fun scheduleBoundaryRefresh(c:Context) {
    val zone = ZoneId.of("Europe/Moscow")
    val now = LocalDateTime.now(zone)
    val today = now.toLocalDate()
    val localTime = now.toLocalTime()
    val boundaries = lessonsForDate(c, today).flatMap { listOf(it.from, it.to) }
        .mapNotNull { runCatching { LocalDateTime.of(today, LocalTime.parse(it)) }.getOrNull() }
        .filter { it.isAfter(now) }
    val next = boundaries.minOrNull() ?: today.plusDays(1).atStartOfDay().plusMinutes(1)
    val delay = java.time.Duration.between(now, next).toMillis().coerceAtLeast(60_000L)
    val request = OneTimeWorkRequestBuilder<WidgetBoundaryWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS).build()
    WorkManager.getInstance(c).enqueueUniqueWork("miet-widget-boundary", ExistingWorkPolicy.REPLACE, request)
}
class WidgetBoundaryWorker(c:Context,p:WorkerParameters):Worker(c,p) {
    override fun doWork():Result = runCatching { WidgetRefresh.update(applicationContext); Result.success() }.getOrElse { Result.retry() }
}
fun currentStatus(c:Context, day:LocalDate=LocalDate.now(ZoneId.of("Europe/Moscow"))):Pair<String,List<Lesson>> { val ls=lessonsForDate(c,day); val now=LocalTime.now(ZoneId.of("Europe/Moscow")); val active=ls.firstOrNull{now>=LocalTime.parse(it.from) && now<LocalTime.parse(it.to)}; val next=ls.firstOrNull{now<LocalTime.parse(it.from)}; val text=when { active!=null -> "Сейчас · ${active.title} до ${active.to}"; next!=null -> "Перерыв · следующая ${next.from} · ${next.title}"; ls.isEmpty()->"Сегодня занятий нет"; else->"На сегодня пары закончились" }; return text to ls }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Store.prefs(this)
        val firstStyleUpdate = !prefs.getBoolean("stylePackApplied", false)
        if (firstStyleUpdate) prefs.edit().putString("widgetTheme", "persona5").putBoolean("stylePackApplied", true).apply()
        scheduleWeekly(this)
        setContent {
            var widgetThemeId by remember { mutableStateOf(Store.theme(this).id) }
            var showFinishedMeme by remember { mutableStateOf(Store.showFinishedMeme(this)) }
            val widgetTheme = WidgetTheme.fromId(widgetThemeId)
            val palette = darkColorScheme(
                primary = if (widgetTheme.id == "persona5") Color(0xFFE21D34) else Color(widgetTheme.accent),
                secondary = Color(widgetTheme.accentSoft),
                background = when(widgetTheme.id) { "persona5" -> Color(0xFF101012); "gta6" -> Color(0xFF10131D); else -> Color(0xFF10111C) },
                surface = when(widgetTheme.id) { "persona5" -> Color(0xFF211416); "gta6" -> Color(0xFF1A1722); else -> Color(0xFF1A1B2A) },
                onBackground = Color(0xFFF4F2FF),
                onSurface = Color(0xFFF4F2FF)
            )
            MaterialTheme(colorScheme = palette) {
                var group by remember { mutableStateOf(Store.group(this)) }
                var anchor by remember { mutableStateOf(Store.anchor(this)) }
                var message by remember { mutableStateOf("Расписание сохранено на телефоне") }
                var revision by remember { mutableIntStateOf(0) }
                val (status, today) = remember(revision) { currentStatus(this@MainActivity) }
                val cycleNames = listOf("Ч1", "З1", "Ч2", "З2")
                val cycle = cycleNames[cycleWeek(this@MainActivity, LocalDate.now(ZoneId.of("Europe/Moscow")))]

                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 22.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = ComposeAlignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("РАСПИСАНИЕ", style = MaterialTheme.typography.labelMedium, color = Color(0xFFA8A4C0))
                                Text("МИЭТ", style = MaterialTheme.typography.headlineMedium)
                            }
                            Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF30294A)) {
                                Text(cycle, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), color = Color(0xFFC9B9FF), style = MaterialTheme.typography.titleMedium)
                            }
                        }

                        Card(
                            Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(24.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF26233D))
                        ) {
                            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                Text("СЕЙЧАС", style = MaterialTheme.typography.labelLarge, color = Color(0xFFC0A9FF))
                                Text(status, style = MaterialTheme.typography.titleLarge, lineHeight = 27.sp)
                                Text("${today.size} занятий сегодня", color = Color(0xFFB4B1C8), style = MaterialTheme.typography.bodyMedium)
                            }
                        }

                        Row(verticalAlignment = ComposeAlignment.CenterVertically) {
                            Text("Сегодня", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                            Text(cycle, color = Color(0xFFBCA8FF), style = MaterialTheme.typography.labelLarge)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (today.isEmpty()) {
                                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1B2A))) {
                                    Text("Сегодня занятий нет", Modifier.padding(16.dp), color = Color(0xFFB4B1C8))
                                }
                            }
                            today.forEach { lesson ->
                                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1B2A))) {
                                    Row(Modifier.padding(13.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = ComposeAlignment.CenterVertically) {
                                        Column(horizontalAlignment = ComposeAlignment.End) {
                                            Text(lesson.from, color = Color(0xFFCEC3FF), style = MaterialTheme.typography.labelLarge)
                                            Text(lesson.to, color = Color(0xFF9693A9), style = MaterialTheme.typography.labelSmall)
                                        }
                                        Box(Modifier.width(3.dp).height(42.dp).background(Color(0xFF8872E8), RoundedCornerShape(4.dp)))
                                        Column(Modifier.weight(1f)) {
                                            Text("${lesson.code} пара${if (lesson.kind.isNotBlank()) " · ${lesson.kind}" else ""}", color = Color(0xFFA8A4C0), style = MaterialTheme.typography.labelSmall)
                                            Text(lesson.title, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                                            val details = listOf(lesson.teacher, lesson.room).filter { it.isNotBlank() }.joinToString(" · ")
                                            if (details.isNotBlank()) Text(details, color = Color(0xFF9693A9), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }

                        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1B2A))) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Настройки", style = MaterialTheme.typography.titleMedium)
                                OutlinedTextField(group, { group = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Учебная группа") }, singleLine = true)
                                OutlinedTextField(anchor, { anchor = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Понедельник недели Ч1 · необязательно") }, placeholder = { Text("ГГГГ-ММ-ДД") }, singleLine = true)
                                Text("Тема виджета", style = MaterialTheme.typography.labelLarge)
                                listOf("classic", "persona5", "persona3", "metaphor", "mono", "winter", "gta6").map { WidgetTheme.fromId(it) }.chunked(3).forEach { rowOptions ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                        rowOptions.forEach { option ->
                                            FilterChip(
                                                selected = widgetThemeId == option.id,
                                                onClick = {
                                                    widgetThemeId = option.id
                                                    Store.prefs(this@MainActivity).edit().putString("widgetTheme", option.id).apply()
                                                    message = "Оформление виджета изменено"
                                                    lifecycleScope.launch { WidgetRefresh.update(this@MainActivity) }
                                                },
                                                label = { Text(option.shortTitle, fontSize = 9.sp, maxLines = 1) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        repeat(3 - rowOptions.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                                Row(verticalAlignment = ComposeAlignment.CenterVertically) {
                                    Checkbox(checked = showFinishedMeme, onCheckedChange = {
                                        showFinishedMeme = it
                                        Store.prefs(this@MainActivity).edit().putBoolean("showFinishedMeme", it).apply()
                                        lifecycleScope.launch { WidgetRefresh.update(this@MainActivity) }
                                    })
                                    Text("Картинка после занятий")
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { saveSettings(this@MainActivity, group, anchor); message = "Настройки сохранены"; revision++ }) { Text("Сохранить") }
                                    OutlinedButton(onClick = {
                                        message = "Обновляю расписание…"
                                        lifecycleScope.launch {
                                            message = withContext(Dispatchers.IO) {
                                                runCatching { ScheduleNet.refresh(this@MainActivity, true) }.getOrElse { "Не удалось обновить. Проверь интернет." }
                                            }
                                            revision++
                                        }
                                    }) { Text("↻ Обновить") }
                                }
                                Text(message, color = Color(0xFFAAA7BC), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        if (firstStyleUpdate) lifecycleScope.launch { WidgetRefresh.update(this@MainActivity) }
    }
}

class ScheduleGlance : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val theme = Store.theme(context)
        val today = LocalDate.now(ZoneId.of("Europe/Moscow"))
        val selectedDate = today.plusDays(Store.widgetDayOffset(context).toLong())
        val now = LocalTime.now(ZoneId.of("Europe/Moscow"))
        val allLessons = lessonsForDate(context, selectedDate)
        val ls = allLessons
        scheduleBoundaryRefresh(context)
        val active = if (selectedDate == today) ls.firstOrNull { now >= LocalTime.parse(it.from) && now < LocalTime.parse(it.to) } else null
        val next = if (selectedDate.isBefore(today)) null else ls.firstOrNull { selectedDate.isAfter(today) || now < LocalTime.parse(it.from) }
        val focus = active ?: next ?: if (selectedDate.isBefore(today)) ls.lastOrNull() else null
        val previousLesson = if (selectedDate == today && next != null) ls.lastOrNull { LocalTime.parse(it.to) <= now } else null
        val isBreak = active == null && next != null && previousLesson != null
        val stateLabel = when {
            active != null -> "СЕЙЧАС"
            isBreak -> "ПЕРЕРЫВ"
            next != null -> "ДАЛЬШЕ"
            ls.isNotEmpty() -> "ЗАВЕРШЕНО"
            selectedDate == today -> "СЕГОДНЯ"
            else -> "НЕТ ПАР"
        }
        val cycle = listOf("Ч1", "З1", "Ч2", "З2")[cycleWeek(context, selectedDate)]
        val dayName = when {
            selectedDate == today -> "Сегодня"
            selectedDate == today.plusDays(1) -> "Завтра"
            selectedDate == today.minusDays(1) -> "Вчера"
            else -> selectedDate.format(java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM", java.util.Locale("ru")))
        }.replaceFirstChar { it.uppercase(java.util.Locale("ru")) }
        val progress = if (active != null) {
            val start = LocalTime.parse(active.from).toSecondOfDay()
            val end = LocalTime.parse(active.to).toSecondOfDay()
            ((now.toSecondOfDay() - start).toFloat() / (end - start).coerceAtLeast(1)).coerceIn(0f, 1f)
        } else if (next != null && previousLesson != null) {
            val start = LocalTime.parse(previousLesson.to).toSecondOfDay()
            val end = LocalTime.parse(next.from).toSecondOfDay()
            ((now.toSecondOfDay() - start).toFloat() / (end - start).coerceAtLeast(1)).coerceIn(0f, 1f)
        } else 0f
        val millisLeft = focus?.let {
            val target = LocalTime.parse(if (active != null) it.to else it.from)
            if (selectedDate == today) java.time.Duration.between(now, target).toMillis().coerceAtLeast(0) else null
        }
        val countdownViews = focus?.takeIf { millisLeft != null }?.let {
            RemoteViews(context.packageName, R.layout.widget_countdown).apply {
                val format = if (active != null) "осталось %s" else "%s"
                setChronometer(R.id.widget_countdown, SystemClock.elapsedRealtime() + (millisLeft ?: 0L), format, true)
                setChronometerCountDown(R.id.widget_countdown, true)
                setTextColor(R.id.widget_countdown, android.graphics.Color.parseColor("#" + java.lang.Long.toHexString(theme.muted).takeLast(6)))
                setTextViewTextSize(R.id.widget_countdown, android.util.TypedValue.COMPLEX_UNIT_SP, if (active == null) 21f else 10f)
            }
        }
        val finishedMeme = if (Store.showFinishedMeme(context)) RemoteViews(context.packageName, R.layout.widget_finished_image).apply {
            setImageViewResource(R.id.widget_finished_image, R.drawable.widget_finished_meme_cutout)
        } else null
        provideContent {
            Row(
                GlanceModifier.fillMaxSize()
                    .background(ImageProvider(theme.background))
                    .clickable(actionStartActivity(Intent(context, MainActivity::class.java)))
                    .padding(8.dp),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                    Column(
                    GlanceModifier.defaultWeight().fillMaxHeight()
                        .then(if (theme.id in listOf("persona5", "persona3", "metaphor")) GlanceModifier else GlanceModifier.background(ImageProvider(theme.hero)))
                        .padding(11.dp),
                    horizontalAlignment = Alignment.Horizontal.Start
                ) {
                    Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
                        GlanceText("${if (isBreak) "☕" else "●"} $stateLabel", style = TextStyle(color = ColorProvider(Color(theme.accent)), fontSize = 10.sp, fontWeight = androidx.glance.text.FontWeight.Bold))
                        Spacer(GlanceModifier.width(6.dp))
                        if (focus != null) GlanceText("${focus.code} пара", GlanceModifier.background(ImageProvider(theme.chip)).padding(horizontal = 6.dp, vertical = 2.dp), style = TextStyle(color = ColorProvider(Color(theme.accentSoft)), fontSize = 10.sp, fontWeight = androidx.glance.text.FontWeight.Bold))
                    }
                    Spacer(GlanceModifier.height(if (next != null && active == null) 1.dp else 6.dp))
                    if (next != null && active == null && countdownViews != null) {
                        AndroidRemoteViews(countdownViews, GlanceModifier.fillMaxWidth())
                        GlanceText("до начала · в ${next.from}", style = TextStyle(color = ColorProvider(Color(theme.muted)), fontSize = 9.sp))
                        Spacer(GlanceModifier.height(3.dp))
                        LinearProgressIndicator(progress, GlanceModifier.fillMaxWidth().height(4.dp), ColorProvider(Color(theme.accent)), ColorProvider(if (theme.id == "mono") Color.White else Color(0xFF47415C)))
                    }
                    GlanceText(focus?.title ?: if (ls.isEmpty()) "Занятий нет" else "Пары на сегодня закончились", GlanceModifier.fillMaxWidth().then(if (theme.id == "persona5") GlanceModifier.background(ImageProvider(R.drawable.widget_persona5_title)).padding(horizontal = 8.dp, vertical = 3.dp) else GlanceModifier), maxLines = if (theme.id == "persona5" || theme.id == "persona3" || theme.id == "metaphor") 3 else if (next != null && active == null) 2 else 3, style = TextStyle(color = ColorProvider(Color(theme.text)), fontSize = when(theme.id) { "persona5" -> 12.sp; "persona3" -> 17.sp; "metaphor" -> 18.sp; else -> if (next != null && active == null) 12.sp else 14.sp }, fontWeight = androidx.glance.text.FontWeight.Bold, fontStyle = if (theme.id in listOf("persona5", "persona3", "metaphor")) androidx.glance.text.FontStyle.Italic else androidx.glance.text.FontStyle.Normal))
                    if (focus != null && (focus.kind.isNotBlank() || focus.room.isNotBlank())) {
                        val detail = listOf(focus.kind, focus.room.takeIf { it.isNotBlank() }?.let { "📍 $it" }).filterNotNull().filter(String::isNotBlank).joinToString(" · ")
                        GlanceText(detail, GlanceModifier.then(if (theme.id == "persona5") GlanceModifier.background(ImageProvider(R.drawable.widget_persona5_meta)) else GlanceModifier).padding(horizontal = 5.dp, vertical = 2.dp), maxLines = 1, style = TextStyle(color = ColorProvider(Color(theme.accentSoft)), fontSize = 9.sp, fontWeight = androidx.glance.text.FontWeight.Medium, fontStyle = if (theme.id == "persona5") androidx.glance.text.FontStyle.Italic else androidx.glance.text.FontStyle.Normal))
                    }
                    if (theme.id in listOf("persona5", "persona3", "metaphor") && active != null && focus != null) {
                        Spacer(GlanceModifier.height(3.dp))
                        val timePlate = when(theme.id) { "persona5" -> R.drawable.widget_persona5_timeplate; "persona3" -> R.drawable.widget_p3_timeplate; else -> R.drawable.widget_metaphor_timeplate }
                        GlanceText("${focus.from} – ${focus.to}", GlanceModifier.background(ImageProvider(timePlate)).padding(horizontal = 8.dp, vertical = 4.dp), style = TextStyle(color = ColorProvider(if(theme.id == "persona3") Color(0xFF06265D) else if(theme.id == "metaphor") Color(0xFF132D2A) else Color.Black), fontSize = 14.sp, fontWeight = androidx.glance.text.FontWeight.Bold, fontStyle = androidx.glance.text.FontStyle.Italic))
                        Spacer(GlanceModifier.height(3.dp))
                        LinearProgressIndicator(progress, GlanceModifier.fillMaxWidth().height(4.dp), ColorProvider(Color(theme.accent)), ColorProvider(Color.White))
                        if (countdownViews != null) AndroidRemoteViews(countdownViews, GlanceModifier.fillMaxWidth())
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    if (focus != null && theme.id != "persona5") {
                        if (active != null || next == null) {
                            GlanceText("${focus.from} – ${focus.to}", style = TextStyle(color = ColorProvider(Color(theme.text)), fontSize = 12.sp, fontWeight = androidx.glance.text.FontWeight.Bold))
                        }
                        if (active != null) {
                            Spacer(GlanceModifier.height(4.dp))
                            LinearProgressIndicator(progress, GlanceModifier.fillMaxWidth().height(4.dp), ColorProvider(Color(theme.accent)), ColorProvider(if (theme.id == "mono") Color.White else Color(0xFF47415C)))
                        }
                        if (active != null && countdownViews != null) AndroidRemoteViews(countdownViews, GlanceModifier.fillMaxWidth())
                    } else if (stateLabel == "ЗАВЕРШЕНО") {
                        if (finishedMeme != null) AndroidRemoteViews(finishedMeme, GlanceModifier.fillMaxWidth().height(48.dp))
                    } else if (focus == null) GlanceText("Расписание на сегодня", style = TextStyle(color = ColorProvider(Color(theme.muted)), fontSize = 10.sp))
                }

                Spacer(GlanceModifier.width(10.dp))
                Column(GlanceModifier.defaultWeight().fillMaxHeight().padding(vertical = 3.dp), horizontalAlignment = Alignment.Horizontal.Start) {
                    Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
                        GlanceText(dayName, GlanceModifier.defaultWeight(), maxLines = 1, style = TextStyle(color = ColorProvider(Color(theme.text)), fontSize = 11.sp, fontWeight = androidx.glance.text.FontWeight.Bold, fontStyle = androidx.glance.text.FontStyle.Italic))
                        Spacer(GlanceModifier.width(4.dp))
                        GlanceText(cycle, GlanceModifier.background(ImageProvider(theme.chip)).padding(horizontal = 5.dp, vertical = 2.dp), style = TextStyle(color = ColorProvider(Color(theme.accentSoft)), fontSize = 9.sp, fontWeight = androidx.glance.text.FontWeight.Bold))
                        Spacer(GlanceModifier.width(5.dp))
                        GlanceText("‹", GlanceModifier.background(ImageProvider(theme.chip)).clickable(actionSendBroadcast(Intent(context, WidgetRefreshReceiver::class.java).setAction("ru.miet.schedule.DAY_PREV"))).padding(horizontal = 8.dp, vertical = 5.dp), style = TextStyle(color = ColorProvider(Color(theme.text)), fontSize = 14.sp, fontWeight = androidx.glance.text.FontWeight.Bold))
                        Spacer(GlanceModifier.width(4.dp))
                        GlanceText("›", GlanceModifier.background(ImageProvider(theme.chip)).clickable(actionSendBroadcast(Intent(context, WidgetRefreshReceiver::class.java).setAction("ru.miet.schedule.DAY_NEXT"))).padding(horizontal = 8.dp, vertical = 5.dp), style = TextStyle(color = ColorProvider(Color(theme.text)), fontSize = 14.sp, fontWeight = androidx.glance.text.FontWeight.Bold))
                        Spacer(GlanceModifier.width(4.dp))
                        GlanceText("↻", GlanceModifier.background(ImageProvider(theme.chip)).clickable(actionSendBroadcast(Intent(context, WidgetRefreshReceiver::class.java))).padding(horizontal = 8.dp, vertical = 5.dp), style = TextStyle(color = ColorProvider(Color(theme.accentSoft)), fontSize = 13.sp, fontWeight = androidx.glance.text.FontWeight.Bold))
                    }
                    Spacer(GlanceModifier.height(5.dp))
                    if (ls.isEmpty()) {
                        GlanceText(if (selectedDate == today) "На сегодня пар нет" else "Пар нет", style = TextStyle(color = ColorProvider(Color(theme.muted)), fontSize = 10.sp))
                    } else {
                        Column(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Vertical.Top) {
                            ls.forEachIndexed { index, lesson ->
                                val isCurrent = lesson == active
                                val isPast = selectedDate == today && LocalTime.parse(lesson.to) <= now && !isCurrent
                                Row(
                                    GlanceModifier.fillMaxWidth()
                                        .then(when {
                                            theme.id == "persona5" -> GlanceModifier.background(ImageProvider(if (isCurrent) R.drawable.widget_persona5_row_current else R.drawable.widget_persona5_row))
                                            theme.id == "metaphor" -> GlanceModifier.background(ImageProvider(if (isCurrent) R.drawable.widget_metaphor_row_current else R.drawable.widget_metaphor_row))
                                            theme.id == "persona3" -> GlanceModifier.background(ImageProvider(if (isCurrent) R.drawable.widget_p3_row_current else R.drawable.widget_p3_row))
                                            isCurrent -> GlanceModifier.background(ImageProvider(theme.chip))
                                            else -> GlanceModifier
                                        })
                                        .padding(horizontal = 3.dp, vertical = 0.dp),
                                    verticalAlignment = Alignment.Vertical.CenterVertically
                                ) {
                                    val rowInk = if (theme.id == "metaphor" && !isCurrent && !isPast) Color(0xFF17312D) else Color(theme.text)
                                    val numberPlate = when (theme.id) {
                                        "persona3" -> if (isCurrent) R.drawable.widget_p3_number_current else R.drawable.widget_p3_number
                                        "metaphor" -> if (isCurrent) R.drawable.widget_metaphor_number_current else R.drawable.widget_metaphor_number
                                        else -> 0
                                    }
                                    GlanceText("${lesson.code}", GlanceModifier.width(26.dp).height(25.dp).then(if (numberPlate != 0) GlanceModifier.background(ImageProvider(numberPlate)) else GlanceModifier).padding(horizontal = 4.dp, vertical = 3.dp), style = TextStyle(color = ColorProvider(if (isPast) Color(theme.muted) else if (theme.id == "metaphor" && isCurrent) Color(0xFFFFE8BB) else if (theme.id == "metaphor" && !isCurrent) Color(0xFF8A2927) else if (theme.id == "persona3" && (isCurrent || numberPlate != 0)) Color(0xFF06265D) else Color(theme.rowColors[index % theme.rowColors.size])), fontSize = 10.sp, fontWeight = androidx.glance.text.FontWeight.Bold))
                                    Column(GlanceModifier.defaultWeight()) {
                                        GlanceText(lesson.title, maxLines = 1, style = TextStyle(color = ColorProvider(if (isPast) Color(theme.muted) else rowInk), fontSize = if(theme.id == "persona3" || theme.id == "metaphor") 11.sp else 10.sp, fontWeight = if (isCurrent) androidx.glance.text.FontWeight.Bold else androidx.glance.text.FontWeight.Medium, fontStyle = if(theme.id == "persona3" || theme.id == "metaphor") androidx.glance.text.FontStyle.Italic else androidx.glance.text.FontStyle.Normal))
                                        GlanceText("${lesson.from}–${lesson.to}${if (lesson.room.isNotBlank()) " · ${lesson.room}" else ""}", maxLines = 1, style = TextStyle(color = ColorProvider(if (theme.id == "metaphor" && !isPast) Color(0xFF5A6256) else Color(theme.muted)), fontSize = 8.sp))
                                    }
                                }
                            }
                            }
                        }
                    }
                }
            }
        }
    }
class ScheduleWidgetReceiver:GlanceAppWidgetReceiver(){ override val glanceAppWidget:GlanceAppWidget=ScheduleGlance() }
class WidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val pending = goAsync()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                val appContext = context.applicationContext
                val offset = Store.widgetDayOffset(appContext)
                when (intent?.action) {
                    "ru.miet.schedule.DAY_PREV" -> Store.prefs(appContext).edit().putInt("widgetDayOffset", (offset - 1).coerceAtLeast(-7)).apply()
                    "ru.miet.schedule.DAY_NEXT" -> Store.prefs(appContext).edit().putInt("widgetDayOffset", (offset + 1).coerceAtMost(7)).apply()
                }
                val manager = GlanceAppWidgetManager(appContext)
                manager.getGlanceIds(ScheduleGlance::class.java).forEach { glanceId ->
                    ScheduleGlance().update(appContext, glanceId)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
object WidgetRefresh {
    fun update(context: Context) = runBlocking {
        val manager = GlanceAppWidgetManager(context)
        manager.getGlanceIds(ScheduleGlance::class.java).forEach { glanceId ->
            ScheduleGlance().update(context, glanceId)
        }
    }
}
