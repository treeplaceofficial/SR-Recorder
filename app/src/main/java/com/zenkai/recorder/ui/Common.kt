package com.zenkai.recorder.ui

import android.content.Context
import android.graphics.Bitmap
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.ui.unit.dp
import com.zenkai.recorder.App
import com.zenkai.recorder.R
import com.zenkai.recorder.core.Prefs
import com.zenkai.recorder.media.Item
import com.zenkai.recorder.media.Storage
import com.zenkai.recorder.media.Thumbs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun prefs(): Prefs = App.app.settings.state.collectAsState().value

fun save(change: (Prefs) -> Prefs) {
    App.app.scope.launch { App.app.settings.update(change) }
}

/** The library's lists, read again after every change. */
object Lib {
    val videos = MutableStateFlow<List<Item>>(emptyList())
    val shots = MutableStateFlow<List<Item>>(emptyList())
    val loaded = MutableStateFlow(false)

    fun refresh(ctx: Context) {
        val c = ctx.applicationContext
        App.app.scope.launch(Dispatchers.IO) {
            val p = App.app.settings.now()
            // Right after the phone starts the media store may not answer yet: ask again a few times.
            for (attempt in 0 until 5) {
                val v = runCatching { Storage.list(c, p, true) }
                val s = runCatching { Storage.list(c, p, false) }
                v.getOrNull()?.let { videos.value = it }
                s.getOrNull()?.let { shots.value = it }
                if (v.isSuccess && s.isSuccess) break
                kotlinx.coroutines.delay(1500L * (attempt + 1))
            }
            loaded.value = true
        }
    }
}

fun fmtSize(ctx: Context, bytes: Long): String = Formatter.formatShortFileSize(ctx, bytes)
fun fmtDate(ctx: Context, ms: Long): String = DateUtils.formatDateTime(ctx, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
fun fmtDur(ms: Long): String = com.zenkai.recorder.rec.Rec.clock(ms)

@Composable
fun Thumb(item: Item, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(Thumbs.cached(item), item.uri) {
        if (value == null) value = withContext(Dispatchers.IO) { Thumbs.load(ctx, item) }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        AnimatedVisibility(bmp != null, enter = fadeIn(tween(220)), exit = fadeOut()) {
            bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
    }
}

// ---------- settings: rows joined into groups; the chosen value first, the explanation under it ----------

private val LocalRow = androidx.compose.runtime.compositionLocalOf { Color.Transparent }

/** The background of a row: that of its group, or none outside a group (in dialogs). */
@Composable
fun rowColor(): Color = LocalRow.current

/** A group title, on the line of the rows' own edge. */
@Composable
fun Header(text: String) {
    Text(
        text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
    )
}

/** Rows that belong together: one rounded block, a thin gap between its rows. */
@Composable
fun Group(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(com.zenkai.recorder.ui.theme.ZenkaiTokens.CardRadius)
    androidx.compose.runtime.CompositionLocalProvider(LocalRow provides MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                .clip(shape)
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                .padding(com.zenkai.recorder.ui.theme.ZenkaiTokens.Hairline)
                .clip(RoundedCornerShape(com.zenkai.recorder.ui.theme.ZenkaiTokens.CardRadius - 1.dp)),
            verticalArrangement = Arrangement.spacedBy(1.dp),
            content = content,
        )
    }
}

/** A remark to the block above it, or a line above the first one. */
@Composable
fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().background(rowColor()).padding(horizontal = if (rowColor() == Color.Transparent) 20.dp else 16.dp, vertical = 8.dp))
}

