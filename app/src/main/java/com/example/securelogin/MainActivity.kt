package com.example.securelogin

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.securelogin.ui.theme.Bg
import com.example.securelogin.ui.theme.Indigo
import com.example.securelogin.ui.theme.Ink
import com.example.securelogin.ui.theme.LockedSoft
import com.example.securelogin.ui.theme.Muted
import com.example.securelogin.ui.theme.Outline
import com.example.securelogin.ui.theme.SecureLoginTheme
import com.example.securelogin.ui.theme.Success
import com.example.securelogin.ui.theme.SuccessSoft
import com.example.securelogin.ui.theme.Track
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import java.time.LocalTime
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.delay

/** Pure detection rules, kept apart so they can be unit-tested. Tune the constants on a real phone. */
object Unlock {
    const val DASH_MS = 600L        // light pulse longer than this = dash
    const val LIGHT_ON = 1.6f       // flash = brighter than 1.6× the room. Lower = easier in bright rooms
    const val LIGHT_OFF = 1.3f      // flash over = back under 1.3× the room (gap avoids flicker)
    const val MIN_PULSE_MS = 80L    // shorter blips are sensor noise, not a dot
    const val DOG_CONFIDENCE = 0.6f // ML Kit "Dog" label score needed
    const val FREEFALL_G = 2f       // m/s² — below this the phone is weightless (in the air)
    const val FREEFALL_MS = 150L    // this long weightless = a real toss, not a jolt (~10 cm up)

    /** SOS = ··· ––– ··· as light-pulse durations in ms. */
    fun isSos(pulses: List<Long>) = morse(pulses.takeLast(9)) == "...---..."
    fun morse(pulses: List<Long>) = pulses.joinToString("") { if (it < DASH_MS) "." else "-" }

    /** Pitch by autocorrelation, 80–1000 Hz. Returns 0 when too quiet. */
    fun pitchHz(s: ShortArray, n: Int, rate: Int): Float {
        var energy = 0.0
        for (i in 0 until n) energy += s[i] * s[i].toDouble()
        if (sqrt(energy / n) < 500) return 0f
        var best = 0
        var bestC = 0.0
        for (lag in rate / 1000..rate / 80) {
            var c = 0.0
            for (i in 0 until n - lag) c += s[i] * s[i + lag].toDouble()
            if (c > bestC) { bestC = c; best = lag }
        }
        return if (best == 0) 0f else rate.toFloat() / best
    }

    const val A_TOLERANCE = 0.08f   // ±8% ≈ G#..A# — wider = easier
    const val HUM_FRAMES = 10       // ~1 s of "A" in total (each frame ≈ 93 ms)

    /** Note A in either octave a person can hum: 202–238 Hz or 405–475 Hz. */
    fun isA(hz: Float) = listOf(220f, 440f).any { abs(hz - it) < it * A_TOLERANCE }

    /** Progress goes up on A, drops by 1 on a miss – so a wobble doesn't restart from zero. */
    fun humProgress(prev: Int, hz: Float) = if (isA(hz)) prev + 1 else maxOf(0, prev - 1)

    fun isWink(l: Float, r: Float) = (l < 0.15f && r > 0.8f) || (r < 0.15f && l > 0.8f)

    fun isDog(labels: List<Pair<String, Float>>) = labels.any { it.first == "Dog" && it.second >= DOG_CONFIDENCE }

    const val UPSIDE_DOWN_Y = -4f   // m/s² on the long axis: about +9.8 upright, 0 flat, -9.8 upside down

    /** One-time code: battery % + minutes on the clock. The previous minute still counts, so it can't expire mid-typing. */
    fun codeOk(typed: String, battery: Int, minute: Int) =
        typed.toIntOrNull().let { it == battery + minute || it == battery + (minute + 59) % 60 }
}

/**
 * Morse from the light sensor. A flash is measured against the ROOM, not a fixed number:
 * the room level follows the ambient light (drops fast, rises slowly), so it works in dark and bright rooms.
 * Pulses are never wiped by pauses – SOS just has to be the last 9 pulses.
 */
class LightMorse {
    val pulses = mutableListOf<Long>()
    var room = -1f; private set
    var on = false; private set
    private var onAt = 0L

