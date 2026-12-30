package com.rhythmwave.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.audiofx.Visualizer
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.PI
import kotlin.math.pow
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
    var playing by remember { mutableStateOf(true) }
    var localVideo by remember { mutableStateOf<Uri?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var audioLevel by remember { mutableFloatStateOf(0f) }
    var hasAudioPermission by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }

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
            audioLevel = 0f
            error = null
        }
    }

    val audioPermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPermission = granted
        videoPicker.launch(arrayOf("video/*"))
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

            Button(
                onClick = {
                    if (hasAudioPermission) videoPicker.launch(arrayOf("video/*"))
                    else audioPermission.launch(Manifest.permission.RECORD_AUDIO)
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Purple)
            ) { Text(if (localVideo == null) "ВЫБРАТЬ ЛОКАЛЬНОЕ ВИДЕО" else "ВЫБРАТЬ ДРУГОЕ ВИДЕО") }

            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f)
                    .background(Color(0xFF15151E), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                when {
                    localVideo != null -> LocalVideoPlayer(localVideo!!, Modifier.fillMaxSize(), hasAudioPermission) { audioLevel = it }
                    else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("VIDEO PLAYER", color = Color(0xFF77778A), fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        Text("Выбери видео или вставь ссылку", color = Color.White, fontSize = 14.sp)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text("LIVE WAVE", color = Color.White, fontWeight = FontWeight.SemiBold)
            Waveform(Modifier.fillMaxWidth().height(86.dp), sensitivity, playing, audioLevel)
            Text("AUDIO SENSITIVITY", color = Color.White, modifier = Modifier.align(Alignment.Start), fontSize = 12.sp)
            Slider(value = sensitivity, onValueChange = { sensitivity = it }, valueRange = 0.3f..2.5f)
            Button(
                onClick = { playing = !playing },
                colors = ButtonDefaults.buttonColors(containerColor = Purple),
                modifier = Modifier.fillMaxWidth().height(44.dp)
            ) { Text(if (playing) "PAUSE WAVE" else "RESUME WAVE", color = Color.White) }
        }
    }
}

@Composable
private fun LocalVideoPlayer(uri: Uri, modifier: Modifier = Modifier, captureAudio: Boolean, onAudioLevel: (Float) -> Unit) {
    val latestCallback by rememberUpdatedState(onAudioLevel)
    AndroidView(
        modifier = modifier,
        factory = { context -> LocalVideoSurface(context).apply { load(uri, captureAudio) { latestCallback(it) } } },
        update = { view -> if (view.currentUri != uri) view.load(uri, captureAudio) { latestCallback(it) } },
        onRelease = { it.release() }
    )
}

private class LocalVideoSurface(context: android.content.Context) : FrameLayout(context) {
    var currentUri: Uri? = null
        private set
    private var player: MediaPlayer? = null
    private var visualizer: Visualizer? = null
    private var holderCallback: SurfaceHolder.Callback? = null
    private val videoSurface = SurfaceView(context)

    init { addView(videoSurface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }

    fun load(uri: Uri, captureAudio: Boolean, onLevel: (Float) -> Unit) {
        release()
        currentUri = uri
        val media = MediaPlayer()
        player = media
        media.setOnPreparedListener { mp ->
            if (captureAudio) {
                try {
                    val effect = Visualizer(mp.audioSessionId)
                    effect.captureSize = Visualizer.getCaptureSizeRange()[1]
                    effect.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                        override fun onWaveFormDataCapture(v: Visualizer, data: ByteArray, samplingRate: Int) {
                            var sum = 0.0
                            for (sample in data) { val n = (sample.toInt() and 0xFF) - 128; sum += n * n }
                            val rms = kotlin.math.sqrt(sum / data.size.coerceAtLeast(1)).toFloat()
                            val activity = ((rms - 4.5f) / 42f).coerceIn(0f, 1f)
                            onLevel(activity)
                        }
                        override fun onFftDataCapture(v: Visualizer, data: ByteArray, samplingRate: Int) = Unit
                    }, Visualizer.getMaxCaptureRate() / 2, true, false)
                    effect.enabled = true
                    visualizer = effect
                } catch (_: Exception) { onLevel(0f) }
            } else onLevel(0f)
            mp.start()
        }
        media.setOnErrorListener { _, _, _ -> onLevel(0f); true }
        try {
            media.setDataSource(context, uri)
            media.isLooping = false
            var prepared = false
            val callback = object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    if (!prepared && player === media) {
                        prepared = true
                        try {
                            media.setSurface(holder.surface)
                            media.prepareAsync()
                        } catch (_: Exception) { onLevel(0f) }
                    }
                }
                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
            }
            holderCallback = callback
            videoSurface.holder.addCallback(callback)
            if (videoSurface.holder.surface.isValid && !prepared) callback.surfaceCreated(videoSurface.holder)
        } catch (_: Exception) { onLevel(0f) }
    }

    fun release() {
        holderCallback?.let { videoSurface.holder.removeCallback(it) }
        holderCallback = null
        try { visualizer?.enabled = false } catch (_: Exception) { }
        try { visualizer?.release() } catch (_: Exception) { }
        visualizer = null
        try { player?.stop() } catch (_: Exception) { }
        try { player?.release() } catch (_: Exception) { }
        player = null
    }
}

@Composable
private fun Waveform(modifier: Modifier, sensitivity: Float, playing: Boolean, audioLevel: Float) {
    val transition = rememberInfiniteTransition(label = "traveling-pulses")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )
    val smoothLevel by animateFloatAsState(
        targetValue = audioLevel.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 90),
        label = "audio-level"
    )

    Canvas(modifier = modifier) {
        val baseline = size.height - 5.dp.toPx()
        val maxRise = size.height - 12.dp.toPx()
        val level = if (playing) smoothLevel else 0f
        val peakHeight = maxRise * level * sensitivity.coerceIn(0.3f, 2.5f) / 1.8f
        val path = Path()
        val steps = (size.width * 2.5f).toInt().coerceAtLeast(2)
        val pulseCount = 4.0f

        for (i in 0..steps) {
            val x = size.width * i / steps
            val progress = i.toFloat() / steps
            // Positive rounded lobes travel left-to-right; the full pattern is visible ahead.
            val moving = (0.5f + 0.5f * sin(progress * pulseCount * 2f * PI.toFloat() - phase))
                .coerceIn(0f, 1f)
            val roundedPulse = moving.pow(2.4f)
            val y = baseline - peakHeight * roundedPulse
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }

        drawLine(
            Color(0xFF45404F),
            androidx.compose.ui.geometry.Offset(0f, baseline),
            androidx.compose.ui.geometry.Offset(size.width, baseline),
            1.dp.toPx()
        )
        drawPath(path, Purple.copy(alpha = 0.22f), style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round))
        drawPath(path, Purple, style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round))
    }
}
