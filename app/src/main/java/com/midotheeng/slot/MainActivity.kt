package com.midotheeng.slot

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val Ink = Color(0xFFB3261E)
private val Paper = Color(0xFFF7F4F0)
private val CardBg = Color(0xFFFFFFFF)
private val Muted = Color(0xFF6E6A66)
private val Track = Color(0xFFE8E2DC)
private val Good = Color(0xFF15803D)

private val timeFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Store.load(this)
        Reminders.reschedule(this)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Ink, onPrimary = Color.White, background = Paper, surface = Paper,
                    secondaryContainer = Color(0xFFF6DAD7), onSecondaryContainer = Ink,
                )
            ) { App() }
        }
    }

    override fun onResume() {
        super.onResume()
        // Ticks made from a notification while the app was closed.
        Store.version.value++
    }
}

@Composable
private fun App() {
    val ctx = LocalContext.current
    val v by Store.version.collectAsState()
    var tab by remember { mutableIntStateOf(if (Store.channels.isEmpty()) 1 else 0) }

    val askNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !NotificationManagerCompat.from(ctx).areNotificationsEnabled())
            askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    // Any change to channels/slots → move the single alarm to the new next slot.
    LaunchedEffect(v) { Reminders.reschedule(ctx); SubsWidget.redraw(ctx) }

    Scaffold(
        containerColor = Paper,
        bottomBar = {
            NavigationBar(containerColor = CardBg) {
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.DateRange, null) }, label = { Text("Week") })
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Default.Edit, null) }, label = { Text("Channels") })
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (tab == 0) WeekScreen(v, onSetup = { tab = 1 }) else ChannelsScreen(v)
        }
    }
}

// ───────────────────────── Week ─────────────────────────

@Composable
private fun WeekScreen(v: Int, onSetup: () -> Unit) {
    val today = LocalDate.now()
    var day by rememberSaveable { mutableStateOf(today.toString()) }
    val selected = LocalDate.parse(day)
    val week = Store.weekOf(today)
    val weekOcc = week.flatMap { Store.occurrencesOn(it) }
    val doneCount = weekOcc.count { Store.isDone(it) }
    val now = LocalDateTime.now()

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        Text("Slot", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink)
        Spacer(Modifier.height(10.dp))

        SubsCard()

        if (Store.slots.isEmpty()) {
            Empty("No posting times yet", "Add your channels and their times first.", "Set up channels", onSetup)
            return@Column
        }

        // This week's progress
        Card(colors = CardDefaults.cardColors(CardBg), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp).fillMaxWidth()) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("$doneCount", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Ink)
                    Text(" / ${weekOcc.size} posted this week", color = Muted, modifier = Modifier.padding(bottom = 5.dp))
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { if (weekOcc.isEmpty()) 0f else doneCount / weekOcc.size.toFloat() },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                    color = Ink, trackColor = Track, drawStopIndicator = {},
                )
                Spacer(Modifier.height(10.dp))
                // Per-channel tally
                Store.channels.forEach { c ->
                    val mine = weekOcc.filter { it.channel.id == c.id }
                    if (mine.isNotEmpty()) Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Dot(c.color)
                        Text(c.name, Modifier.padding(start = 8.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${mine.count { Store.isDone(it) }} / ${mine.size}", color = Muted)
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        // Day strip
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            week.forEach { d ->
                val occ = Store.occurrencesOn(d)
                val allDone = occ.isNotEmpty() && occ.all { Store.isDone(it) }
                val sel = d == selected
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                        .background(if (sel) Ink else CardBg)
                        .then(if (d == today && !sel) Modifier.border(1.5.dp, Ink, RoundedCornerShape(12.dp)) else Modifier)
                        .clickable { day = d.toString() }.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US).take(3), fontSize = 12.sp, color = if (sel) Color.White else Muted)
                    Text("${d.dayOfMonth}", fontWeight = FontWeight.Bold, color = if (sel) Color.White else Color.Black)
                    Text(
                        if (occ.isEmpty()) "–" else if (allDone) "✓" else "${occ.count { Store.isDone(it) }}/${occ.size}",
                        fontSize = 11.sp,
                        color = if (sel) Color.White else if (allDone) Good else Muted
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        val list = Store.occurrencesOn(selected)
        if (list.isEmpty()) {
            Text("Nothing to post on this day.", color = Muted, modifier = Modifier.padding(top = 20.dp).align(Alignment.CenterHorizontally))
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(list, key = { it.key }) { o ->
                var isDone by remember(v, o.key) { mutableStateOf(Store.isDone(o)) }
                val missed = !isDone && o.at.isBefore(now)
                Card(
                    colors = CardDefaults.cardColors(CardBg), shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().clickable {
                        isDone = !isDone; Store.setDone(o.slot.id, o.date, isDone)
                    }
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(5.dp).height(38.dp).clip(CircleShape).background(Color(o.channel.color)))
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(
                                o.channel.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                                textDecoration = if (isDone) TextDecoration.LineThrough else null,
                                color = if (isDone) Muted else Color.Black
                            )
                            Text(
                                o.slot.time.format(timeFmt) + when {
                                    isDone -> " · done"
                                    missed -> " · not posted yet"
                                    else -> ""
                                },
                                color = if (missed) Ink else Muted, fontSize = 13.sp
                            )
                        }
                        Checkbox(
                            checked = isDone,
                            onCheckedChange = { isDone = it; Store.setDone(o.slot.id, o.date, it) },
                            colors = CheckboxDefaults.colors(checkedColor = Good)
                        )
                    }
                }
            }
        }
    }
}