/** The frame of the video in its real proportions, with a viewfinder's corners and the red dot. */
@Composable
fun Viewfinder(w: Int, h: Int, side: androidx.compose.ui.unit.Dp) {
    val line = MaterialTheme.colorScheme.tertiary
    val fill = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    androidx.compose.foundation.Canvas(Modifier.size(side)) {
        val k = size.minDimension / maxOf(w, h, 1)
        val fw = (w * k).coerceAtLeast(size.width * 0.2f)
        val fh = (h * k).coerceAtLeast(size.height * 0.2f)
        val x = (size.width - fw) / 2
        val y = (size.height - fh) / 2
        val st = size.minDimension * 0.035f
        val arm = minOf(fw, fh) * 0.26f
        val o = androidx.compose.ui.geometry.Offset(x, y)
        drawRect(fill, o, androidx.compose.ui.geometry.Size(fw, fh))
        for (cx in listOf(0f, fw)) for (cy in listOf(0f, fh)) {
            val c = androidx.compose.ui.geometry.Offset(x + cx, y + cy)
            val sx = if (cx == 0f) 1f else -1f
            val sy = if (cy == 0f) 1f else -1f
            drawLine(line, c, c.copy(x = c.x + sx * arm), st, androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(line, c, c.copy(y = c.y + sy * arm), st, androidx.compose.ui.graphics.StrokeCap.Round)
        }
        drawCircle(com.zenkai.recorder.ui.theme.RecRed, size.minDimension * 0.05f, androidx.compose.ui.geometry.Offset(x + fw / 2, y + fh / 2))
    }
}

/** A way into a section: its icon on a calm elevated surface, chosen value, and chevron affordance. */
@Composable
fun MenuRow(icon: ImageVector, title: String, now: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(rowColor()).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(21.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(now, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
    }
}

/**
 * Standard list row with explicit semantic states:
 * [good] = success green, [warn] = manual-check/warning amber, [bad] = error/warning red, [danger] = destructive action.
 */
@Composable
fun ItemRow(
    icon: ImageVector?,
    title: String,
    sub: String?,
    enabled: Boolean = true,
    onClick: (() -> Unit)?,
    value: String? = null,
    bad: Boolean = false,
    good: Boolean = false,
    warn: Boolean = false,
    danger: Boolean = false,
    chevron: Boolean = false,
    trailing: @Composable (() -> Unit)? = null,
) {
    val m = Modifier.fillMaxWidth().background(rowColor()).let { if (onClick != null && enabled) it.clickable(onClick = onClick) else it }
    val titleColor = when {
        !enabled -> MaterialTheme.colorScheme.outline
        danger -> com.zenkai.recorder.ui.theme.ZenkaiAccentText
        else -> MaterialTheme.colorScheme.onSurface
    }
    val iconColor = when {
        !enabled -> MaterialTheme.colorScheme.outline
        danger -> com.zenkai.recorder.ui.theme.ZenkaiAccentText
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(m.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, tint = iconColor, modifier = Modifier.padding(end = 16.dp).size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
            if (!value.isNullOrEmpty()) Text(
                value,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 2.dp),
                color = when {
                    !enabled -> MaterialTheme.colorScheme.outline
                    bad -> MaterialTheme.colorScheme.error
                    warn -> com.zenkai.recorder.ui.theme.ZenkaiWarning
                    good -> com.zenkai.recorder.ui.theme.ZenkaiSuccess
                    else -> MaterialTheme.colorScheme.secondary
                },
            )
            if (!sub.isNullOrEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        } else if (chevron && enabled) {
            Spacer(Modifier.width(8.dp))
            Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
fun SwitchRow(icon: ImageVector?, title: String, sub: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    ItemRow(icon, title, sub, enabled, onClick = { onChange(!checked) }) {
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

/** A row that opens a list to choose from: the chosen one, then what it means. */
@Composable
fun ChoiceRow(icon: ImageVector?, title: String, options: List<String>, selected: Int, enabled: Boolean = true, sub: String? = null, disabled: Set<Int> = emptySet(), headers: Map<Int, String> = emptyMap(), hint: String? = null, value: String? = null, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ItemRow(icon, title, listOfNotNull(sub, hint).joinToString("\n"), enabled, onClick = { open = true }, value = value ?: options.getOrNull(selected)?.replace(" — ", ", ") ?: "—")
    if (open) ChoiceDialog(title, options, selected, disabled, headers, onDismiss = { open = false }) { open = false; onSelect(it) }
}

/**
 * A compact list: one line per choice. "Name — detail" shows the name and, to the right in grey, the detail.
 * [headers] puts a small caption before the choice with that index.
 */
@Composable
fun ChoiceDialog(title: String, options: List<String>, selected: Int, disabled: Set<Int> = emptySet(), headers: Map<Int, String> = emptyMap(), onDismiss: () -> Unit, onSelect: (Int) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEachIndexed { i, o ->
                    headers[i]?.let { h ->
                        Text(
                            h, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 4.dp, top = if (i == 0) 0.dp else 12.dp, bottom = 4.dp),
                        )
                    }
                    val on = i !in disabled
                    val cut = o.indexOf(" — ")
                    val name = if (cut > 0) o.substring(0, cut) else o
                    val detail = if (cut > 0) o.substring(cut + 3) else null
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(if (i == selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
                            .selectable(i == selected, enabled = on, role = Role.RadioButton) { onSelect(i) }
                            .padding(vertical = 7.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = i == selected, onClick = null, enabled = on, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                            modifier = if (detail == null) Modifier.weight(1f) else Modifier,
                        )
                        if (detail != null) {
                            Spacer(Modifier.width(10.dp))
                            Text(
                                detail, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                color = if (on) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.outline,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
fun TextDialog(title: String, value: String, number: Boolean = false, hint: String? = null, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var v by remember { mutableStateOf(value) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(v, { v = it }, singleLine = !number || true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default)
                if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(onClick = { onDone(v) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun SliderRow(icon: ImageVector?, title: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, label: (Float) -> String, hint: String? = null, onDone: (Float) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value) }
    Column(Modifier.fillMaxWidth().background(rowColor()).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 16.dp).size(24.dp))
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(label(v), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 40.dp, top = 2.dp))
        Slider(value = v, onValueChange = { v = it }, valueRange = range, steps = steps, onValueChangeFinished = { onDone(v) },
            colors = androidx.compose.material3.SliderDefaults.colors(activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
            modifier = Modifier.padding(start = 40.dp))
    }
}

/** Colors to pick from for the banner text and its background. */
val Swatches = listOf(
    0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFFF3B30.toInt(), 0xFFFFCC00.toInt(), 0xFF34C759.toInt(),
    0xFF0A7CFF.toInt(), 0xFFAF52DE.toInt(), 0x99000000.toInt(), 0x00000000,
)

@Composable
fun ColorDialog(title: String, value: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Swatches.chunked(5).let { rows ->
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        rows.forEach { r ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                r.forEach { c ->
                                    Box(
                                        Modifier.size(42.dp).clip(RoundedCornerShape(21.dp))
                                            .background(if (c == 0) MaterialTheme.colorScheme.surfaceVariant else Color(c))
                                            .clickable { onPick(c) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (c == value) Box(Modifier.size(14.dp).clip(RoundedCornerShape(7.dp)).background(if (c == 0xFFFFFFFF.toInt()) Color.Black else Color.White))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
fun Hint(text: String, action: String?, onAction: (() -> Unit)?, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.weight(1f))
            if (action != null && onAction != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}

// ---------- bars and small helpers shared by the tabs ----------

/** The top bar of a tab: a large title on the background of the screen it heads. */
@Composable
fun TopBar(title: String, nav: (@Composable () -> Unit)? = null, actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().height(68.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (nav != null) nav() else Spacer(Modifier.width(20.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 4.dp))
        actions()
    }
}

fun openOverlaySettings(ctx: Context) {
    runCatching {
        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + ctx.packageName)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

fun openIntent(ctx: Context, i: android.content.Intent): Boolean = runCatching { ctx.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

/** The screen as the recording sees it (all of it, system bars included). */
fun screenSize(ctx: Context): com.zenkai.recorder.rec.engine.Geometry.Size {
    val d = ctx.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY)
    val pt = android.graphics.Point()
    @Suppress("DEPRECATION") d.getRealSize(pt)
    return com.zenkai.recorder.rec.engine.Geometry.Size(pt.x, pt.y)
}

/** What the next recording will be: sizes, rate, codec, bits per second, and what the encoder allows. */
data class Plan(
    val w: Int, val h: Int, val videoBps: Long, val audioBps: Long,
    val fps: Int, val hevc: Boolean, val hz: Int,
    val q: com.zenkai.recorder.rec.engine.Quality.Plan,
    val caps: com.zenkai.recorder.rec.engine.Caps?,
) {
    val bytesPerSecond get() = (videoBps + audioBps) / 8
}

fun plan(ctx: Context, p: Prefs): Plan {
    val s = screenSize(ctx)
    val q = com.zenkai.recorder.rec.engine.Quality.plan(ctx, p, s.w, s.h, com.zenkai.recorder.rec.Watermark.wanted(ctx, p))
    val caps = runCatching { com.zenkai.recorder.rec.engine.Encoders.caps(q.mime, q.outW, q.outH) }.getOrNull()
    val want = com.zenkai.recorder.rec.engine.Quality.fps(p, q.screenHz, q, caps?.name)
    val fps = minOf(want, caps?.maxFps?.takeIf { it > 0 } ?: want)
    var v = when {
        p.bitrate > 0 -> p.bitrate * 1000L
        p.bitrate < 0 -> (caps?.maxBitrate ?: com.zenkai.recorder.rec.engine.Geometry.autoBitrate(q.outW, q.outH, fps, q.hevc, max = true)).toLong()
        else -> com.zenkai.recorder.rec.engine.Geometry.autoBitrate(q.outW, q.outH, fps, q.hevc).toLong()
    }
    caps?.let { v = v.coerceAtMost(it.maxBitrate.toLong()) }
    val tracks = if (!p.hasAudio) 0 else if (p.split && p.audio == Prefs.AUDIO_BOTH) 2 else 1
    val abr = if (p.audioCodec == 1) p.audioBitrate.coerceIn(32, 128) else p.audioBitrate.coerceIn(64, 320)
    return Plan(q.outW, q.outH, v, abr * 1000L * tracks, fps, q.hevc, q.screenHz, q, caps)
}

/** "H.264", "H.265" or "AV1" for a video type. */
fun codecName(mime: String): String = when (mime) {
    android.media.MediaFormat.MIMETYPE_VIDEO_HEVC -> "H.265"
    com.zenkai.recorder.rec.engine.Encoders.AV1 -> "AV1"
    else -> "H.264"
}

fun fmtHours(ctx: Context, seconds: Long): String {
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    return if (h > 0) ctx.getString(R.string.hours_minutes, h, m) else ctx.getString(R.string.minutes, m.toInt().coerceAtLeast(1))
}

/** Parts of the main screen a tab may ask to hide for a moment. */
object Chrome {
    val fab = androidx.compose.runtime.mutableStateOf(true)
}