    /** Feed one lux reading (t in ms). Returns true when the last 9 pulses spell SOS. */
    fun onLux(lux: Float, t: Long): Boolean {
        if (room < 0) room = lux
        if (!on) {
            if (lux > room * Unlock.LIGHT_ON + 20) { on = true; onAt = t; return false }
            room = if (lux < room) lux else room + (lux - room) * 0.05f
            return false
        }
        if (t - onAt > 3000) { on = false; room = lux; return false }  // lights turned on in the room, not a flash
        if (lux >= room * Unlock.LIGHT_OFF + 10) return false
        on = false
        val len = t - onAt
        if (len < Unlock.MIN_PULSE_MS) return false
        pulses += len
        if (pulses.size > 12) pulses.removeAt(0)
        return Unlock.isSos(pulses)
    }

    /** Backspace: drop the last dot/dash. */
    fun deleteLast() { pulses.removeLastOrNull() }

    /** "• • • —" for the screen. */
    fun signal() = Unlock.morse(pulses).map { if (it == '.') "•" else "—" }.joinToString(" ")
}

/** Toss: weightless (|a| ≈ 0) for FREEFALL_MS, then the catch (|a| back above gravity). */
class TossDetector {
    var status = ""
    private var fallStart = 0L
    private var airMs = 0L

    /** Feed acceleration magnitude (m/s²) and time (ms). Returns true on the catch after a real toss. */
    fun onSample(g: Float, t: Long): Boolean {
        if (g < Unlock.FREEFALL_G) {
            if (fallStart == 0L) fallStart = t
            if (t - fallStart >= Unlock.FREEFALL_MS) { airMs = t - fallStart; status = "🚀 Zero gravity! ${airMs} ms in the air" }
            return false
        }
        fallStart = 0
        return airMs > 0 && g > 9.8f
    }
}

/**
 * ML Kit's eye scores are noisy (glasses, a turned head, bad light), so one frame proves nothing.
 * Required: face straight → both eyes open for OPEN_FRAMES in a row → the same wink held for WINK_FRAMES in a row.
 */
class WinkDetector {
    companion object { const val OPEN_FRAMES = 5; const val WINK_FRAMES = 4; const val MAX_YAW = 15f }
    var status = "Look straight at the camera with both eyes open"
    private var open = 0
    private var wink = 0

    /** Feed one face (eye-open probabilities and head yaw). Returns true when the wink is confirmed. */
    fun onFace(l: Float, r: Float, yaw: Float): Boolean {
        if (abs(yaw) > MAX_YAW) { wink = 0; status = "Look straight at the camera"; return false }
        if (l > 0.8f && r > 0.8f) {
            open = minOf(open + 1, OPEN_FRAMES)
            wink = 0
            status = if (open < OPEN_FRAMES) "Keep both eyes open…" else "👍 Now wink one eye"
            return false
        }
        if (open < OPEN_FRAMES) { open = 0; status = "First look with both eyes open"; return false }
        if (!Unlock.isWink(l, r)) { wink = 0; return false }  // blink or unsure
        wink++
        status = "😉 Hold the wink…"
        return wink >= WINK_FRAMES
    }
}

private data class Mission(val emoji: String, val title: String, val desc: String)

private enum class MissionState { Done, Active, Locked }

class MainActivity : ComponentActivity(), SensorEventListener {
    private val missions = listOf(
        Mission("🚀", "Zero gravity", "Toss the phone up in the air and catch it. Over a bed or sofa, please."),
        Mission("🔦", "SOS in light", "Flash SOS with a flashlight at the top of the screen (the light sensor is next to the front camera). Dot ≈ 0.3 s, dash ≈ 1 s. Pause as long as you like."),
        Mission("😉", "Wink", "Look at the front camera and wink one eye."),
        Mission("🎵", "Hum an A", "Hum the note A steadily until the bar fills."),
        Mission("🐶", "Dog photo", "The newest photo in your gallery must be a dog. Go take one, come back and tap Check."),
        Mission("🙃", "Upside-down code", "The password is your battery % + the minutes on the clock. At 14:25 with 80% battery, it's 105. It changes every minute, and you can only type it while the phone is upside down."),
    )
    // Missions unlock one after another: only the first unfinished one is active.
    private val done = mutableStateListOf(*Array(missions.size) { false })
    private val hints = mutableStateListOf(*Array(missions.size) { "" })
    private val current get() = done.indexOfFirst { !it }   // -1 = all done
    private var cameraOn by mutableStateOf(false)
    private var humHz by mutableFloatStateOf(0f)
    private var humLevel by mutableIntStateOf(0)
    private lateinit var sensors: SensorManager

