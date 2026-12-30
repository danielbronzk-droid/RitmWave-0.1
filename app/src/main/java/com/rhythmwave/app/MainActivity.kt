package com.rhythmwave.app

import android.content.Context
import android.net.Uri
import android.media.MediaExtractor
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.sqrt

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
    val context = androidx.compose.ui.platform.LocalContext.current
    var sensitivity by remember { mutableFloatStateOf(1f) }
    var localVideo by remember { mutableStateOf<Uri?>(null) }
    var waveSamples by remember { mutableStateOf<FloatArray>(floatArrayOf()) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var analyzing by remember { mutableStateOf(false) }
    var analysisMessage by remember { mutableStateOf("Выбери локальное видео") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) { }
            localVideo = uri
            waveSamples = floatArrayOf()
            positionMs = 0L
            durationMs = 0L
            analyzing = true
            analysisMessage = "Анализирую аудиодорожку…"
        }
    }

    LaunchedEffect(localVideo) {
        val uri = localVideo ?: return@LaunchedEffect
        analyzing = true
        analysisMessage = "Анализирую аудиодорожку…"
        val result = withContext(Dispatchers.IO) {
            try { analyzeAudio(context, uri) } catch (_: Exception) { floatArrayOf() }
        }
        waveSamples = result
        analyzing = false
        analysisMessage = if (result.isEmpty()) "Аудиодорожка не найдена или не поддерживается" else "Аудио проанализировано · " + result.size + " участков"
    }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Column(
            modifier = Modifier.fillMaxSize().background(Background).padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("RHYTHM WAVE", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
            Text("AUDIO VISUALIZER", color = Purple, fontSize = 11.sp, letterSpacing = 3.sp)
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { picker.launch(arrayOf("video/*")) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Purple)
            ) { Text(if (localVideo == null) "ВЫБРАТЬ ЛОКАЛЬНОЕ ВИДЕО" else "ВЫБРАТЬ ДРУГОЕ ВИДЕО") }

            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f).background(Color(0xFF15151E), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (localVideo != null) {
                    LocalVideoPlayer(
                        uri = localVideo!!,
                        modifier = Modifier.fillMaxSize(),
                        onPosition = { positionMs = it },
                        onDuration = { durationMs = it }
                    )
                } else {
                    Text("Здесь будет видео", color = Color(0xFF888899))
                }
            }

            Spacer(Modifier.height(12.dp))
            Text("AUDIO WAVEFORM", color = Color.White, fontWeight = FontWeight.SemiBold)
            Waveform(
                modifier = Modifier.fillMaxWidth().height(116.dp),
                samples = waveSamples,
                positionMs = positionMs,
                durationMs = durationMs,
                sensitivity = sensitivity
            )
            Text(
                analysisMessage,
                color = if (analyzing) Color(0xFFFFC66D) else Color(0xFF9994A5),
                fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))
            Text("ЧУВСТВИТЕЛЬНОСТЬ · СЛИЯНИЕ ПИКОВ", color = Color.White, modifier = Modifier.align(Alignment.Start), fontSize = 12.sp)
            Slider(value = sensitivity, onValueChange = { sensitivity = it }, valueRange = 0.4f..2.2f)
        }
    }
}

@Composable
private fun LocalVideoPlayer(
    uri: Uri,
    modifier: Modifier = Modifier,
    onPosition: (Long) -> Unit,
    onDuration: (Long) -> Unit
) {
    val latestPosition by rememberUpdatedState(onPosition)
    val latestDuration by rememberUpdatedState(onDuration)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            LocalVideoSurface(context).apply {
                load(uri, { latestPosition(it) }, { latestDuration(it) })
            }
        },
        update = { view ->
            if (view.currentUri != uri) view.load(uri, { latestPosition(it) }, { latestDuration(it) })
        },
        onRelease = { it.release() }
    )
}

private class LocalVideoSurface(context: Context) : FrameLayout(context) {
    var currentUri: Uri? = null
        private set
    private var player: MediaPlayer? = null
    private var holderCallback: SurfaceHolder.Callback? = null
    private val surface = SurfaceView(context)
    private val handler = Handler(Looper.getMainLooper())
    private var positionCallback: ((Long) -> Unit)? = null
    private val ticker = object : Runnable {
        override fun run() {
            val mp = player
            if (mp != null) {
                try { positionCallback?.invoke(mp.currentPosition.toLong()) } catch (_: Exception) { }
                if (mp.isPlaying) handler.postDelayed(this, 33L)
            }
        }
    }

