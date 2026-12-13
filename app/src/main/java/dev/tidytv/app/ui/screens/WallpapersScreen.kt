package dev.tidytv.app.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tidytv.app.WallState
import dev.tidytv.app.WebWall
import dev.tidytv.app.ui.BigButton
import dev.tidytv.app.ui.Body
import dev.tidytv.app.ui.InfoChip
import dev.tidytv.app.ui.Note
import dev.tidytv.app.ui.ScreenFrame
import dev.tidytv.app.ui.TextLink
import dev.tidytv.app.ui.Tidy
import dev.tidytv.app.ui.Title
import dev.tidytv.app.ui.TopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * N TV Design: wallpapers for the glass home screen. Pictures from the phone (sized for a TV and sent
 * over Wi-Fi), free wallpapers from the internet (Lorem Picsum, photos from Unsplash), and the ones
 * already on the TV to show again or remove. The newest one shows on the TV at once.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun WallpapersScreen(
    s: WallState,
    tvName: String?,
    onAdd: (List<Pair<String, ByteArray>>) -> Unit,
    onWeb: (WebWall) -> Unit,
    onMoreWeb: () -> Unit,
    onUse: (String) -> Unit,
    onDelete: (String) -> Unit,
    onBack: () -> Unit,
    onRotation: (String) -> Unit = {},
    onToggle: (String) -> Unit = {},
    onSave: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preparing by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        preparing = true
        scope.launch {
            val pics = withContext(Dispatchers.IO) {
                uris.mapIndexedNotNull { i, uri -> forTv(context, uri, s.tvW, s.tvH)?.let { "photo-${i + 1}.jpg" to it } }
            }
            preparing = false
            onAdd(pics)
        }
    }
    val ready = s.installed == true && s.busy == null && !preparing
    ScreenFrame(
        top = { TopBar(back = "My TV", onBack = onBack, tvName = tvName) },
        bottom = { BigButton(if (preparing) "Preparing…" else "Add from phone", { if (ready) picker.launch("image/*") }) },
    ) {
        Title("Wallpapers")
        Body("For the Glass home screen. Show one wallpaper, or have several take turns.")
        when (s.installed) {
            false -> Note("The Glass home screen isn't on this TV yet. Set it up first: My TV › Home screen › Glass.")
            null -> Body("Checking the TV…")
            else -> Unit
        }
        s.busy?.let { InfoChip(Icons.Rounded.Wallpaper, it, color = Tidy.Grey, textColor = Tidy.Ink) }
        s.message?.let { InfoChip(Icons.Rounded.CheckCircle, it) }

        if (s.installed == true) {
            val slideshow = s.rotate != "off"
            Text("Change automatically", style = MaterialTheme.typography.titleMedium, color = Tidy.Ink)
            Body(
                if (slideshow) "Tap the pictures below to tick the ones that take turns, then save."
                else "One wallpaper stays on. Pick a time to have several take turns.",
            )
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((key, label) in dev.tidytv.core.ops.Walls.ROTATIONS) {
                    androidx.compose.material3.FilterChip(
                        selected = s.rotate == key, onClick = { onRotation(key) }, enabled = ready,
                        label = { Text(label, style = MaterialTheme.typography.labelLarge) },
                    )
                }
            }
            if (s.rotate !in dev.tidytv.core.ops.Walls.ROTATIONS.map { it.first }) {
                Body("Set on the TV: ${if (s.rotate == "visit") "a new one each time you go home" else "by time of day"}.")
            }

            Text(
                if (slideshow) "On your TV (${s.turns.size} of ${s.names.size} ticked)" else "On your TV (${s.names.size})",
                style = MaterialTheme.typography.titleMedium, color = Tidy.Ink,
            )
            if (s.names.isEmpty()) {
                Body("None yet. Add one from your phone or from the free wallpapers below.")
            } else {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    s.names.forEach { name ->
                        val on = s.ticked(name)
                        Column(Modifier.width(168.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = ready && slideshow) { onToggle(name) }) {
                                Thumb(s.thumbs[name], Modifier.fillMaxWidth().alpha(if (!slideshow || on) 1f else 0.4f))
                                if (slideshow) {
                                    Icon(
                                        if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null,
                                        tint = if (on) Tidy.Blue else Tidy.Muted,
                                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(30.dp)
                                            .background(Color.White, CircleShape),
                                    )
                                }
                            }
                            when {
                                slideshow -> Text(
                                    if (on) "Takes turns" else "Tap to add",
                                    style = MaterialTheme.typography.labelMedium, color = if (on) Tidy.GreenInk else Tidy.Muted,
                                )
                                name == s.showing -> Text("Showing now", style = MaterialTheme.typography.labelMedium, color = Tidy.GreenInk)
                                else -> TextLink("Show on TV", { if (ready) onUse(name) }, small = true)
                            }
                            TextLink("Remove", { if (ready) onDelete(name) }, color = Tidy.Muted, small = true)
                        }
                    }
                }
            }
            if (slideshow && s.names.size < 2) Note("Add at least 2 wallpapers to have them take turns.")
            if (s.edited) BigButton("Save on TV", { if (ready) onSave() }, enabled = ready)
        }

        Text("Free wallpapers", style = MaterialTheme.typography.titleMedium, color = Tidy.Ink)
        Body("Photos from Unsplash, through Lorem Picsum. Tap one to put it on your TV.")
        s.web.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { w ->
                    Column(Modifier.weight(1f).clickable(enabled = ready) { onWeb(w) }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        NetThumb("https://picsum.photos/id/${w.id}/400/225.jpg", Modifier.fillMaxWidth())
                        Text(w.author, style = MaterialTheme.typography.labelSmall, color = Tidy.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
        when {
            s.webLoading -> Body("Loading…")
            s.webError -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Body("Couldn't load. Check the phone's internet.")
                TextLink("Try again", onMoreWeb, small = true)
            }
            else -> TextLink("Show more", onMoreWeb)
        }
        TextLink("Find more on the web", {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://unsplash.com/t/wallpapers"))) }
        }, small = true)
        Body("Saved a picture from the web? Use Add from phone to send it.")
    }
}

