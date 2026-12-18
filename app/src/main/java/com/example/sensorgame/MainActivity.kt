package com.example.sensorgame

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
// ---- Class 1 imports ----
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.widget.Toast
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
// ---- Class 2 imports ----
import androidx.compose.foundation.Image
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import kotlin.random.Random
import kotlin.math.sqrt
// Class 3
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.location.Location
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.launch
// class 4
import androidx.compose.material3.AlertDialog

// Fixed on-screen size of the ball. Not state - it never changes after launch.
private const val BALL_SIZE_DP = 60

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                // Surface gives us the theme's background color behind everything
                Surface(modifier = Modifier.fillMaxSize()) {
                    SensorGameScreen()
                }
            }
        }
    }
}

@Composable
fun SensorGameScreen() {
    // LocalDensity converts dp -> pixels, since sensor/drag math works in pixels
    val density = LocalDensity.current
    val ballPx = with(density) { BALL_SIZE_DP.dp.toPx() }

    // ballX/ballY = ball's top-left corner, in pixels, inside the game area
    var ballX by remember { mutableFloatStateOf(0f) }
    var ballY by remember { mutableFloatStateOf(0f) }
    // areaWidthPx/areaHeightPx = the game area's measured size, filled in once below
    var areaWidthPx by remember { mutableFloatStateOf(0f) }
    var areaHeightPx by remember { mutableFloatStateOf(0f) }
    var score by remember { mutableIntStateOf(0) }
    var gpsText by remember { mutableStateOf("") }

    // ---- Class 1: gyroscope ----
    // context = "this app, on this phone". We need it to ask Android for its sensor service.
    val context = LocalContext.current
    // SensorManager = Android's sensor front desk. remember {} = ask once, not on every redraw.
    val sensorManager = remember { context.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    // Ask the front desk for the gyroscope. It answers null if this device has none.
    val gyroscope = remember { sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) }
    val hasGyroscope = gyroscope != null

    // The newest gyroscope numbers. The listener writes them; the game loop reads them.
    var gyroX by remember { mutableFloatStateOf(0f) }   // turning speed around X: tilt forward/back
    var gyroY by remember { mutableFloatStateOf(0f) }   // turning speed around Y: tilt left/right

    // Pixels the ball moves per frame, for each unit of turning speed
    val baseSpeed = 5f

    // Runs one time when the screen first appears: warn if this device has no gyroscope
    LaunchedEffect(Unit) {
        if (!hasGyroscope) Toast.makeText(context, "No gyroscope - use touch controls", Toast.LENGTH_LONG).show()
    }

    // ---- Class 2: accelerometer, colour, stars ----
    // Ask the front desk for the accelerometer (the "push and shake" sensor). null if there is none.
    val accelerometer = remember { sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) }
    var lastShakeTime by remember { mutableLongStateOf(0L) }   // when the last shake happened, in ms
    val shakeThreshold = 12f        // how hard a shake must be, in m/s^2 above gravity
    val shakeCooldownMs = 1500L     // wait 1.5 s before another shake can count

    // The ball's colour = one entry of this list. Change colorIndex and the ball repaints by itself.
    var colorIndex by remember { mutableIntStateOf(0) }
    val ballColors = remember { listOf(Color.Blue, Color.Red, Color.Green, Color.Magenta, Color.Yellow) }

    // Stars: a list of positions. Add a position = a star appears. Remove it = the star disappears.
    val starPx = with(density) { 32.dp.toPx() }   // one star's size, in pixels
    val starCount = 5
    val stars = remember { mutableStateListOf<Offset>() }

    // class 3 gps - google's location helper. it picks GPS, wi-fi or cell towers for us
    val fusedLocation = remember { LocationServices.getFusedLocationProviderClient(context) }
    var lastLocation by remember { mutableStateOf<Location?>(null) } //the last position we rewarded from
    val rewardDistanceM = 10f // walk this many meters for points
    val scope = rememberCoroutineScope() // lets a button start a timer
    var gpsButtonEnabled by remember { mutableStateOf(true) }// GPS button greys for 5 s

    // Class 4: score and win
    var gameOver by remember { mutableStateOf(false)}
    var showWinDialog by remember { mutableStateOf(false)}
    val winScore = 50

    // One frame of movement. The game loop below calls this about 30 times a second.
    fun moveBallWithGyro() {
        if (!hasGyroscope || gameOver) return   // no gyroscope: touch controls move the ball instead
        // gyroY = left/right turning. Tilt right -> positive -> ball moves right.
        ballX = (ballX + gyroY * baseSpeed).coerceIn(0f, areaWidthPx - ballPx)
        // gyroX = forward/back turning. Top edge toward you -> positive -> ball moves down.
        ballY = (ballY + gyroX * baseSpeed).coerceIn(0f, areaHeightPx - ballPx)
    }

    // ends the game once the score reaches winScore
    fun checkWin() {
        if (gameOver) return
        // Final Report
        // - Score still below winScore? Stop here (return) - there is nothing to do yet.
        // - Otherwise the player has won: lock the game, so nothing moves or scores any more (gameOver).
        // - Then ask for the win pop-up (showWinDialog). The pop-up code is already at the bottom of the file

    }

    // every action that earns points calls this one function
    fun addScore(points: Int) {
        if (gameOver) return
        score += points
        checkWin()
    }

    // Runs when a shake is detected - by the accelerometer, or by the Shake button
    fun onShakeDetected() {
        // Next colour. % ballColors.size wraps 5 back to 0, so we never run off the end of the list.
        colorIndex = (colorIndex + 1) % ballColors.size
        Toast.makeText(context, "Ball color changed!", Toast.LENGTH_SHORT).show()
        addScore(2)
    }

    // Put starCount stars at random spots, keeping clear of the buttons at the bottom
    fun spawnStars() {
        stars.clear()
        val bottomMarginPx = with(density) { 120.dp.toPx() }
        val safeHeight = (areaHeightPx - bottomMarginPx).coerceAtLeast(starPx * 2)
        while (stars.size < starCount) {
            val x = Random.nextFloat() * (areaWidthPx - starPx)   // nextFloat() = random number from 0 to 1
            val y = Random.nextFloat() * (safeHeight - starPx)
            // Skip spots under the ball, so no star is collected the moment it appears
            val touchesBall = x < ballX + ballPx && x + starPx > ballX && y < ballY + ballPx && y + starPx > ballY
            if (!touchesBall) stars.add(Offset(x, y))
        }
    }

    // Every frame: did the ball touch a star? (AABB test from Hour 1, Topic 5)
    fun checkStarCollisions() {
        if (gameOver) return
        val ballRight = ballX + ballPx
        val ballBottom = ballY + ballPx
        val collected = mutableListOf<Offset>()
        for (star in stars) {
            if (ballX < star.x + starPx && ballRight > star.x &&
                ballY < star.y + starPx && ballBottom > star.y) {
                collected.add(star)   // remember it; we remove after the loop, not during it
            }
        }
        for (star in collected) {
            stars.remove(star)
            addScore(10)
        }
        if (stars.isEmpty()) spawnStars()   // all collected: a new set appears
    }

    // Play Again: put everything back to 0
    fun restartGame() {
        score = 0
        gameOver = false
        colorIndex = 0
        gyroX = 0f // 0.0
        gyroY = 0f
        ballX = (areaWidthPx - ballPx) / 2f
        ballY = (areaHeightPx - ballPx) / 2f
        spawnStars()
    }

    // Runs every time a new GPS position arrives
    fun onNewLocation(location: Location) {
        // show the position on screen. 5 decimal places, about 1 meter
        gpsText = "Lat: ${"%.5f".format(location.latitude)}, Lon: ${"%.5f".format(location.longitude)}"
        // Assignment 3:
        // - Very first position (lastLocation is still null)? Just store it - no reward yet.
        // - Otherwise, find how many metres the player moved from lastLocation to location.
        //   A Location can measure its distance to another Location
        // - Moved at least rewardDistanceM? Store location as the new starting point, and show
        //   dist >=  rewardDis
        //   a Toast with the distance in whole metres.
        // - shows a pattern that handles both cases: ?.let { } ?: run { }
        lastLocation?.let {prev ->
            val dist = prev.distanceTo(location)
            if (dist >= rewardDistanceM) {
                lastLocation = location
                Toast.makeText(context, "You've moved ${dist.toInt()}m!", Toast.LENGTH_SHORT).show()
                addScore(5)
            }
        }  ?: run { lastLocation = location }
    }

    // The GPS listener: google calls onLocationResult() with each new position
    val locationCallback = remember {
        object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { onNewLocation(it) }
            }
        }
    }

    // true if the user allowed precise OR approximate location
    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    fun startLocationUpdates() {
        if (!hasLocationPermission()) return               // a new position ping about every 2 s
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
            .setMinUpdateIntervalMillis(1000L) // never more than 1 second
            .build()
        try {
            fusedLocation.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
        } catch (e: SecurityException) {
            gpsText = "Location unavailable" // permission not granted
        }
    }

    // the permission pop-up
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.any { it }) startLocationUpdates() else gpsText = "Location Permission DENIED"
    }

    // On first launch: ask for location if we dont have it yet
    LaunchedEffect(Unit) {
        if (!hasLocationPermission()) {
            locationPermissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    // Turns the gyroscope ON while the screen is visible and OFF when it is not.
    // (Same job as onResume() / onPause() in an old Views app.)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        // The listener: Android calls onSensorChanged() every time the sensor has new numbers
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                // event.sensor.type says WHICH sensor sent these numbers
                when (event.sensor.type) {
                    Sensor.TYPE_GYROSCOPE -> {
                        gyroX = event.values[0]   // index 0 = X axis (tilt forward/back)
                        gyroY = event.values[1]   // index 1 = Y axis (tilt left/right)
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        val ax = event.values[0]   // push left/right
                        val ay = event.values[1]   // push up/down
                        val az = event.values[2]   // push toward/away from the screen
                        // Total push in any direction, minus the pull of gravity that is always there
                        val net = sqrt(ax * ax + ay * ay + az * az) - SensorManager.GRAVITY_EARTH
                        val now = System.currentTimeMillis()   // the time right now, in ms
                        // Hard enough AND not too soon after the last shake?
                        if (net > shakeThreshold && now - lastShakeTime > shakeCooldownMs) {
                            lastShakeTime = now
                            onShakeDetected()
                        }
                    }
                }
            }
            // Required by SensorEventListener. We do not need it, so it stays empty.
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        // The observer: Android tells it when the screen becomes visible (RESUME) or hidden (PAUSE)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    // Start listening. ?.let skips this line if there is no gyroscope.
                    gyroscope?.let { sensorManager.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
                    // Also start listening to the accelerometer (skipped if there is none)
                    accelerometer?.let { sensorManager.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
                    startLocationUpdates() // GPS on too (dose nothing until location is allowed)
                }
                Lifecycle.Event.ON_PAUSE -> {
                    // Stop listening, so the sensor does not drain the battery in the background
                    sensorManager.unregisterListener(listener)
                    fusedLocation.removeLocationUpdates(locationCallback) // turn GPS off
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        // onDispose runs when this screen is gone for good: clean everything up
        onDispose {
            sensorManager.unregisterListener(listener)
            fusedLocation.removeLocationUpdates(locationCallback)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // The game loop: wake up every 33 ms (about 30 times a second) and move the ball one step.
    // It stops by itself when this screen leaves (isActive becomes false).
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(33L)
            moveBallWithGyro()
            checkStarCollisions()   // did the ball touch a star this frame?
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                // Runs once the Box has been measured - same job as gameArea.post{}
                // in a Views project. Guarded so it only centers the ball once.
                if (areaWidthPx == 0f) {
                    areaWidthPx = coords.size.width.toFloat()
                    areaHeightPx = coords.size.height.toFloat()
                    ballX = (areaWidthPx - ballPx) / 2f
                    ballY = (areaHeightPx - ballPx) / 2f
                    spawnStars()   // place the first stars, now that we know the screen size
                }
            }
            .pointerInput(Unit) {
                // Touch-to-drag: lets emulator students move the ball with a finger.
                // On a real device with a gyroscope, the tilt controls take over in Class 1.
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    ballX = (ballX + dragAmount.x).coerceIn(0f, areaWidthPx - ballPx)
                    ballY = (ballY + dragAmount.y).coerceIn(0f, areaHeightPx - ballPx)
                }
            }
    ) {
        // GPS text - top-left corner (populated starting Class 3)
        Text(
            text = gpsText,
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
        )

        // Score text - top-right corner
        Text(
            text = "Score: $score",
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
        )

        // The ball - a plain colored circle. offset{} takes a lambda so moving the
        // ball only re-runs placement, not a full recomposition of this Box.
        Box(
            modifier = Modifier
                .offset { IntOffset(ballX.roundToInt(), ballY.roundToInt()) }
                .size(BALL_SIZE_DP.dp)
                .background(ballColors[colorIndex], CircleShape)   // colour comes from state now
        )

        // Draw one star image at every position in the stars list
        stars.forEach { starPos ->
            Image(
                painter = painterResource(R.drawable.star_shape),
                contentDescription = null,   // decoration only: nothing for a screen reader to say
                colorFilter = ColorFilter.tint(Color.Red),   // the star's colour - type any Color name
                modifier = Modifier
                    .offset { IntOffset(starPos.x.roundToInt(), starPos.y.roundToInt()) }
                    .size(32.dp)
            )
        }

        // Shake + GPS buttons - bottom of screen. Disabled until wired up
        // in Class 2 (Shake) and Class 3 (GPS).
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Shake button: same result as a real shake. Emulator players use this.
            Button(onClick = { onShakeDetected() }, enabled = true) {
                Text("Shake")
            }
            // GPS Button: fakes walking about 11 m north, for emulators
            Button(onClick = {
                gpsButtonEnabled = false // gray out while it cools down
                val base = Location("test").apply { latitude = 34.0522; longitude = -118.2437 }
                                                 // 0.0001 degrees north = about 11 meters
                val current = Location("test").apply { latitude = 34.0523; longitude = -118.2437 }
                lastLocation = base
                onNewLocation(current)
                lastLocation = null // the next real GPS position starts fresh, so it cant give 2nd reward
                scope.launch { delay(5000L); gpsButtonEnabled = true} // after 5's turn on the button
            }, enabled = gpsButtonEnabled) {
                Text("GPS +10m")
            }
        }
    }

    // The win pop up. On screen only while showWinDialog is True
    if (showWinDialog) {
        AlertDialog(
            onDismissRequest = { },
            title = { Text("You Win!") },
            text = { Text("Final Score: $score") },
            confirmButton = {
                Button(onClick = { showWinDialog = false; restartGame() }) {
                    Text("Play Again")
                }
            }
        )
    }
}