    init { addView(surface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }

    fun load(uri: Uri, onPosition: (Long) -> Unit, onDuration: (Long) -> Unit) {
        release()
        currentUri = uri
        positionCallback = onPosition
        val media = MediaPlayer()
        player = media
        try {
            media.setDataSource(context, uri)
            media.setOnPreparedListener { mp ->
                onDuration(mp.duration.toLong())
                mp.start()
                handler.post(ticker)
            }
            media.setOnCompletionListener { onPosition(media.duration.toLong()) }
            media.setOnErrorListener { _, _, _ -> true }
            var prepared = false
            val callback = object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    if (!prepared && player === media) {
                        prepared = true
                        try {
                            media.setSurface(holder.surface)
                            media.prepareAsync()
                        } catch (_: Exception) { }
                    }
                }
                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
            }
            holderCallback = callback
            surface.holder.addCallback(callback)
            if (surface.holder.surface.isValid && !prepared) callback.surfaceCreated(surface.holder)
        } catch (_: Exception) { }
    }

    fun release() {
        handler.removeCallbacks(ticker)
        holderCallback?.let { surface.holder.removeCallback(it) }
        holderCallback = null
        try { player?.stop() } catch (_: Exception) { }
        try { player?.release() } catch (_: Exception) { }
        player = null
    }
}

private suspend fun analyzeAudio(context: Context, uri: Uri): FloatArray = withContext(Dispatchers.IO) {
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    val levels = ArrayList<Float>()
    try {
        extractor.setDataSource(context, uri, null)
        var audioTrack = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val candidate = extractor.getTrackFormat(i)
            val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) { audioTrack = i; format = candidate; break }
        }
        if (audioTrack < 0 || format == null) return@withContext floatArrayOf()
        extractor.selectTrack(audioTrack)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: return@withContext floatArrayOf()
        val codec = MediaCodec.createDecoderByType(mime)
        decoder = codec
        codec.configure(format, null, null, 0)
        codec.start()

        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
        var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
        var squareSum = 0.0
        var sampleCount = 0
        val samplesPerWindow = max(1, sampleRate * channels / 20)
        var maxLevel = 0f

        while (!outputDone) {
            if (!inputDone) {
                val inputIndex = codec.dequeueInputBuffer(10000)
                if (inputIndex >= 0) {
                    val input = codec.getInputBuffer(inputIndex)!!
                    input.clear()
                    val size = extractor.readSampleData(input, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }

            val outputIndex = codec.dequeueOutputBuffer(info, 10000)
            if (outputIndex >= 0) {
                val output = codec.getOutputBuffer(outputIndex)
                if (output != null && info.size > 0) {
                    output.order(ByteOrder.LITTLE_ENDIAN)
                    output.position(info.offset)
                    output.limit(info.offset + info.size)
                    val encoding = if (codec.outputFormat.containsKey("pcm-encoding"))
                        codec.outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) else android.media.AudioFormat.ENCODING_PCM_16BIT
                    if (encoding == android.media.AudioFormat.ENCODING_PCM_FLOAT) {
                        while (output.remaining() >= 4) {
                            val value = output.float.toDouble()
                            squareSum += value * value
                            sampleCount++
                            if (sampleCount >= samplesPerWindow) {
                                val rms = sqrt(squareSum / sampleCount).toFloat()
                                levels.add(rms); maxLevel = max(maxLevel, rms)
                                squareSum = 0.0; sampleCount = 0
                            }
                        }
                    } else {
                        while (output.remaining() >= 2) {
                            val value = output.short.toDouble() / 32768.0
                            squareSum += value * value
                            sampleCount++
                            if (sampleCount >= samplesPerWindow) {
                                val rms = sqrt(squareSum / sampleCount).toFloat()
                                levels.add(rms); maxLevel = max(maxLevel, rms)
                                squareSum = 0.0; sampleCount = 0
                            }
                        }
                    }
                }
                outputDone = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                codec.releaseOutputBuffer(outputIndex, false)
            } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val outFormat = codec.outputFormat
                if (outFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                if (outFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            }
        }
        if (sampleCount > 0) {
            val rms = sqrt(squareSum / sampleCount).toFloat()
            levels.add(rms); maxLevel = max(maxLevel, rms)
        }
        if (levels.isEmpty() || maxLevel <= 0.00001f) return@withContext FloatArray(levels.size)
        levels.map { (it / maxLevel.coerceAtLeast(0.0001f)).coerceIn(0f, 1f) }.toFloatArray()
    } finally {
        try { decoder?.stop() } catch (_: Exception) { }
        try { decoder?.release() } catch (_: Exception) { }
        extractor.release()
    }
}

