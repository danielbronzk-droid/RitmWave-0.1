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
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.ui.graphics.lerp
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
    val activity = context as? ComponentActivity
    var sensitivity by remember { mutableFloatStateOf(1f) }
    var playlist by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var currentIndex by remember { mutableIntStateOf(0) }
    val localVideo = playlist.getOrNull(currentIndex)
    var waveSamples by remember { mutableStateOf<FloatArray>(floatArrayOf()) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var analyzing by remember { mutableStateOf(false) }
    var analysisMessage by remember { mutableStateOf("Выбери видео") }
    var analysisReady by remember { mutableStateOf(false) }
    var landscape by remember { mutableStateOf(false) }
    var userPaused by remember { mutableStateOf(false) }
    var seekRequestMs by remember { mutableLongStateOf(-1L) }
    var seekTargetMs by remember { mutableLongStateOf(0L) }
    var isSeeking by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var overdriveChance by remember { mutableFloatStateOf(25f) }
    var overdriveFrequency by remember { mutableFloatStateOf(0.8f) }
    var overdrivePositiveMs by remember { mutableFloatStateOf(400f) }
    var overdriveZeroMs by remember { mutableFloatStateOf(400f) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) {
            playlist = uris
            currentIndex = 0
            waveSamples = floatArrayOf()
            positionMs = 0L
            durationMs = 0L
            analysisReady = false
            userPaused = false
        }
    }

    LaunchedEffect(localVideo) {
        val uri = localVideo ?: return@LaunchedEffect
        analyzing = true
        analysisReady = false
        positionMs = 0L
        durationMs = 0L
        waveSamples = floatArrayOf()
        analysisMessage = "Несмей вытаскивать и сиди смирно"
        val result = withContext(Dispatchers.IO) {
            try { analyzeAudio(context, uri) } catch (_: Exception) { floatArrayOf() }
        }
        waveSamples = result
        analyzing = false
        analysisReady = true
        analysisMessage = if (result.isEmpty()) "Аудиодорожка не найдена или не поддерживается" else "Аудио проанализировано · " + result.size + " участков"
    }

    DisposableEffect(landscape, activity) {
        val previous = activity?.requestedOrientation
        activity?.requestedOrientation = if (landscape)
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose {
            if (previous != null) activity.requestedOrientation = previous
        }
    }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Column(
            modifier = Modifier.fillMaxSize().background(Background).padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("RHYTHM WAVE", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("AUDIO VISUALIZER", color = Purple, fontSize = 10.sp, letterSpacing = 3.sp)
                }
                TextButton(onClick = { landscape = !landscape }) {
                    Text(if (landscape) "ПОВЕРНУТЬ ↕" else "ПОВЕРНУТЬ ↔", color = Purple)
                }
            }
            Button(
                onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Purple)
            ) { Text(if (playlist.isEmpty()) "ВЫБРАТЬ ВИДЕО" else "ВЫБРАТЬ ВИДЕО · ${playlist.size}") }

            Box(
                modifier = Modifier.fillMaxWidth().weight(1f).background(Color(0xFF15151E), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (localVideo != null) {
                    LocalVideoPlayer(
                        uri = localVideo,
                        playWhenReady = analysisReady && !userPaused,
                        seekRequestMs = seekRequestMs,
                        modifier = Modifier.fillMaxSize(),
                        onPosition = { positionMs = it },
                        onDuration = { durationMs = it },
                        onCompleted = {
                            if (currentIndex < playlist.lastIndex) {
                                analysisReady = false
                                userPaused = false
                                currentIndex += 1
                            }
                        }
                    )
                    // Waveform is drawn over the video near its lower edge, as in the reference.
                    Waveform(
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(if (landscape) 92.dp else 104.dp)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        samples = waveSamples,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        sensitivity = sensitivity,
                        overdriveChance = overdriveChance,
                        overdriveFrequency = overdriveFrequency,
                        overdrivePositiveMs = overdrivePositiveMs,
                        overdriveZeroMs = overdriveZeroMs
                    )
                    if (analyzing) {
                        Surface(
                            modifier = Modifier.align(Alignment.Center),
                            color = Color(0xCC101018),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Несмей вытаскивать и сиди смирно", color = Color.White, modifier = Modifier.padding(14.dp))
                        }
                    }
                } else {
                    Text("Здесь будет видео", color = Color(0xFF888899))
                }
            }

            if (localVideo != null && !analyzing) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { userPaused = !userPaused }) {
                        Text(if (userPaused) "▶ ПРОДОЛЖИТЬ" else "Ⅱ ПАУЗА", color = Purple)
                    }
                    TextButton(onClick = { seekRequestMs = (positionMs - 10000L).coerceAtLeast(0L) }) {
                        Text("−10с", color = Color.White)
                    }
                    TextButton(onClick = { seekRequestMs = (positionMs + 10000L).coerceAtMost(durationMs) }) {
                        Text("+10с", color = Color.White)
                    }
                }
                Slider(
                    value = (if (isSeeking) seekTargetMs else positionMs).toFloat().coerceIn(0f, durationMs.coerceAtLeast(1L).toFloat()),
                    onValueChange = { isSeeking = true; seekTargetMs = it.toLong() },
                    onValueChangeFinished = {
                        seekRequestMs = seekTargetMs
                        positionMs = seekTargetMs
                        isSeeking = false
                    },
                    valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat()
                )
            }

            Text(
                if (playlist.isNotEmpty()) "Видео ${currentIndex + 1} из ${playlist.size} · $analysisMessage" else analysisMessage,
                color = if (analyzing) Color(0xFFFFC66D) else Color(0xFF9994A5),
                fontSize = 11.sp
            )
            TabRow(selectedTabIndex = selectedTab, containerColor = Background, contentColor = Purple) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("ВОЛНА") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("OVERDRIVE") })
            }
            if (selectedTab == 0) {
                Text("ЧУВСТВИТЕЛЬНОСТЬ · СЛИЯНИЕ ПИКОВ", color = Color.White, modifier = Modifier.align(Alignment.Start), fontSize = 12.sp)
                Slider(value = sensitivity, onValueChange = { sensitivity = it }, valueRange = 0.4f..2.2f)
                Text("25% пульсаций — отрицательные", color = Color(0xFFAAA4B8), fontSize = 11.sp)
            } else {
                Text("Шанс запуска: " + overdriveChance.toInt() + "%", color = Color.White, fontSize = 12.sp)
                Slider(value = overdriveChance, onValueChange = { overdriveChance = it }, valueRange = 0f..100f)
                Text("Частота цикла: " + overdriveFrequency + " сек", color = Color.White, fontSize = 12.sp)
                Slider(value = overdriveFrequency, onValueChange = { overdriveFrequency = it }, valueRange = 0.3f..2.5f)
                Text("Длительность максимума: " + overdrivePositiveMs.toInt() + " мс", color = Color.White, fontSize = 12.sp)
                Slider(value = overdrivePositiveMs, onValueChange = { overdrivePositiveMs = it }, valueRange = 100f..1400f)
                Text("Длительность нуля: " + overdriveZeroMs.toInt() + " мс", color = Color.White, fontSize = 12.sp)
                Slider(value = overdriveZeroMs, onValueChange = { overdriveZeroMs = it }, valueRange = 100f..1400f)
                Text("Overdrive длится 30 секунд; яркость пульсирует мягко, без резкого мигания.", color = Color(0xFFAAA4B8), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun LocalVideoPlayer(
    uri: Uri,
    playWhenReady: Boolean,
    seekRequestMs: Long,
    modifier: Modifier = Modifier,
    onPosition: (Long) -> Unit,
    onDuration: (Long) -> Unit,
    onCompleted: () -> Unit
) {
    val latestPosition by rememberUpdatedState(onPosition)
    val latestDuration by rememberUpdatedState(onDuration)
    val latestCompleted by rememberUpdatedState(onCompleted)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            LocalVideoSurface(context).apply {
                load(uri, playWhenReady, { latestPosition(it) }, { latestDuration(it) }, { latestCompleted() })
            }
        },
        update = { view ->
            if (view.currentUri != uri) {
                view.load(uri, playWhenReady, { latestPosition(it) }, { latestDuration(it) }, { latestCompleted() })
            } else {
                view.setPlaybackEnabled(playWhenReady)
                if (seekRequestMs >= 0L) view.seekTo(seekRequestMs)
            }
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
    private var completionCallback: (() -> Unit)? = null
    private var playbackEnabled = false
    private var prepared = false
    private var lastSeekRequestMs = -1L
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

    fun seekTo(positionMs: Long) {
        if (!prepared || positionMs == lastSeekRequestMs) return
        lastSeekRequestMs = positionMs
        try { player?.seekTo(positionMs.coerceIn(0L, (player?.duration ?: 0).toLong()).toInt()) } catch (_: Exception) { }
    }

    fun setPlaybackEnabled(enabled: Boolean) {
        playbackEnabled = enabled
        val mp = player ?: return
        if (!prepared) return
        try {
            if (enabled && !mp.isPlaying) {
                mp.start()
                handler.removeCallbacks(ticker)
                handler.post(ticker)
            } else if (!enabled && mp.isPlaying) {
                mp.pause()
                handler.removeCallbacks(ticker)
            }
        } catch (_: Exception) { }
    }

    fun load(uri: Uri, shouldPlay: Boolean, onPosition: (Long) -> Unit, onDuration: (Long) -> Unit, onCompleted: () -> Unit) {
        release()
        currentUri = uri
        positionCallback = onPosition
        completionCallback = onCompleted
        playbackEnabled = shouldPlay
        val media = MediaPlayer()
        player = media
        try {
            media.setDataSource(context, uri)
            media.setOnPreparedListener { mp ->
                prepared = true
                onDuration(mp.duration.toLong())
                if (playbackEnabled) {
                    mp.start()
                    handler.post(ticker)
                }
            }
            media.setOnCompletionListener {
                onPosition(media.duration.toLong())
                completionCallback?.invoke()
            }
            media.setOnErrorListener { _, _, _ -> true }
            var surfaceReady = false
            val callback = object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    if (!surfaceReady && player === media) {
                        surfaceReady = true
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
            if (surface.holder.surface.isValid && !surfaceReady) callback.surfaceCreated(surface.holder)
        } catch (_: Exception) { }
    }

    fun release() {
        handler.removeCallbacks(ticker)
        holderCallback?.let { surface.holder.removeCallback(it) }
        holderCallback = null
        prepared = false
        lastSeekRequestMs = -1L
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
    sensitivity: Float,
    overdriveChance: Float,
    overdriveFrequency: Float,
    overdrivePositiveMs: Float,
    overdriveZeroMs: Float
) {
    // The playhead stays fixed in the middle. Past travels left; analyzed future stays right.
    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val smoothedProgress by animateFloatAsState(progress, tween(35), label = "video-progress")

    Canvas(modifier = modifier) {
        val baseline = size.height - 12.dp.toPx()
        val maxRise = size.height - 24.dp.toPx()
        val centerX = size.width * 0.5f
        val visibleMs = 8000f

        // Upper and lower guides show the waveform's maximum and minimum limits.
        val guideColor = Color(0xFF77717F).copy(alpha = 0.72f)
        drawLine(
            color = guideColor,
            start = Offset(0f, baseline - maxRise),
            end = Offset(size.width, baseline - maxRise),
            strokeWidth = 1.2.dp.toPx()
        )
        drawLine(
            color = guideColor,
            start = Offset(0f, baseline),
            end = Offset(size.width, baseline),
            strokeWidth = 1.2.dp.toPx()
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

        // Replace sharp downward spikes with smooth positive accents reaching full amplitude.
        data class WaveAccent(val centerMs: Long, val widthMs: Long, val negative: Boolean)
        val accents = ArrayList<WaveAccent>()
        var nextAccent = 0L
        var seed = 0x4D595DF4L
        while (nextAccent < durationMs + 8000L) {
            seed = (seed * 1664525L + 1013904223L) and 0x7FFFFFFFL
            nextAccent += 3000L + (seed % 4001L)
            seed = (seed * 1664525L + 1013904223L) and 0x7FFFFFFFL
            accents.add(WaveAccent(nextAccent, 500L + (seed % 1501L), (seed % 100L) < 25L))
        }
        for (i in 0..points) {
            val x = size.width * i / points
            val timeMs = (currentMs + (x / size.width - 0.5f) * visibleMs).toLong()
            val accent = accents.firstOrNull { kotlin.math.abs(timeMs - it.centerMs) <= it.widthMs / 2L } ?: continue
            val normalized = (kotlin.math.abs(timeMs - accent.centerMs).toFloat() / (accent.widthMs / 2f)).coerceIn(0f, 1f)
            val bump = 0.5f + 0.5f * kotlin.math.cos(normalized * Math.PI).toFloat()
            if (accent.negative) levels[i] *= (1f - bump) else levels[i] = max(levels[i], bump)
        }

        // One 30-second Overdrive event at most once per track.
        val trackSeed = (durationMs * 31L + samples.size * 17L) and 0x7FFFFFFFL
        val eventOccurs = (trackSeed % 10000L) < (overdriveChance.coerceIn(0f, 100f) * 100f).toLong()
        val eventStart = if (durationMs > 32000L) 1000L + (trackSeed % (durationMs - 31000L).coerceAtLeast(1L)) else -1L
        if (eventOccurs && eventStart >= 0L && currentMs < eventStart + 30000L && currentMs + visibleMs > eventStart) {
            val cycleMs = (overdriveFrequency.coerceIn(0.3f, 2.5f) * 1000f).toLong().coerceAtLeast(300L)
            // Keep both slopes long enough to look fluid. The two hold durations
            // are proportionally fitted into whatever time remains in the cycle.
            val transitionMs = minOf(cycleMs / 2L, maxOf(120L, cycleMs / 4L))
            val availableHoldMs = (cycleMs - transitionMs * 2L).coerceAtLeast(0L)
            val requestedHolds = overdrivePositiveMs.toLong().coerceAtLeast(0L) + overdriveZeroMs.toLong().coerceAtLeast(0L)
            val holdScale = if (requestedHolds > availableHoldMs) availableHoldMs.toFloat() / requestedHolds.coerceAtLeast(1L).toFloat() else 1f
            val positiveHold = (overdrivePositiveMs.toLong().coerceAtLeast(0L) * holdScale).toLong()
            val zeroHold = (overdriveZeroMs.toLong().coerceAtLeast(0L) * holdScale).toLong()
            val upEnd = transitionMs
            val maxEnd = upEnd + positiveHold
            val downEnd = maxEnd + transitionMs
            for (i in 0..points) {
                val x = size.width * i / points
                val timeMs = (currentMs + (x / size.width - 0.5f) * visibleMs).toLong()
                if (timeMs < eventStart || timeMs >= eventStart + 30000L) continue
                val phase = (timeMs - eventStart) % cycleMs
                val envelope = when {
                    phase < upEnd -> 0.5f - 0.5f * kotlin.math.cos((phase.toFloat() / transitionMs) * Math.PI).toFloat()
                    phase < maxEnd -> 1f
                    phase < downEnd -> 0.5f + 0.5f * kotlin.math.cos(((phase - maxEnd).toFloat() / transitionMs) * Math.PI).toFloat()
                    else -> 0f
                }
                // Overdrive completely replaces the audio level: it always travels
                // between zero and full amplitude, independent of the soundtrack.
                levels[i] = envelope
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

        val overdriveActive = eventOccurs && eventStart >= 0L && currentMs >= eventStart && currentMs < eventStart + 30000L
        val cycleForPulse = (overdriveFrequency * 1000f).toLong().coerceAtLeast(300L)
        val pulsePhase = if (overdriveActive) ((currentMs - eventStart) % cycleForPulse).toFloat() / cycleForPulse else 0f
        // Vivid colors blend continuously rather than strobing abruptly.
        val palette = listOf(
            Color(0xFFFF315B), Color(0xFFFF8A24), Color(0xFFFFE34D),
            Color(0xFF42F58D), Color(0xFF24D9FF), Color(0xFF477BFF),
            Color(0xFFB44CFF), Color(0xFFFF4FC8)
        )
        val colorPosition = if (overdriveActive) ((currentMs - eventStart) / 650L).toFloat() else 0f
        val paletteIndex = kotlin.math.floor(colorPosition).toInt().mod(palette.size)
        val colorBlend = if (overdriveActive) (colorPosition - kotlin.math.floor(colorPosition)).coerceIn(0f, 1f) else 0f
        val waveColor = if (overdriveActive) lerp(palette[paletteIndex], palette[(paletteIndex + 1) % palette.size], colorBlend) else Purple
        val pulseAlpha = if (overdriveActive) 0.78f + 0.22f * (0.5f + 0.5f * kotlin.math.sin(pulsePhase * 2f * Math.PI).toFloat()) else 1f
        drawPath(
            path,
            color = waveColor.copy(alpha = 0.32f * pulseAlpha),
            style = Stroke(width = 12.dp.toPx(), cap = StrokeCap.Round)
        )
        drawPath(
            path,
            color = waveColor.copy(alpha = pulseAlpha),
            style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
        )

        val centerIndex = (points / 2).coerceIn(0, levels.lastIndex)
        val markerY = baseline - levels[centerIndex] * maxRise
        drawCircle(
            color = if (overdriveActive) waveColor else Color.White.copy(alpha = 0.92f),
            radius = 5.2.dp.toPx(),
            center = Offset(centerX, markerY),
            style = Stroke(width = 1.8.dp.toPx())
        )
        drawCircle(
            color = waveColor.copy(alpha = if (overdriveActive) 0.35f else 0.12f),
            radius = 2.5.dp.toPx(),
            center = Offset(centerX, markerY)
        )
    }
}
