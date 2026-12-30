package com.rhythmwave.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.PI
import kotlin.math.sin

private val Background = Color(0xFF08080D)
private val Purple = Color(0xFF9B6BFF)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { RhythmWaveScreen() }
    }
}

@Composable
private fun RhythmWaveScreen() {
    val context = LocalContext.current
    var sensitivity by remember { mutableFloatStateOf(0.65f) }
    var speed by remember { mutableFloatStateOf(0.55f) }
    var playing by remember { mutableStateOf(true) }
    var youtubeUrl by remember { mutableStateOf("") }
    var videoId by remember { mutableStateOf<String?>(null) }
    var localVideo by remember { mutableStateOf<Uri?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) { }
            localVideo = uri
            videoId = null
            error = null
        }
    }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Column(
            modifier = Modifier.fillMaxSize().background(Background)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("RHYTHM WAVE", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
            Text("MUSIC VISUALIZER", color = Purple, fontSize = 11.sp, letterSpacing = 3.sp)
            Spacer(Modifier.height(10.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { videoPicker.launch(arrayOf("video/*")) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Purple)
                ) { Text("МОЁ ВИДЕО") }
                OutlinedButton(
                    onClick = { localVideo = null; videoId = null; error = null },
                    modifier = Modifier.weight(1f)
                ) { Text("YOUTUBE") }
            }

            OutlinedTextField(
                value = youtubeUrl,
                onValueChange = { youtubeUrl = it; error = null },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Ссылка на YouTube") },
                placeholder = { Text("https://youtu.be/...") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Purple, focusedLabelColor = Purple, cursorColor = Purple
                )
            )
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = {
                    val id = extractYoutubeId(youtubeUrl)
                    if (id == null) error = "Не удалось распознать ссылку."
                    else { videoId = id; localVideo = null; error = null }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Purple)
            ) { Text("ОТКРЫТЬ YOUTUBE") }
            if (error != null) Text(error!!, color = Color(0xFFFF8A80), fontSize = 12.sp)

            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f)
                    .background(Color(0xFF15151E), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                when {
                    localVideo != null -> LocalVideoPlayer(localVideo!!, Modifier.fillMaxSize())
                    videoId != null -> YoutubePlayer(videoId!!, Modifier.fillMaxSize())
                    else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("VIDEO PLAYER", color = Color(0xFF77778A), fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        Text("Выбери видео или вставь ссылку", color = Color.White, fontSize = 14.sp)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text("LIVE WAVE", color = Color.White, fontWeight = FontWeight.SemiBold)
            Waveform(Modifier.fillMaxWidth().height(70.dp), speed, sensitivity, playing)
            Text("Bass sensitivity", color = Color.White, modifier = Modifier.align(Alignment.Start), fontSize = 12.sp)
            Slider(value = sensitivity, onValueChange = { sensitivity = it }, valueRange = 0.1f..1.5f)
            Text("Wave speed", color = Color.White, modifier = Modifier.align(Alignment.Start), fontSize = 12.sp)
            Slider(value = speed, onValueChange = { speed = it }, valueRange = 0.1f..1.5f)
            Button(
                onClick = { playing = !playing },
                colors = ButtonDefaults.buttonColors(containerColor = Purple),
                modifier = Modifier.fillMaxWidth().height(44.dp)
            ) { Text(if (playing) "PAUSE WAVE" else "RESUME WAVE", color = Color.White) }
        }
    }
}

private fun extractYoutubeId(raw: String): String? {
    return try {
        val uri = Uri.parse(raw.trim())
        val host = uri.host?.lowercase() ?: return null
        if (host != "youtu.be" && !host.endsWith(".youtube.com") && host != "youtube.com") return null
        val id = when {
            host == "youtu.be" -> uri.pathSegments.firstOrNull()
            else -> uri.getQueryParameter("v") ?: run {
                val parts = uri.pathSegments
                if (parts.size >= 2 && parts[0] in listOf("embed", "shorts", "live")) parts[1] else null
            }
        }
        id?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) }
    } catch (_: Exception) { null }
}

@Composable
private fun LocalVideoPlayer(uri: Uri, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            VideoView(context).apply {
                val controller = MediaController(context)
                controller.setAnchorView(this)
                setMediaController(controller)
                setOnPreparedListener { player ->
                    player.isLooping = false
                    start()
                }
                setVideoURI(uri)
            }
        },
        update = { view ->
            if (view.tag != uri.toString()) {
                view.tag = uri.toString()
                view.setOnPreparedListener { player -> player.isLooping = false; view.start() }
                view.setVideoURI(uri)
            }
        }
    )
}

@Composable
private fun YoutubePlayer(videoId: String, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.loadsImagesAutomatically = true
                settings.mediaPlaybackRequiresUserGesture = true
                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                settings.mediaPlaybackRequiresUserGesture = false
                settings.setSupportMultipleWindows(true)
                setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
                webChromeClient = WebChromeClient()
                webViewClient = WebViewClient()
                val cookies = android.webkit.CookieManager.getInstance()
                cookies.setAcceptCookie(true)
                cookies.setAcceptThirdPartyCookies(this, true)
                setBackgroundColor(android.graphics.Color.BLACK)
            }
        },
        update = { webView ->
            if (webView.tag != videoId) {
                webView.tag = videoId
                val embedUrl = "https://www.youtube.com/embed/$videoId?rel=0&enablejsapi=1"
                webView.loadUrl(embedUrl, mapOf("Referer" to "https://rhythmwave.app/"))
            }
        }
    )
}

@Composable
private fun Waveform(modifier: Modifier, speed: Float, sensitivity: Float, playing: Boolean) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween((4200 / speed.coerceAtLeast(0.1f)).toInt(), easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )
    Canvas(modifier = modifier) {
        val centerY = size.height / 2f
        val path = Path()
        val amplitude = size.height * 0.25f * sensitivity
        val pulse = if (playing) 1f else 0.12f
        val steps = (size.width * 3f).toInt().coerceAtLeast(2)
        for (i in 0..steps) {
            val x = size.width * i / steps
            val progress = i.toFloat() / steps
            val angle = progress * 5.0f * 2f * PI.toFloat() + phase
            val y = centerY + (sin(angle) + 0.08f * sin(angle * 2f + 0.35f)) * amplitude * pulse
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawLine(Color(0xFF45404F), androidx.compose.ui.geometry.Offset(0f, centerY), androidx.compose.ui.geometry.Offset(size.width, centerY), 1.dp.toPx())
        drawPath(path, Purple.copy(alpha = 0.20f), style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round))
        drawPath(path, Purple, style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round))
    }
}
