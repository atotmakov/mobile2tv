package app.mobile2tv

import android.content.Intent
import android.os.Bundle
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ink = Color(0xFF102D35)
private val teal = Color(0xFF006D61)
private val mint = Color(0xFF92F1CA)
private val paper = Color(0xFFF2F6F5)

class MainActivity : ComponentActivity() {
    private val model by viewModels<CastModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = teal, onSurface = ink,
                surface = Color.White, background = paper, onBackground = ink)) {
                CastScreen(model, window)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.let(model::shared)
            intent.removeExtra(Intent.EXTRA_TEXT)
        }
    }
}

@Composable
private fun CastScreen(model: CastModel, window: Window) {
    val state = model.state
    if (state.powerStatus != null) {
        DisposableEffect(window) {
            val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            val alreadyOn = window.attributes.flags and flag != 0
            window.addFlags(flag)
            onDispose { if (!alreadyOn) window.clearFlags(flag) }
        }
    }
    if (state.browserStart != null) {
        Browser(state.browserStart, model::closeBrowser, model::usePage)
        return
    }
    val enabled = !state.busy
    val monitoring = state.active && state.throughPhone
    Scaffold(contentWindowInsets = WindowInsets.safeDrawing, topBar = {
        if (monitoring) PlaybackStatus(state) { model.reconnect() }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()
            .verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CastMark()
                    Spacer(Modifier.width(12.dp))
                    Text("Mobile2TV", fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
                }
                Step("1", "Choose a video") {
                    OutlinedTextField(
                        value = state.input, onValueChange = model::edit,
                        modifier = Modifier.fillMaxWidth(), enabled = enabled,
                        label = { Text("Video or page link") }, placeholder = { Text("https://") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        singleLine = true, shape = RoundedCornerShape(12.dp)
                    )
                    if (state.sources.isEmpty()) {
                        if (state.input == model.savedLink) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Last cast link", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = model::forget, enabled = enabled) { Text("Forget") }
                            }
                        } else {
                            Text("Paste or share a link, or browse a site here.",
                                style = MaterialTheme.typography.bodyMedium)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = model::findVideos, enabled = enabled && state.input.isNotBlank(),
                                modifier = Modifier.weight(1f)) { Text("Find video") }
                            OutlinedButton(onClick = { model.browse() }, enabled = enabled,
                                modifier = Modifier.weight(1f)) { Text("Browse") }
                        }
                        if (state.input.isBlank()) {
                            TextButton(onClick = { model.browse(STORYBLOCKS) }, enabled = enabled,
                                modifier = Modifier.fillMaxWidth()) { Text("Browse Storyblocks") }
                        }
                    } else {
                        Column(Modifier.selectableGroup()) {
                            state.sources.forEachIndexed { index, item ->
                                Choice(item == state.media, enabled, item.host,
                                    "${index + 1}  ·  ${item.pathSegments.last().ifBlank { "MP4 video" }}") {
                                    model.select(item)
                                }
                            }
                        }
                        TextButton(onClick = { model.browse() }, enabled = enabled) { Text("Browse sites") }
                    }
                }
                Step("2", "Choose a TV") {
                    if (state.devices.isEmpty()) {
                        Text("Connect your phone to Wi-Fi. Your TV can use Wi-Fi or Ethernet on the same local network.",
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    Column(Modifier.selectableGroup()) {
                        state.devices.forEach { tv ->
                            Choice(tv == state.selected, enabled, tv.name, tv.control.host) { model.select(tv) }
                        }
                    }
                    OutlinedButton(onClick = model::discover, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.devices.isEmpty()) "Find TVs" else "Search again")
                    }
                }
                val ready = state.media != null && state.selected != null
                if (ready) {
                    val canSwitch = enabled && !state.active
                    Step("3", "Playback") {
                        Row(Modifier.fillMaxWidth().toggleable(state.throughPhone, canSwitch,
                            Role.Switch, model::route), verticalAlignment = Alignment.CenterVertically) {
                            Text("Stream through phone", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                            Switch(checked = state.throughPhone, onCheckedChange = null, enabled = canSwitch)
                        }
                        val route = if (state.throughPhone)
                            "This phone streams from ${state.media.host} to ${state.selected.name} over local HTTP. Keep the app open on trusted Wi-Fi. The screen stays on and casting uses extra battery."
                        else "${state.selected.name} will receive the full video link and stream directly from ${state.media.host}."
                        Text(route, style = MaterialTheme.typography.bodyMedium)
                        if (state.throughPhone && !state.active) {
                            Row(Modifier.fillMaxWidth().toggleable(state.autoReconnect, canSwitch,
                                Role.Checkbox, model::allowReconnect), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = state.autoReconnect, onCheckedChange = null, enabled = canSwitch)
                                Spacer(Modifier.width(8.dp))
                                Text("Reconnect once if the TV reports a playback error",
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (!monitoring && state.message.isNotBlank()) {
                    Text(state.message, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = if (state.error) MaterialTheme.colorScheme.error else teal,
                        style = MaterialTheme.typography.bodyMedium)
                }
                if (!monitoring && state.relayStatus.isNotEmpty()) {
                    Text(state.relayStatus,
                        style = MaterialTheme.typography.bodyMedium)
                }
                if (state.active) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Control.entries.forEach { command ->
                            FilledTonalButton(onClick = { model.send(command) },
                                enabled = enabled || command == Control.Stop && state.reconnecting,
                                contentPadding = PaddingValues(6.dp), modifier = Modifier.weight(1f)) {
                                Text(command.name)
                            }
                        }
                    }
                } else {
                    Button(onClick = { model.send() }, enabled = enabled && ready,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = mint)) {
                        Text("Cast to TV", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackStatus(state: CastState, reconnect: () -> Unit) {
    val report = state.playback
    val problem = report?.state == TvState.Error || report?.state == TvState.Stopped
    Surface(color = Color.White, shadowElevation = 2.dp) {
        Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(
            WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (report != null) {
                Text(report.state.label + (report.position?.let { " · $it" } ?: ""),
                    color = if (problem) MaterialTheme.colorScheme.error else ink,
                    fontWeight = FontWeight.SemiBold)
            }
            if (report == null || state.busy || state.error) {
                Text(state.message, style = MaterialTheme.typography.bodyMedium,
                    color = if (state.error) MaterialTheme.colorScheme.error else teal)
            }
            Text(state.relayStatus.ifEmpty { "Waiting for the TV to request the video…" },
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium)
            state.powerStatus?.let {
                Text("Screen stays on · $it", style = MaterialTheme.typography.bodySmall, color = teal)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = reconnect, enabled = !state.busy) {
                    Text(state.lastPosition?.let { "Reconnect at $it" } ?: "Restart cast")
                }
            }
        }
    }
}

@Composable
private fun Step(number: String, title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(28.dp).background(mint, RoundedCornerShape(10.dp)), Alignment.Center) {
                    Text(number, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(10.dp))
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
            }
            content()
        }
    }
}

@Composable
private fun Choice(selected: Boolean, enabled: Boolean, title: String, detail: String, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, enabled, Role.RadioButton, choose)
        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun CastMark() {
    Canvas(Modifier.size(44.dp).background(ink, RoundedCornerShape(14.dp))) {
        val u = size.width / 44
        drawRoundRect(mint, Offset(9*u, 12*u), Size(26*u, 18*u), CornerRadius(3*u), Stroke(2*u))
        drawRect(ink, Offset(6*u, 19*u), Size(16*u, 14*u))
        val origin = Offset(10*u, 31*u)
        drawCircle(mint, 2*u, origin)
        for (r in listOf(6*u, 10*u)) {
            drawArc(mint, -90f, 90f, false, origin - Offset(r, r), Size(2*r, 2*r), style = Stroke(2*u))
        }
    }
}
