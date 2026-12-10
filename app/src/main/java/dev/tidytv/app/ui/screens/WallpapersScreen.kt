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
    onUnlock: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preparing by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        preparing = true
        scope.launch {
            val pics = withContext(Dispatchers.IO) {
                uris.mapIndexedNotNull { i, uri -> forTv(context, uri)?.let { "photo-${i + 1}.jpg" to it } }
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
        Body("For the Glass home screen. The newest one shows on your TV straight away.")
        when (s.installed) {
            false -> Note("The Glass home screen isn't on this TV yet. Set it up first: My TV › Home screen › Glass.")
            null -> Body("Checking the TV…")
            else -> Unit
        }
        s.busy?.let { InfoChip(Icons.Rounded.Wallpaper, it, color = Tidy.Grey, textColor = Tidy.Ink) }
        s.message?.let { InfoChip(Icons.Rounded.CheckCircle, it) }

        if (s.installed == true) {
            Text("On your TV (${s.names.size})", style = MaterialTheme.typography.titleMedium, color = Tidy.Ink)
            if (s.names.isEmpty()) {
                Body("None yet. Add one from your phone or from the free wallpapers below.")
            } else {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    s.names.forEachIndexed { i, name ->
                        Column(Modifier.width(168.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Thumb(s.thumbs[name], Modifier.fillMaxWidth())
                            if (i == 0) {
                                Text("Showing now", style = MaterialTheme.typography.labelMedium, color = Tidy.GreenInk)
                            } else {
                                TextLink("Show on TV", { if (ready) onUse(name) }, small = true)
                            }
                            TextLink("Remove", { if (ready) onDelete(name) }, color = Tidy.Muted, small = true)
                        }
                    }
                }
            }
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

        if (s.installed == true) {
            Text("Child lock", style = MaterialTheme.typography.titleMedium, color = Tidy.Ink)
            Body("Child lock hides Options and Settings on the TV's home screen. To open Options on the TV, hold ☰ Menu on the remote for 3 seconds (newer home screens also take 5 quick presses). If that does nothing on your remote, turn the lock off from here.")
            TextLink("Turn off child lock", { if (ready) onUnlock() })
        }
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
private fun forTv(context: android.content.Context, uri: Uri): ByteArray? = runCatching {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    val landscape = bounds.outWidth >= bounds.outHeight
    val maxW = if (landscape) 1920 else 1080
    val maxH = if (landscape) 1080 else 1920
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxW && bounds.outHeight / (sample * 2) >= maxH) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return@runCatching null
    val scale = minOf(1f, maxW / decoded.width.toFloat(), maxH / decoded.height.toFloat())
    val sized = if (scale < 1f) {
        Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt(), (decoded.height * scale).toInt(), true)
    } else decoded
    val out = ByteArrayOutputStream()
    sized.compress(Bitmap.CompressFormat.JPEG, 88, out)
    if (sized !== decoded) sized.recycle()
    decoded.recycle()
    out.toByteArray()
}.getOrNull()