// ───────────────────────── Channels ─────────────────────────

@Composable
private fun ChannelsScreen(v: Int) {
    var editChannel by remember { mutableStateOf<Channel?>(null) }
    var newChannel by remember { mutableStateOf(false) }
    var slotFor by remember { mutableStateOf<Channel?>(null) }
    var editSlot by remember { mutableStateOf<Slot?>(null) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 96.dp)
        ) {
            item {
                Text("Channels", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink)
                Text("Times use your phone's clock.", color = Muted, fontSize = 13.sp)
            }
            item { ApiKeyCard() }
            if (Store.channels.isEmpty()) item {
                Empty("No channels yet", "Add each YouTube channel, then the times you want to post on it.", "Add channel") { newChannel = true }
            }
            items(Store.channels, key = { it.id }) { c ->
                Card(colors = CardDefaults.cardColors(CardBg), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Dot(c.color, 14)
                            Text(
                                c.name, Modifier.padding(start = 10.dp).weight(1f),
                                fontWeight = FontWeight.Bold, fontSize = 18.sp
                            )
                            IconButton({ editChannel = c }) { Icon(Icons.Default.Edit, "Rename", tint = Muted) }
                        }
                        val slots = Store.slotsOf(c.id)
                        if (slots.isEmpty()) Text("No times yet", color = Muted, fontSize = 13.sp)
                        slots.forEach { s ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { editSlot = s }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(s.time.format(timeFmt), fontWeight = FontWeight.SemiBold, modifier = Modifier.width(80.dp))
                                Text(daysLabel(s.days), color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                IconButton({ Store.deleteSlot(s.id) }) { Icon(Icons.Default.Close, "Remove", tint = Muted) }
                            }
                        }
                        TextButton({ slotFor = c }) {
                            Icon(Icons.Default.Add, null); Spacer(Modifier.width(4.dp)); Text("Add time")
                        }
                    }
                }
            }
        }
        if (Store.channels.isNotEmpty()) ExtendedFloatingActionButton(
            onClick = { newChannel = true },
            icon = { Icon(Icons.Default.Add, null) }, text = { Text("Channel") },
            containerColor = Ink, contentColor = Color.White,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
        )
    }

    if (newChannel || editChannel != null) ChannelDialog(
        initial = editChannel,
        onDismiss = { newChannel = false; editChannel = null }
    )
    slotFor?.let { c -> SlotDialog(c, null) { slotFor = null } }
    editSlot?.let { s -> Store.channels.find { it.id == s.channelId }?.let { c -> SlotDialog(c, s) { editSlot = null } } }
}

