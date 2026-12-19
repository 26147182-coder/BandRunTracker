package com.anatus.bandruntracker

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

val BgBlack = Color(0xFF0E0E10)
val CardDark = Color(0xFF1A1A1E)
val AccentRed = Color(0xFFE53935)
val TextGray = Color(0xFF9E9EA7)

class MainActivity : ComponentActivity(), SensorEventListener {
    private lateinit var sensorManager: SensorManager
    private var proximitySensor: Sensor? = null
    private var onProximityTrigger: (() -> Unit)? = null
    private var wasNear = false

    private val requestPermissionLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { /* Đã xử lý quyền */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        proximitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)

        val reader = RunDataReader(this)

        setContent {
            BandRunApp(
                reader = reader,
                onRequestPermissions = { requestPermissionLauncher.launch(reader.permissions) },
                registerProximity = { callback -> onProximityTrigger = callback }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        proximitySensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_PROXIMITY) {
            val isNear = event.values[0] < (proximitySensor?.maximumRange ?: 5f)
            if (isNear && !wasNear) {
                onProximityTrigger?.invoke()
            }
            wasNear = isNear
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

@Composable
fun BandRunApp(
    reader: RunDataReader,
    onRequestPermissions: () -> Unit,
    registerProximity: ((() -> Unit) -> Unit)
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vibrator = remember { context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator }

    var isRunning by remember { mutableStateOf(false) }
    var runStartTime by remember { mutableStateOf<Instant?>(null) }
    var summary by remember { mutableStateOf<RunSummary?>(null) }
    var statusText by remember { mutableStateOf("Sẵn sàng đồng bộ Health Connect") }

    // Hít đất
    var pushupCount by remember { mutableIntStateOf(0) }
    var currentSet by remember { mutableIntStateOf(1) }
    var restSeconds by remember { mutableIntStateOf(0) }
    var useProximity by remember { mutableStateOf(true) }

    LaunchedEffect(useProximity) {
        registerProximity {
            if (useProximity && restSeconds == 0) {
                pushupCount++
                vibrator.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
    }

    LaunchedEffect(restSeconds) {
        if (restSeconds > 0) {
            delay(1000)
            restSeconds--
            if (restSeconds == 0) {
                vibrator.vibrate(VibrationEffect.createOneShot(300, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgBlack)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "BANDRUN TRACKER",
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )

        // --- CARD CHẠY BỘ ---
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(CardDark, RoundedCornerShape(16.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("CHẠY BỘ (BAND 8)", color = AccentRed, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(
                text = summary?.let { String.format("%.2f km", it.distanceKm) } ?: "0.00 km",
                color = Color.White,
                fontSize = 36.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MetricBox("PACE", summary?.let { String.format("%.2f '/km", it.paceMinPerKm) } ?: "--")
                MetricBox("CADENCE", summary?.let { "${it.cadenceSpm.toInt()} spm" } ?: "--")
                MetricBox("NHỊP TIM", summary?.avgHr?.let { "$it bpm" } ?: "--")
            }
            if (summary != null) {
                Text(
                    "Khởi động lọc riêng: ${summary!!.warmupMinutes.toInt()} phút | Chạy chính: ${summary!!.runMinutes.toInt()} phút",
                    color = TextGray,
                    fontSize = 12.sp
                )
            } else {
                Text(statusText, color = TextGray, fontSize = 12.sp)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (!isRunning) {
                            runStartTime = Instant.now()
                            isRunning = true
                            statusText = "Đang ghi mốc chạy... (Để máy ở nhà)"
                        } else {
                            val start = runStartTime ?: Instant.now().minusSeconds(1800)
                            val end = Instant.now()
                            isRunning = false
                            scope.launch {
                                try {
                                    summary = reader.getRunSummary(start, end)
                                    statusText = "Đã đồng bộ xong!"
                                } catch (e: Exception) {
                                    statusText = "Cần cấp quyền Health Connect"
                                    onRequestPermissions()
                                }
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = if (isRunning) Color.DarkGray else AccentRed),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isRunning) "KẾT THÚC & SYNC" else "BẮT ĐẦU CHẠY", color = Color.White)
                }
            }
        }

        // --- CARD HÍT ĐẤT ---
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(CardDark, RoundedCornerShape(16.dp))
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("HÍT ĐẤT • HIỆP $currentSet", color = AccentRed, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = if (useProximity) "Cảm biến: BẬT" else "Cảm biến: TẮT",
                    color = TextGray,
                    fontSize = 12.sp
                )
            }

            Button(
                onClick = {
                    pushupCount++
                    vibrator.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = AccentRed),
                modifier = Modifier.size(160.dp)
            ) {
                Text(
                    text = if (restSeconds > 0) "${restSeconds}s" else "$pushupCount",
                    fontSize = 48.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        currentSet++
                        pushupCount = 0
                        restSeconds = 60 // Nghỉ 60 giây
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("CHỐT HIỆP (NGHỈ 60S)", color = Color.White)
                }
                OutlinedButton(
                    onClick = { useProximity = !useProximity }
                ) {
                    Text(if (useProximity) "Tắt cảm biến" else "Bật cảm biến", color = TextGray)
                }
            }
        }
    }
}

@Composable
fun MetricBox(label: String, value: String) {
    Column {
        Text(label, color = TextGray, fontSize = 11.sp)
        Text(value, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}