    private var toss = TossDetector()
    private var wink = WinkDetector()
    private var morse = LightMorse()
    private var lux by mutableFloatStateOf(-1f)   // last reading, -1 = none yet
    private var lightOn by mutableStateOf(false)
    private var signal by mutableStateOf("")
    private var upsideDown by mutableStateOf(false)
    private var code by mutableStateOf("")
    private var loggedIn by mutableStateOf(false)
    @Volatile private var listening = false
    private var camera: ProcessCameraProvider? = null

    private val photoPermission =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    /** Mission index → the dangerous permission it needs. The others (motion, light, battery, clock) need none. */
    private val perms = mapOf(2 to Manifest.permission.CAMERA, 3 to Manifest.permission.RECORD_AUDIO, 4 to photoPermission)

    // Asked just-in-time, when the mission that needs it unlocks – not all up front.
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val i = current
        if (i < 0) return@registerForActivityResult
        if (ok) startCurrent(ask = false)
        else hints[i] = "Permission denied. Tap Restart to ask again, or allow it in Settings."
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clear = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(SystemBarStyle.light(clear, clear), SystemBarStyle.light(clear, clear))  // dark icons on light bg
        sensors = getSystemService(SensorManager::class.java)
        setContent { SecureLoginTheme { Surface(Modifier.fillMaxSize(), color = Bg) { Screen() } } }
        reset(0)
    }

    override fun onResume() {
        super.onResume()
        // ponytail: motion + light sensors need NO permission – any app can read them silently. That's the point of the demo.
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        sensors.getDefaultSensor(Sensor.TYPE_LIGHT)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST) }
        startCurrent(ask = false)  // restart mic after a pause. Never re-asks (avoids a dialog loop).
    }

    override fun onPause() {
        super.onPause()
        sensors.unregisterListener(this)
        listening = false
    }

    /** Starts the active mission's camera / mic, asking for its permission if [ask]. The dog photo waits for its button. */
    private fun startCurrent(ask: Boolean) {
        val i = current
        if (i < 0) return
        val p = perms[i]
        if (p != null && !granted(p)) { if (ask) permLauncher.launch(p); return }
        when (i) {
            2 -> cameraOn = true
            3 -> startHum()
        }
    }

    /** "Check my last photo" button – the only thing that checks the gallery. */
    private fun onCheckPhoto() {
        if (granted(photoPermission)) checkLastPhoto() else permLauncher.launch(photoPermission)
    }

    /** Fresh start for mission [i] (also the Restart button). */
    private fun reset(i: Int) {
        hints[i] = ""
        when (i) {
            0 -> { toss = TossDetector(); if (sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) == null) hints[0] = "This device has no accelerometer" }
            1 -> {
                // The light sensor only reports CHANGES, so start from the last reading. Otherwise the first flash is taken for the room.
                morse = LightMorse().also { if (lux >= 0) it.onLux(lux, 0) }
                lightOn = false; signal = ""
                if (sensors.getDefaultSensor(Sensor.TYPE_LIGHT) == null) hints[1] = "This device has no light sensor"
            }
            2 -> wink = WinkDetector()
            3 -> { humHz = 0f; humLevel = 0 }
            5 -> code = ""
        }
        startCurrent(ask = true)
    }

    private fun pass(i: Int) {
        if (i != current) return  // late callbacks
        done[i] = true
        hints[i] = ""
        when (i) {
            2 -> { cameraOn = false; camera?.unbindAll() }
            3 -> listening = false
        }
        if (current >= 0) reset(current)  // unlock the next mission
    }

    private fun lockAgain() {
        loggedIn = false
        for (i in done.indices) done[i] = false
        reset(0)
    }

    /** Newest gallery image → ML Kit labels → must include "Dog". */
    private fun checkLastPhoto() {
        val uri = contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID),
            null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { if (it.moveToFirst()) ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, it.getLong(0)) else null }
        if (uri == null) { hints[4] = "Your gallery is empty (or you only allowed some photos)"; return }
        val image = try { InputImage.fromFilePath(this, uri) } catch (e: Exception) { hints[4] = "Couldn't open the photo"; return }
        hints[4] = "Looking at your last photo…"
        ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS).process(image)
            .addOnSuccessListener { labels ->
                if (Unlock.isDog(labels.map { it.text to it.confidence })) pass(4)
                else hints[4] = "Your last photo looks like: " +
                    labels.take(3).joinToString { it.text }.ifEmpty { "nothing" } + ". That's no dog."
            }
            .addOnFailureListener { hints[4] = "Couldn't read the photo: ${it.message}" }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        val now = e.timestamp / 1_000_000
        if (e.sensor.type == Sensor.TYPE_LIGHT) { lux = e.values[0]; if (current == 1) onLight(lux, now); return }
        val (x, y, z) = e.values
        if (current == 5 && upsideDown != (y < Unlock.UPSIDE_DOWN_Y)) { upsideDown = !upsideDown; hints[5] = "" }
        if (current != 0) return
        val caught = toss.onSample(sqrt(x * x + y * y + z * z), now)
        if (hints[0] != toss.status) hints[0] = toss.status  // 50 Hz – only touch the UI on change
        if (caught) pass(0)
    }

    private fun onLight(value: Float, now: Long) {
        val sos = morse.onLux(value, now)
        lightOn = morse.on
        signal = morse.signal()
        if (sos) pass(1)
    }

    private fun deleteLastSignal() {
        morse.deleteLast()
        signal = morse.signal()
    }

    private fun onCode(text: String) {
        if (!upsideDown) { hints[5] = "Turn the phone upside down first 🙃"; return }
        code = text.filter { it.isDigit() }.take(3)
        val battery = getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val minute = LocalTime.now().minute
        when {
            Unlock.codeOk(code, battery, minute) -> pass(5)
            code.length >= "${battery + minute}".length -> hints[5] = "Wrong code. Check the battery and the clock again."
            else -> hints[5] = ""
        }
    }

    @SuppressLint("MissingPermission") // only called after RECORD_AUDIO is granted
    private fun startHum() {
        if (listening) return
        listening = true
        thread {
            val rate = 44100
            val size = maxOf(8192, AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT))
            val rec = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
            val buf = ShortArray(4096)
            var good = 0
            rec.startRecording()
            while (listening) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                val hz = Unlock.pitchHz(buf, n, rate)
                good = Unlock.humProgress(good, hz)
                val level = good
                runOnUiThread { humHz = hz; humLevel = level }
                if (good >= Unlock.HUM_FRAMES) runOnUiThread { pass(3) }
            }
            rec.stop()
            rec.release()
        }
    }

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    private fun startCamera(view: PreviewView) {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get().also { camera = it }
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
            val detector = FaceDetection.getClient(
                FaceDetectorOptions.Builder().setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL).build()
            )
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(ContextCompat.getMainExecutor(this)) { proxy ->
                val img = proxy.image ?: return@setAnalyzer proxy.close()
                detector.process(InputImage.fromMediaImage(img, proxy.imageInfo.rotationDegrees))
                    .addOnSuccessListener { faces ->
                        if (current != 2) return@addOnSuccessListener
                        val f = faces.firstOrNull()
                        val l = f?.leftEyeOpenProbability
                        val r = f?.rightEyeOpenProbability
                        if (f == null || l == null || r == null) { hints[2] = "Show me your face"; return@addOnSuccessListener }
                        val ok = wink.onFace(l, r, f.headEulerAngleY)
                        hints[2] = "${wink.status}\nEyes open: %.0f%% / %.0f%%".format(l * 100, r * 100)
                        if (ok) pass(2)
                    }
                    .addOnCompleteListener { proxy.close() }
            }
            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis)
        }, ContextCompat.getMainExecutor(this))
    }

    // ───────────────────────────── UI ─────────────────────────────

    private fun stateOf(i: Int) = when {
        done[i] -> MissionState.Done
        i == current -> MissionState.Active
        else -> MissionState.Locked
    }

    @Composable
    private fun Screen() {
        Crossfade(targetState = loggedIn, label = "unlock") { unlocked ->
            if (unlocked) UnlockedScreen() else MissionsScreen()
        }
    }

    @Composable
    private fun MissionsScreen() {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Header()
                missions.indices.forEach { MissionCard(it, stateOf(it)) }
                Text(
                    "Motion, light, battery and clock need no permission at all.\nCamera, microphone and photos do.",
                    style = MaterialTheme.typography.bodySmall, color = Muted, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                )
            }
            // Always visible, but only works once every mission is done.
            val ready = current < 0
            Button(
                onClick = { loggedIn = true }, enabled = ready, shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp).height(56.dp),
            ) { Text(if (ready) "Log in" else "🔒  Log in", style = MaterialTheme.typography.titleMedium) }
        }
    }

    @Composable
    private fun Header() {
        val count = done.count { it }
        Column(Modifier.padding(top = 8.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Same drawables as the launcher icon. Launchers show the middle 72 of 108dp, so draw at 108/72 and crop.
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                    Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.requiredSize(78.dp))
                    Image(painterResource(R.drawable.ic_launcher_foreground), "SecureLogin logo", Modifier.requiredSize(78.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("SecureLogin", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Ink)
                    Text("Complete ${missions.size} missions to log in", style = MaterialTheme.typography.bodyMedium, color = Muted)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                missions.indices.forEach { i ->
                    val c by animateColorAsState(
                        when (stateOf(i)) { MissionState.Done -> Success; MissionState.Active -> Indigo; MissionState.Locked -> Track },
                        label = "segment",
                    )
                    Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(c))
                }
            }
            Text("$count of ${missions.size} complete", style = MaterialTheme.typography.labelLarge, color = Muted)
        }
    }

    @Composable
    private fun MissionCard(i: Int, s: MissionState) {
        val active = s == MissionState.Active
        val m = missions[i]
        // Scroll to the mission that just unlocked, once its card has finished growing.
        val view = remember { BringIntoViewRequester() }
        LaunchedEffect(active, cameraOn) { if (active) { delay(400); view.bringIntoView() } }
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color.White,
            border = BorderStroke(if (active) 2.dp else 1.dp, if (active) Indigo else Outline),
            shadowElevation = if (active) 8.dp else 0.dp,
            modifier = Modifier.fillMaxWidth().bringIntoViewRequester(view),
        ) {
            // alpha + animateContentSize live INSIDE the card – outside they'd clip its rounded shadow into a grey square.
            Column(
                Modifier.alpha(if (s == MissionState.Locked) 0.55f else 1f).animateContentSize().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(
                            when (s) { MissionState.Done -> SuccessSoft; MissionState.Active -> MaterialTheme.colorScheme.primaryContainer; MissionState.Locked -> LockedSoft }
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        when (s) {
                            MissionState.Done -> Text("✓", color = Success, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            MissionState.Active -> Text(m.emoji, fontSize = 24.sp)
                            MissionState.Locked -> Text("🔒", fontSize = 18.sp)
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "MISSION ${i + 1}", style = MaterialTheme.typography.labelSmall, letterSpacing = 1.2.sp,
                            fontWeight = FontWeight.SemiBold, color = if (active) Indigo else Muted,
                        )
                        Text(m.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Ink)
                    }
                    StatusChip(s)
                }
                if (active) {
                    Text(m.desc, style = MaterialTheme.typography.bodyMedium, color = Muted)
                    MissionBody(i)
                    if (hints[i].isNotEmpty() && i != 5) Feedback(hints[i])  // 5 shows its own, above the keyboard
                    TextButton(onClick = { reset(i) }, modifier = Modifier.align(Alignment.End)) { Text("↻  Restart") }
                }
            }
        }
    }

    @Composable
    private fun StatusChip(s: MissionState) {
        val (label, fg, bg) = when (s) {
            MissionState.Done -> Triple("Done", Success, SuccessSoft)
            MissionState.Active -> Triple("Now", Indigo, MaterialTheme.colorScheme.primaryContainer)
            MissionState.Locked -> Triple("Locked", Muted, LockedSoft)
        }
        Text(
            label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = fg,
            modifier = Modifier.clip(CircleShape).background(bg).padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }

    @Composable
    private fun ColumnScope.MissionBody(i: Int) {
        when (i) {
            1 -> {
                Text(
                    "•  •  •    —  —  —    •  •  •", style = MaterialTheme.typography.titleLarge, color = Indigo,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Bg).padding(vertical = 14.dp),
                )
                // Live meter: lights up yellow while the phone sees a flash, so you know it's catching it.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val dot by animateColorAsState(if (lightOn) Color(0xFFFACC15) else Track, label = "flash")
                    Box(Modifier.size(14.dp).clip(CircleShape).background(dot))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (lightOn) "Flash detected" else "Waiting for a flash",
                        style = MaterialTheme.typography.labelLarge, color = if (lightOn) Ink else Muted,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${lux.coerceAtLeast(0f).toInt()} lux · room ${morse.room.coerceAtLeast(0f).toInt()}",
                        style = MaterialTheme.typography.labelMedium, color = Muted,
                    )
                }
                // What you've flashed so far + a keyboard-style backspace key.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        signal.ifEmpty { "Your signal shows here" },
                        style = if (signal.isEmpty()) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
                        fontWeight = if (signal.isEmpty()) FontWeight.Normal else FontWeight.Bold,
                        color = if (signal.isEmpty()) Muted else Ink,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(Bg).padding(14.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Surface(
                        onClick = ::deleteLastSignal,
                        enabled = signal.isNotEmpty(),
                        shape = RoundedCornerShape(14.dp),
                        color = Color.White,
                        border = BorderStroke(1.dp, Outline),
                        shadowElevation = 2.dp,
                        modifier = Modifier.alpha(if (signal.isEmpty()) 0.4f else 1f),
                    ) {
                        Text("⌫", fontSize = 22.sp, color = Ink, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
                    }
                }
            }
            2 -> if (cameraOn) AndroidView(
                factory = { PreviewView(it).also(::startCamera) },
                modifier = Modifier.align(Alignment.CenterHorizontally).size(220.dp).clip(CircleShape).border(4.dp, Indigo, CircleShape),
            )
            3 -> {
                val inTune = Unlock.isA(humHz)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        if (humHz > 0) "${humHz.toInt()} Hz" else "— Hz", style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold, color = if (inTune) Success else Ink,
                    )
                    Spacer(Modifier.weight(1f))
                    Text("Target 220 or 440 Hz", style = MaterialTheme.typography.labelMedium, color = Muted)
                }
                LinearProgressIndicator(
                    progress = { humLevel / Unlock.HUM_FRAMES.toFloat() },
                    modifier = Modifier.fillMaxWidth().height(10.dp),
                    color = Success, trackColor = Track, strokeCap = StrokeCap.Round, gapSize = 0.dp, drawStopIndicator = {},
                )
            }
            4 -> Button(
                onClick = ::onCheckPhoto, shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("📷  Check my last photo", style = MaterialTheme.typography.titleSmall) }
            5 -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val dot by animateColorAsState(if (upsideDown) Success else Track, label = "flip")
                    Box(Modifier.size(14.dp).clip(CircleShape).background(dot))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        hints[5].ifEmpty { if (upsideDown) "Upside down. Type now!" else "Turn the phone upside down" },
                        style = MaterialTheme.typography.labelLarge, color = if (upsideDown) Ink else Muted,
                    )
                }
                OutlinedTextField(
                    value = code, onValueChange = ::onCode, label = { Text("Password") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    @Composable
    private fun Feedback(text: String) = Text(
        text, style = MaterialTheme.typography.bodyMedium, color = Ink,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Bg).padding(14.dp),
    )

    @Composable
    private fun UnlockedScreen() {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(150.dp).clip(CircleShape).background(SuccessSoft), contentAlignment = Alignment.Center) {
                Box(Modifier.size(104.dp).clip(CircleShape).background(Success), contentAlignment = Alignment.Center) {
                    Text("🔓", fontSize = 46.sp)
                }
            }
            Spacer(Modifier.height(28.dp))
            Text("Access granted", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Ink)
            Spacer(Modifier.height(8.dp))
            Text("Welcome back, king 👑", style = MaterialTheme.typography.bodyLarge, color = Muted)
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                missions.forEach {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(SuccessSoft), contentAlignment = Alignment.Center) {
                        Text(it.emoji, fontSize = 20.sp)
                    }
                }
            }
            Spacer(Modifier.height(40.dp))
            Button(
                onClick = ::lockAgain, shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("Lock again", style = MaterialTheme.typography.titleMedium) }
        }
    }
}