/** A picture from the TV's list, or a plain tile while it loads. */
@Composable
private fun Thumb(image: ImageBitmap?, modifier: Modifier) {
    Box(modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1B2550))) {
        if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

private val netCache = ConcurrentHashMap<String, ImageBitmap>()

/** A small picture from the internet, kept in memory once loaded. */
@Composable
private fun NetThumb(url: String, modifier: Modifier) {
    val image by produceState(initialValue = netCache[url], url) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                    c.connectTimeout = 10_000
                    c.readTimeout = 15_000
                    c.instanceFollowRedirects = true
                    try {
                        c.inputStream.use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
                    } finally {
                        c.disconnect()
                    }
                }.getOrNull()?.also { netCache[url] = it }
            }
        }
    }
    Thumb(image, modifier)
}

/**
 * A picture from the phone, made TV-sized: no bigger than 1920 x 1080 (or 1080 x 1920 standing up),
 * as a JPEG, so it sends quickly and the TV can show it without running short of memory.
 */
/**
 * The picture cut to the TV's own proportions and size, so it fills the whole screen at its
 * resolution: the middle is kept, the rest trimmed, nothing left as a border.
 */
private fun forTv(context: android.content.Context, uri: Uri, tvW: Int, tvH: Int): ByteArray? = runCatching {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= tvW && bounds.outHeight / (sample * 2) >= tvH) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return@runCatching null
    val target = tvW / tvH.toFloat()
    val src = decoded.width / decoded.height.toFloat()
    val cropW = if (src > target) (decoded.height * target).toInt() else decoded.width
    val cropH = if (src > target) decoded.height else (decoded.width / target).toInt()
    val cropped = Bitmap.createBitmap(decoded, (decoded.width - cropW) / 2, (decoded.height - cropH) / 2, cropW, cropH)
    val sized = Bitmap.createScaledBitmap(cropped, tvW, tvH, true)
    val out = ByteArrayOutputStream()
    sized.compress(Bitmap.CompressFormat.JPEG, 90, out)
    if (cropped !== decoded) cropped.recycle()
    if (sized !== cropped) sized.recycle()
    decoded.recycle()
    out.toByteArray()
}.getOrNull()