@Composable
private fun Waveform(
    modifier: Modifier,
    samples: FloatArray,
    positionMs: Long,
    durationMs: Long,
    sensitivity: Float
) {
    // The playhead stays fixed in the middle. Past travels left; analyzed future stays right.
    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val smoothedProgress by animateFloatAsState(progress, tween(35), label = "video-progress")

    Canvas(modifier = modifier) {
        val baseline = size.height - 12.dp.toPx()
        val maxRise = size.height - 24.dp.toPx()
        val centerX = size.width * 0.5f
        val visibleMs = 8000f

        drawLine(
            color = Color(0xFF77717F),
            start = Offset(0f, baseline),
            end = Offset(size.width, baseline),
            strokeWidth = 1.4.dp.toPx()
        )

        if (samples.isEmpty() || durationMs <= 0L) return@Canvas

        val currentMs = smoothedProgress * durationMs
        val points = size.width.toInt().coerceAtLeast(2)
        val levels = FloatArray(points + 1)
        val mergeRadius = (((2.2f - sensitivity.coerceIn(0.4f, 2.2f)) / 1.8f) * 10f).toInt()

        // Gaussian blending: low sensitivity joins neighboring beats smoothly,
        // while high sensitivity keeps their individual shapes. No gain is applied.
        for (i in 0..points) {
            val x = size.width * i / points
            val timeMs = currentMs + (x / size.width - 0.5f) * visibleMs
            val samplePosition = timeMs / 50f
            if (samplePosition < 0f || samplePosition > samples.lastIndex.toFloat()) {
                levels[i] = 0f
                continue
            }
            val baseIndex = samplePosition.toInt()
            val fraction = samplePosition - baseIndex
            var total = 0f
            var weightTotal = 0f
            val sigma = (mergeRadius / 2.2f).coerceAtLeast(0.65f)
            for (offset in -mergeRadius..mergeRadius) {
                val index = (baseIndex + offset).coerceIn(0, samples.lastIndex)
                val distance = offset.toFloat() - fraction
                val weight = kotlin.math.exp(-(distance * distance) / (2f * sigma * sigma))
                total += samples[index] * weight
                weightTotal += weight
            }
            levels[i] = if (weightTotal > 0f) (total / weightTotal).coerceIn(0f, 1f) else 0f
        }

        // If a maximum-level plateau lasts a while, add a small deterministic dip.
        // Dip locations are stable while scrolling and are at least 3 seconds apart.
        val dipIntervalMs = 3000L
        val dipWidthMs = 180L
        val dipDepth = 0.24f
        for (i in 0..points) {
            val x = size.width * i / points
            val timeMs = (currentMs + (x / size.width - 0.5f) * visibleMs).toLong()
            if (timeMs < 0L || timeMs >= durationMs) continue
            val sampleIndex = (timeMs / 50L).toInt().coerceIn(0, samples.lastIndex)
            val isLongMaximum = samples[sampleIndex] >= 0.94f &&
                (sampleIndex > 0 && samples[sampleIndex - 1] >= 0.94f) &&
                (sampleIndex < samples.lastIndex && samples[sampleIndex + 1] >= 0.94f)
            if (isLongMaximum) {
                val bucket = timeMs / dipIntervalMs
                val phase = ((bucket * 1103515245L + 12345L) ushr 16) % 2200L
                val dipCenter = bucket * dipIntervalMs + 400L + phase
                val distance = kotlin.math.abs(timeMs - dipCenter).toFloat()
                if (distance < dipWidthMs / 2f) {
                    val fade = 1f - distance / (dipWidthMs / 2f)
                    levels[i] = (levels[i] * (1f - dipDepth * fade)).coerceIn(0f, 1f)
                }
            }
        }

        // Catmull-Rom style cubic segments create rounded, continuous peaks.
        val path = Path()
        path.moveTo(0f, baseline)
        path.lineTo(0f, baseline - levels[0] * maxRise)
        for (i in 0 until points) {
            val x0 = size.width * i / points
            val x1 = size.width * (i + 1) / points
            val span = x1 - x0
            val y0 = baseline - levels[i] * maxRise
            val y1 = baseline - levels[i + 1] * maxRise
            val prev = baseline - levels[(i - 1).coerceAtLeast(0)] * maxRise
            val next = baseline - levels[(i + 2).coerceAtMost(points)] * maxRise
            val c1y = y0 + (y1 - prev) / 6f
            val c2y = y1 - (next - y0) / 6f
            path.cubicTo(
                x0 + span / 3f, c1y,
                x0 + span * 2f / 3f, c2y,
                x1, y1
            )
        }
        path.lineTo(size.width, baseline)

        drawPath(
            path,
            color = Purple.copy(alpha = 0.20f),
            style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round)
        )
        drawPath(
            path,
            color = Purple,
            style = Stroke(width = 2.8.dp.toPx(), cap = StrokeCap.Round)
        )

        val centerIndex = (points / 2).coerceIn(0, levels.lastIndex)
        val markerY = baseline - levels[centerIndex] * maxRise
        drawCircle(
            color = Color.White.copy(alpha = 0.92f),
            radius = 5.2.dp.toPx(),
            center = Offset(centerX, markerY),
            style = Stroke(width = 1.5.dp.toPx())
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.12f),
            radius = 2.dp.toPx(),
            center = Offset(centerX, markerY)
        )
    }
}