@Composable
private fun ChannelDialog(initial: Channel?, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var handle by remember { mutableStateOf(initial?.handle ?: "") }
    var color by remember { mutableIntStateOf(initial?.color ?: Palette[Store.channels.size % Palette.size]) }
    var confirmDelete by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New channel" else "Edit channel") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("Channel name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    handle, { handle = it }, label = { Text("YouTube @handle or link (optional)") },
                    supportingText = { Text("For the subscriber counter") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Palette.forEach { p ->
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(Color(p))
                                .then(if (p == color) Modifier.border(3.dp, Color.Black.copy(alpha = .6f), CircleShape) else Modifier)
                                .clickable { color = p }
                        )
                    }
                }
                if (initial != null) {
                    Spacer(Modifier.height(14.dp))
                    TextButton({ if (confirmDelete) { Store.deleteChannel(initial.id); onDismiss() } else confirmDelete = true }) {
                        Text(if (confirmDelete) "Tap again to delete channel and its times" else "Delete channel", color = Ink)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                if (initial == null) Store.addChannel(name, color, handle)
                else Store.updateChannel(initial.copy(name = name.trim(), color = color, handle = handle.trim()))
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SlotDialog(channel: Channel, initial: Slot?, onDismiss: () -> Unit) {
    val state = rememberTimePickerState(initial?.hour ?: 20, initial?.minute ?: 0, is24Hour = false)
    var days by remember { mutableIntStateOf(initial?.days ?: ALL_DAYS) }
    // Saturday-first, matching the Week screen.
    val order = listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY,
        DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(channel.name) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                TimeInput(state)
                Text("Repeat on", color = Muted, fontSize = 13.sp, modifier = Modifier.align(Alignment.Start))
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    order.forEach { d ->
                        val bit = 1 shl (d.value - 1)
                        val on = days and bit != 0
                        Box(
                            Modifier.weight(1f).aspectRatio(1f).clip(CircleShape)
                                .background(if (on) Ink else Track)
                                .clickable { days = days xor bit },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(d.getDisplayName(TextStyle.SHORT, Locale.US).take(2), fontSize = 12.sp, color = if (on) Color.White else Muted, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton({ days = ALL_DAYS }) { Text("Every day") }
                    TextButton({
                        days = (1 shl (DayOfWeek.THURSDAY.value - 1)) or (1 shl (DayOfWeek.FRIDAY.value - 1))
                    }) { Text("Thu + Fri") }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = days != 0, onClick = {
                if (initial == null) Store.addSlot(channel.id, days, state.hour, state.minute)
                else Store.updateSlot(initial.copy(days = days, hour = state.hour, minute = state.minute))
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } }
    )
}

// ───────────────────────── Subscribers ─────────────────────────

@Composable
private fun SubsCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tracked = Store.channels.filter { it.handle.isNotBlank() }
    if (tracked.isEmpty()) return
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        if (busy) return
        busy = true
        scope.launch {
            error = withContext(Dispatchers.IO) { Subscribers.fetchBlocking(ctx) }
            busy = false
        }
    }
    // Refresh on open if the numbers are older than 30 minutes.
    LaunchedEffect(Unit) {
        val oldest = tracked.minOfOrNull { Store.subs[it.id]?.at ?: 0L } ?: 0L
        if (Store.apiKey.isNotBlank() && System.currentTimeMillis() - oldest > 30 * 60_000) refresh()
    }

    Card(colors = CardDefaults.cardColors(CardBg), shape = RoundedCornerShape(16.dp), modifier = Modifier.padding(bottom = 12.dp)) {
        Column(Modifier.padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 12.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Subscribers", color = Muted, modifier = Modifier.weight(1f))
                TextButton({ pinWidget(ctx) }) { Text("Add widget", fontSize = 13.sp) }
                if (busy) CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp), strokeWidth = 2.dp, color = Ink)
                else IconButton({ refresh() }) { Icon(Icons.Default.Refresh, "Refresh", tint = Muted) }
            }
            tracked.forEach { c ->
                val s = Store.subs[c.id]
                Row(Modifier.padding(end = 10.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Dot(c.color)
                    Text(c.name, Modifier.padding(start = 8.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    s?.today?.takeIf { it != 0L }?.let {
                        Text(Subscribers.delta(it) + " today", fontSize = 12.sp, color = if (it > 0) Good else Ink,
                            modifier = Modifier.padding(end = 8.dp))
                    }
                    Text(
                        when { s == null -> "—"; s.hidden -> "hidden"; else -> String.format(Locale.US, "%,d", s.n) },
                        fontWeight = FontWeight.Bold, fontSize = 18.sp
                    )
                }
            }
            error?.let { Text(it, color = Ink, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, end = 10.dp)) }
        }
    }
}

private fun pinWidget(ctx: android.content.Context) {
    val mgr = ctx.getSystemService(AppWidgetManager::class.java)
    if (mgr.isRequestPinAppWidgetSupported) {
        mgr.requestPinAppWidget(ComponentName(ctx, SubsWidget::class.java), null, null)
    } else {
        Toast.makeText(ctx, "Long-press your home screen → Widgets → Slot", Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun ApiKeyCard() {
    var key by remember { mutableStateOf(Store.apiKey) }
    var open by remember { mutableStateOf(Store.apiKey.isBlank() && Store.channels.any { it.handle.isNotBlank() }) }
    Card(colors = CardDefaults.cardColors(CardBg), shape = RoundedCornerShape(16.dp), modifier = Modifier.padding(top = 8.dp)) {
        Column(Modifier.padding(14.dp).fillMaxWidth()) {
            Row(Modifier.clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                Text("YouTube API key", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(if (Store.apiKey.isBlank()) "not set" else "saved ✓", color = if (Store.apiKey.isBlank()) Ink else Good, fontSize = 13.sp)
            }
            if (open) {
                Text(
                    "Needed for subscriber counts. Google Cloud Console → enable \"YouTube Data API v3\" → Credentials → API key. Free.",
                    color = Muted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp)
                )
                OutlinedTextField(key, { key = it }, singleLine = true, placeholder = { Text("AIza…") }, modifier = Modifier.fillMaxWidth())
                TextButton({ Store.apiKey = key; open = false }, enabled = key.isNotBlank()) { Text("Save key") }
            }
        }
    }
}

// ───────────────────────── bits ─────────────────────────

@Composable
private fun Dot(color: Int, size: Int = 10) =
    Box(Modifier.size(size.dp).clip(CircleShape).background(Color(color)))

@Composable
private fun Empty(title: String, body: String, action: String, onAction: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(body, color = Muted, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
        Button(onAction, colors = ButtonDefaults.buttonColors(Ink)) { Text(action) }
    }
}

private fun daysLabel(days: Int): String = when (days) {
    ALL_DAYS -> "Every day"
    else -> listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY,
        DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
        .filter { days and (1 shl (it.value - 1)) != 0 }
        .joinToString(" ") { it.getDisplayName(TextStyle.SHORT, Locale.US) }
}
