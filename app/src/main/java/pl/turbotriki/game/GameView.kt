package pl.turbotriki.game

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * TURBO TRIKI na Androida. Fizyka liczona w stalych jednostkach gry (jezdnia 176, pasy po 42,
 * auto 24x40) z krokiem 30 ms, a Canvas jest skalowany do ekranu. Przechyl telefonu (czujnik grawitacji) = skret, palec na ekranie = turbo.
 */
@SuppressLint("ViewConstructor")
class GameView(context: Context) : SurfaceView(context), SurfaceHolder.Callback, Runnable, SensorEventListener {

    // ---------------- stale gry ----------------
    private companion object {
        const val STEP_MS = 30
        const val ROAD_W = 176f
        const val CURB_W = 4f
        const val LANES = 4
        const val LANE_W = 42f
        const val CAR_W = 24f
        const val CAR_H = 40f
        const val MAX_TRAFFIC = 8
        const val MAX_PARTICLES = 140
        const val LEVEL_POINTS = 100_000
        const val WIN_LEVELS = 10
        const val WIN_SCORE = LEVEL_POINTS * WIN_LEVELS   // 1 000 000 = wygrana
        const val START_LIVES = 3
        const val GIFT_SIZE = 18f
        const val MEGA_MS = 3000
        const val SLOW_MS = 5000
        const val KMH_PER_SPEED = 22f
        const val MEGA_W = LANE_W * 2 - 8
        const val MEGA_H = 62f
        const val TILT_DEADZONE = 0.05f
        const val TILT_GAIN = 16f
        const val WORLD_W = 206f                 // jezdnia + pobocza, w jednostkach gry
        const val ROAD_X = 12f
        const val HUD_H = 34f

        val TRAFFIC_COLORS = intArrayOf(Color.YELLOW, Color.rgb(40, 90, 255), Color.GREEN, Color.rgb(255, 150, 0),
            Color.CYAN, Color.WHITE, Color.MAGENTA)
        val PLAYER_COLORS = intArrayOf(Color.rgb(220, 30, 30), Color.YELLOW, Color.GREEN, Color.CYAN, Color.MAGENTA,
            Color.rgb(255, 150, 0), Color.WHITE, Color.rgb(130, 0, 255))
        val PARTY = intArrayOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.MAGENTA, Color.rgb(255, 150, 0),
            Color.WHITE, Color.rgb(40, 90, 255))
    }

    private enum class State { INTRO, RACE, OVER, WIN }
    private enum class PType { FIRE, SPARK, DEBRIS, SMOKE, RING, TEXT, LIFE, LEVEL, GIFT }

    private class Car {
        var on = false; var knocked = false
        var x = 0f; var y = 0f; var speed = 0f; var vx = 0f; var angle = 0f; var spin = 0f
        var timer = 0; var color = 0
    }
    private class Particle {
        var on = false; var type = PType.FIRE
        var x = 0f; var y = 0f; var vx = 0f; var vy = 0f
        var life = 0; var maxLife = 1; var value = 0; var color = 0
    }
    private class Gift { var on = false; var x = 0f; var y = 0f; var type = 0 }
    private class Confetti { var x = 0f; var y = 0f; var vx = 0f; var vy = 0f; var color = 0; var size = 0f }

    // ---------------- stan ----------------
    private var state = State.INTRO
    private var gameMs = 0L                      // czas gry w krokach po 30 ms - pauza go nie przesuwa
    private val traffic = Array(MAX_TRAFFIC) { Car() }
    private val particles = Array(MAX_PARTICLES) { Particle() }
    private val gifts = Array(2) { Gift() }
    private val confetti = Array(60) { Confetti() }
    private val laneSpeed = FloatArray(LANES)
    private var carX = 0f; private var prevCarX = 0f; private var speed = 0f
    private var roadOffset = 0f; private var spawnIn = 0f
    private var score = 0; private var best = 0; private var lives = 0; private var level = 1
    private var invuln = 0; private var shake = 0; private var combo = 0; private var comboTimer = 0
    private var rowsSincePair = 0
    private var megaUntil = 0L; private var slowUntil = 0L; private var wasMega = false
    private var playerColor = PLAYER_COLORS[0]
    private var overAt = 0L; private var winAt = 0L; private var winScore = 0
    private var introAngle = 0f

    // wejscie
    @Volatile private var tilt = 0f              // w g, dodatni = w prawo
    @Volatile private var touching = false
    @Volatile private var tapPending = false

    // ---------------- system ----------------
    private val prefs = context.getSharedPreferences("turbo_triki", Context.MODE_PRIVATE)
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val tiltSensor: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    @Suppress("DEPRECATION")
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator?
    private var thread: Thread? = null
    @Volatile private var running = false
    private var surfaceReady = false

    private val model = CarModel3D()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val rect = RectF()

    init {
        holder.addCallback(this)
        best = prefs.getInt("best", 0)
        isFocusable = true
    }

    // ================= cykl zycia =================
    fun resume() {
        tiltSensor?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        running = true
        if (surfaceReady) startThread()
    }

    fun pause() {
        sensors.unregisterListener(this)
        running = false
        thread?.join(500)
        thread = null
    }

    private fun startThread() {
        if (thread != null) return
        thread = Thread(this, "game").also { it.start() }
    }

    override fun surfaceCreated(holder: SurfaceHolder) { surfaceReady = true; if (running) startThread() }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        val wasRunning = running
        running = false
        thread?.join(500)
        thread = null
        running = wasRunning
    }

    override fun onSensorChanged(e: SensorEvent) {
        // telefon pionowo: prawa krawedz w dol -> x ujemne; skret w prawo = dodatni tilt
        tilt = (-e.values[0] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { touching = true; tapPending = true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touching = false
        }
        return true
    }

    override fun run() {
        var next = SystemClock.uptimeMillis()
        while (running) {
            val now = SystemClock.uptimeMillis()
            var steps = 0
            while (now >= next && steps < 5) { step(); next += STEP_MS; steps++ }
            if (steps == 5) next = now   // po zacieciu nie nadrabiamy w nieskonczonosc
            val c = holder.lockCanvas() ?: continue
            try { render(c) } finally { holder.unlockCanvasAndPost(c) }
            val sleep = next - SystemClock.uptimeMillis()
            if (sleep > 0) Thread.sleep(sleep)
        }
    }

    // ================= logika =================
    private fun step() {
        gameMs += STEP_MS
        val tap = tapPending.also { tapPending = false }
        when (state) {
            State.INTRO -> {
                introAngle += 0.045f
                if (tap) { raceReset(); state = State.RACE }
            }
            State.RACE -> stepRace()
            State.OVER -> {
                stepParticles()
                if (shake > 0) shake--
                if (tap && gameMs - overAt > 800) { raceReset(); state = State.RACE }
            }
            State.WIN -> {
                stepConfetti()
                if (tap && gameMs - winAt > 2000) state = State.INTRO
            }
        }
    }

    private fun megaOn() = gameMs < megaUntil
    private fun slowOn() = gameMs < slowUntil
    private fun maxLives() = if (level >= 2) 5 else 3
    private fun laneCenter(l: Int) = CURB_W + LANE_W * l + LANE_W / 2
    private fun roadH() = height / scaleRace()
    private fun playerY() = roadH() - CAR_H - 70f   // zostaw miejsce na kciuk nad dolna krawedzia
    private fun rnd(n: Int) = Random.nextInt(n)
    private fun rnd(a: Int, b: Int) = Random.nextInt(a, b)

    private fun raceReset() {
        traffic.forEach { it.on = false }
        particles.forEach { it.on = false }
        gifts.forEach { it.on = false }
        carX = laneCenter(1); prevCarX = carX
        speed = 5f; roadOffset = 0f; spawnIn = 40f
        score = 0; lives = START_LIVES; level = 1
        invuln = 0; shake = 0; combo = 0; comboTimer = 0; rowsSincePair = 0
        megaUntil = 0; slowUntil = 0; wasMega = false
        playerColor = PLAYER_COLORS[0]
        for (l in 0 until LANES) laneSpeed[l] = 1.5f + l * 0.45f
        laneSpeed.shuffle()
    }

    private fun addParticle(type: PType, x: Float, y: Float, vx: Float, vy: Float, life: Int, color: Int, value: Int = 0) {
        val pt = particles.firstOrNull { !it.on } ?: return
        pt.on = true; pt.type = type; pt.x = x; pt.y = y; pt.vx = vx; pt.vy = vy
        pt.life = life; pt.maxLife = life; pt.color = color; pt.value = value
    }

    private fun sparks(x: Float, y: Float, n: Int) {
        repeat(n) {
            val a = rnd(628) / 100f; val v = 1.5f + rnd(30) / 10f
            addParticle(PType.SPARK, x, y, cos(a) * v, sin(a) * v, 8 + rnd(8), if (rnd(2) == 0) Color.YELLOW else Color.WHITE)
        }
    }

    private fun explode(c: Car, points: Int) {
        c.on = false
        val x = c.x; val y = c.y + CAR_H / 2
        addParticle(PType.RING, x, y, 0f, 0f, 14, Color.WHITE)
        val fire = intArrayOf(Color.YELLOW, Color.rgb(255, 150, 0), Color.RED, Color.WHITE)
        repeat(26) {
            val a = rnd(628) / 100f; val v = 0.5f + rnd(40) / 10f
            addParticle(PType.FIRE, x, y, cos(a) * v, sin(a) * v, 10 + rnd(14), fire[rnd(4)])
        }
        repeat(10) {
            val a = rnd(628) / 100f; val v = 2f + rnd(30) / 10f
            addParticle(PType.DEBRIS, x, y, cos(a) * v, sin(a) * v, 18 + rnd(12), if (rnd(2) == 0) c.color else Color.DKGRAY)
        }
        repeat(6) { addParticle(PType.SMOKE, x + rnd(-8, 9), y + rnd(-8, 9), rnd(-5, 6) / 10f, -0.6f, 28 + rnd(14), Color.GRAY) }
        shake = max(shake, 8)
        vibrate(25)
        if (points > 0) {
            combo = if (comboTimer > 0) combo + 1 else 1
            comboTimer = 90
            val total = points * combo
            score += total
            addParticle(PType.TEXT, x, y - 10, 0f, -1.2f, 36, if (combo > 1) Color.MAGENTA else Color.YELLOW, total)
        }
    }

    private fun knock(c: Car, dir: Int, strength: Float) {
        if (!c.knocked) {
            c.knocked = true; c.timer = 45
            c.spin = dir * (0.12f + rnd(10) / 100f)
        }
        c.vx = dir * strength
        sparks(c.x - dir * CAR_W / 2, c.y + CAR_H / 2, 10)
        shake = max(shake, 3)
        vibrate(15)
    }

    private fun spawnCar(lane: Int, y: Float, spd: Float): Boolean {
        val c = traffic.firstOrNull { !it.on } ?: return false
        c.on = true; c.knocked = false; c.vx = 0f; c.angle = 0f; c.spin = 0f
        c.x = laneCenter(lane); c.y = y; c.speed = spd
        c.color = TRAFFIC_COLORS[rnd(TRAFFIC_COLORS.size)]
        return true
    }

    private fun spawnRow() {
        // w gornej czesci ekranu zawsze musza zostac min. 2 wolne pasy
        var busy = 0
        for (c in traffic) if (c.on && !c.knocked && c.y < CAR_H * 3) busy = busy or (1 shl ((c.x - CURB_W) / LANE_W).toInt())

        // co kilka rzedow para aut obok siebie - do zepchniecia jednego na drugie (+zycie)
        rowsSincePair++
        if (busy == 0 && rowsSincePair >= 3 && (rowsSincePair >= 6 || rnd(100) < 40)) {
            val lane = rnd(LANES - 1)
            val spd = max(laneSpeed[lane], laneSpeed[lane + 1])
            val y = -CAR_H - rnd(20)
            spawnCar(lane, y, spd); spawnCar(lane + 1, y, spd)
            rowsSincePair = 0
            return
        }

        val n = 1 + if (rnd(100) < min(75, 50 + (level - 1) * 5)) 1 else 0
        for (k in 0 until n) {
            if (Integer.bitCount(busy) >= LANES - 2) break
            val lane = rnd(LANES)
            if (busy and (1 shl lane) != 0) continue
            if (spawnCar(lane, -CAR_H - rnd(30), laneSpeed[lane])) busy = busy or (1 shl lane)
        }

        // prezent w wolnym pasie: 30% mega, 40% kolor, 30% zwolnienie
        if (rnd(100) < 14) {
            val free = (0 until LANES).filter { busy and (1 shl it) == 0 }
            if (free.isEmpty()) return
            val g = gifts.firstOrNull { !it.on } ?: return
            val r = rnd(100)
            g.on = true; g.x = laneCenter(free[rnd(free.size)]); g.y = -GIFT_SIZE - 30f
            g.type = if (r < 30) 0 else if (r < 70) 1 else 2
        }
    }

    private fun pickGift(g: Gift) {
        sparks(g.x, g.y, 16)
        addParticle(PType.RING, g.x, g.y, 0f, 0f, 12, Color.WHITE)
        val mid = roadH() / 2
        when (g.type) {
            0 -> { megaUntil = gameMs + MEGA_MS; shake = max(shake, 6); addParticle(PType.GIFT, ROAD_W / 2, mid, 0f, -0.5f, 40, Color.CYAN, 0); vibrate(60) }
            1 -> {
                var c: Int
                do c = PLAYER_COLORS[rnd(PLAYER_COLORS.size)] while (c == playerColor)
                playerColor = c
                addParticle(PType.GIFT, ROAD_W / 2, mid, 0f, -0.5f, 40, c, 1)
            }
            else -> { slowUntil = gameMs + SLOW_MS; addParticle(PType.GIFT, ROAD_W / 2, mid, 0f, -0.5f, 40, Color.RED, 2) }
        }
    }

    private fun stepParticles() {
        for (pt in particles) {
            if (!pt.on) continue
            if (--pt.life <= 0) { pt.on = false; continue }
            pt.x += pt.vx; pt.y += pt.vy
            if (pt.type == PType.DEBRIS || pt.type == PType.SMOKE) pt.y += speed * 0.8f
            if (pt.type == PType.FIRE || pt.type == PType.DEBRIS) { pt.vx *= 0.92f; pt.vy *= 0.92f }
        }
    }

    private fun stepRace() {
        val button = touching
        val roadH = roadH(); val playerY = playerY()

        // predkosc rosnie z czasem, palec = turbo
        val base = 5f + min(4f, score / 400f)
        var target = if (button) base + 3f else base
        val mega = megaOn()
        if (mega) target = base + 10f
        else if (slowOn()) target = 100f / KMH_PER_SPEED
        if (wasMega && !mega) invuln = 30
        wasMega = mega
        speed += (target - speed) * if (mega) 0.2f else 0.08f

        val t = tilt
        if (abs(t) > TILT_DEADZONE) carX += t * TILT_GAIN
        val halfW = (if (mega) MEGA_W else CAR_W) / 2
        carX = carX.coerceIn(CURB_W + halfW + 2, ROAD_W - CURB_W - halfW - 2)

        // prezenty stoja na jezdni
        val top = if (mega) playerY + CAR_H - MEGA_H else playerY
        for (g in gifts) {
            if (!g.on) continue
            g.y += speed
            if (g.y > roadH) { g.on = false; continue }
            if (abs(g.x - carX) < halfW + GIFT_SIZE / 2 && g.y + GIFT_SIZE > top && g.y < playerY + CAR_H) {
                g.on = false; pickGift(g)
            }
        }

        roadOffset += speed
        spawnIn -= speed
        if (spawnIn <= 0) {
            spawnRow()
            spawnIn = max(50f, (75f + rnd(55)) / (1f + 0.15f * (level - 1)))
        }

        val pvx = carX - prevCarX
        prevCarX = carX

        // jazda za poprzednikiem: kto dogania auto w swoim pasie, zwalnia do jego tempa
        for (c in traffic) {
            if (!c.on || c.knocked) continue
            for (a in traffic)
                if (a !== c && a.on && !a.knocked && abs(a.x - c.x) < LANE_W / 2 && a.y > c.y && a.y - c.y < CAR_H + 14)
                    c.speed = max(c.speed, a.speed)
        }

        for (c in traffic) {
            if (!c.on) continue
            c.y += speed - c.speed
            if (c.y > roadH + CAR_H) { c.on = false; continue }

            if (mega && abs(c.x - carX) < (MEGA_W + CAR_W) / 2 - 2 && c.y + CAR_H > top && c.y < playerY + CAR_H) {
                sparks(c.x, c.y + CAR_H, 8); explode(c, 150); continue
            }
            if (c.knocked) {
                c.x += c.vx; c.vx *= 0.97f; c.angle += c.spin
                if (c.x < CURB_W + 6 || c.x > ROAD_W - CURB_W - 6) { explode(c, 100); continue }
                if (--c.timer <= 0) { explode(c, 50); continue }
                continue
            }
            val dx = c.x - carX; val dy = c.y - playerY
            if (abs(dx) >= CAR_W - 2 || abs(dy) >= CAR_H - 4) continue
            val ox = CAR_W - abs(dx); val oy = CAR_H - abs(dy)
            if (ox < oy * 0.8f) {
                val dir = if (dx > 0) 1 else -1
                knock(c, dir, 3f + abs(pvx) * 1.5f)
                carX -= dir * ox * 0.6f
            } else if (invuln == 0) {
                explode(c, 0)
                invuln = 60
                vibrate(120)
                if (--lives <= 0) { gameOver(); return }
            }
        }

        // reakcja lancuchowa: zepchniete auto wbite w inne = oba wybuchaja (+zycie)
        for (a in traffic) {
            if (!a.on || !a.knocked) continue
            for (b in traffic) {
                if (a === b || !b.on) continue
                if (abs(a.x - b.x) < CAR_W && abs(a.y - b.y) < CAR_H - 6) {
                    explode(a, 200); explode(b, 200)
                    if (lives < maxLives()) { lives++; addParticle(PType.LIFE, ROAD_W / 2, roadH / 2, 0f, -0.8f, 45, Color.GREEN) }
                    break
                }
            }
        }

        stepParticles()
        if (shake > 0) shake--
        if (comboTimer > 0 && --comboTimer == 0) combo = 0
        if (invuln > 0) invuln--
        score += (speed / 3f).toInt() + if (button) 1 else 0

        if (score >= WIN_SCORE) { startWin(); return }
        val lv = 1 + score / LEVEL_POINTS
        if (lv > level) {
            level = lv
            addParticle(PType.LEVEL, ROAD_W / 2, roadH / 2 - 20, 0f, 0f, 75, Color.YELLOW, level)
            shake = max(shake, 6)
        }
    }

    private fun saveBest() {
        if (score > best) { best = score; prefs.edit().putInt("best", best).apply() }
    }

    private fun gameOver() {
        state = State.OVER
        overAt = gameMs
        saveBest()
        vibrate(400)
    }

    private fun startWin() {
        winScore = score
        saveBest()
        state = State.WIN
        winAt = gameMs
        confetti.forEach { resetConfetti(it, false) }
        vibrate(300)
    }

    private fun resetConfetti(c: Confetti, top: Boolean) {
        c.x = rnd(320).toFloat(); c.y = if (top) -rnd(40).toFloat() else rnd(600).toFloat()
        c.vx = rnd(-10, 11) / 10f; c.vy = 1f + rnd(25) / 10f
        c.color = PARTY[rnd(PARTY.size)]; c.size = 2f + rnd(3)
    }

    private fun stepConfetti() {
        val h = height / scaleUi()
        val t = (gameMs - winAt) / 1000f
        for (c in confetti) {
            c.x += c.vx + sin(t * 3 + c.y * 0.05f) * 0.6f
            c.y += c.vy
            if (c.y > h) resetConfetti(c, true)
        }
    }

    private fun vibrate(ms: Long) {
        try { vibrator?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)) } catch (_: Exception) {}
    }

    // ================= rysowanie =================
    private fun scaleRace() = width / WORLD_W
    private fun scaleUi() = width / 320f       // intro i wygrana: wirtualna szerokosc 320

    private fun render(c: Canvas) {
        when (state) {
            State.INTRO -> drawIntro(c)
            State.RACE, State.OVER -> drawRace(c)
            State.WIN -> drawWin(c)
        }
    }

    private fun fill(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) {
        p.color = color; p.style = Paint.Style.FILL
        c.drawRect(x, y, x + w, y + h, p)
    }

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.CENTER) {
        tp.textSize = size; tp.color = color; tp.textAlign = align
        c.drawText(s, x, y, tp)
    }

    private fun drawCar(c: Canvas, cx: Float, y: Float, body: Int, player: Boolean, w: Float = CAR_W, h: Float = CAR_H) {
        val x = cx - w / 2; val wh = h / 4 - 1
        fill(c, x - 2, y + h / 6, 3f, wh, Color.BLACK)
        fill(c, x + w - 1, y + h / 6, 3f, wh, Color.BLACK)
        fill(c, x - 2, y + h - h / 6 - wh, 3f, wh, Color.BLACK)
        fill(c, x + w - 1, y + h - h / 6 - wh, 3f, wh, Color.BLACK)
        p.color = body
        rect.set(x, y, x + w, y + h)
        c.drawRoundRect(rect, 5f, 5f, p)
        fill(c, x + 4, y + h / 4 - 1, w - 8, h / 6, Color.rgb(24, 28, 50))
        fill(c, x + 5, y + h - 9, w - 10, 4f, Color.rgb(24, 28, 50))
        if (!player) {
            fill(c, x + 2, y + h - 3, 5f, 3f, Color.RED)
            fill(c, x + w - 7, y + h - 3, 5f, 3f, Color.RED)
        }
    }

    private fun drawGift(c: Canvas, g: Gift) {
        val box = intArrayOf(Color.rgb(40, 90, 255), Color.YELLOW, Color.RED)[g.type]
        val ribbon = intArrayOf(Color.WHITE, Color.RED, Color.YELLOW)[g.type]
        val s = GIFT_SIZE; val x = g.x - s / 2; val y = g.y
        if ((gameMs / 120) % 2 == 0L) {
            line.color = box; line.strokeWidth = 1.5f
            rect.set(x - 3, y - 3, x + s + 3, y + s + 3)
            c.drawRoundRect(rect, 4f, 4f, line)
        }
        fill(c, x, y + 4, s, s - 4, box)
        fill(c, x - 1, y + 1, s + 2, 5f, box)
        fill(c, x + s / 2 - 2, y + 1, 4f, s - 1, ribbon)
        fill(c, x - 1, y + 3, s + 2, 2f, ribbon)
        p.color = ribbon
        c.drawCircle(x + s / 2 - 4, y, 3f, p); c.drawCircle(x + s / 2 + 4, y, 3f, p)
    }

    private fun drawParticles(c: Canvas) {
        for (pt in particles) {
            if (!pt.on) continue
            val t = pt.life.toFloat() / pt.maxLife
            when (pt.type) {
                PType.FIRE -> { p.color = if (t > 0.6f) pt.color else if (t > 0.3f) Color.rgb(255, 150, 0) else Color.RED; c.drawCircle(pt.x, pt.y, 1 + 4 * t, p) }
                PType.SPARK -> { line.color = pt.color; line.strokeWidth = 1.2f; c.drawLine(pt.x, pt.y, pt.x - pt.vx * 2, pt.y - pt.vy * 2, line) }
                PType.DEBRIS -> fill(c, pt.x - 1.5f, pt.y - 1.5f, 3f, 3f, pt.color)
                PType.SMOKE -> { p.color = Color.argb((160 * t).toInt() + 40, 128, 128, 128); c.drawCircle(pt.x, pt.y, 3 + 7 * (1 - t), p) }
                PType.RING -> {
                    val r = 4 + 30 * (1 - t)
                    if (pt.life > pt.maxLife - 3) { p.color = Color.WHITE; c.drawCircle(pt.x, pt.y, r + 6, p) }
                    line.strokeWidth = 2.5f; line.color = Color.YELLOW; c.drawCircle(pt.x, pt.y, r, line)
                    line.color = Color.rgb(255, 150, 0); c.drawCircle(pt.x, pt.y, r + 2, line)
                }
                PType.TEXT -> text(c, "+${pt.value}", pt.x, pt.y, 12f, pt.color)
                PType.LIFE -> text(c, "+1 ŻYCIE", pt.x, pt.y, 20f, if ((pt.life / 3) % 2 == 0) Color.GREEN else Color.WHITE)
                PType.GIFT -> text(c, arrayOf("MEGA AUTO!", "NOWY KOLOR!", "100 km/h...")[pt.value], pt.x, pt.y, 18f,
                    if ((pt.life / 3) % 2 == 0) pt.color else Color.WHITE)
                PType.LEVEL -> {
                    p.color = Color.argb(220, 0, 0, 0)
                    rect.set(pt.x - 74, pt.y - 28, pt.x + 74, pt.y + 26)
                    c.drawRoundRect(rect, 6f, 6f, p)
                    text(c, "POZIOM ${pt.value}", pt.x, pt.y, 22f, if ((pt.life / 4) % 2 == 0) Color.YELLOW else Color.CYAN)
                    text(c, if (pt.value == 2) "max 5 żyć, więcej aut" else "więcej aut", pt.x, pt.y + 16, 10f, Color.WHITE)
                }
            }
        }
    }

    private fun drawRace(c: Canvas) {
        val s = scaleRace(); val roadH = roadH(); val playerY = playerY()
        c.drawColor(Color.rgb(0, 100, 0))
        c.save()
        c.scale(s, s)
        val sx = if (shake > 0) rnd(-3, 4).toFloat() else 0f
        c.translate(ROAD_X + sx, 0f)

        fill(c, 0f, 0f, ROAD_W, roadH, Color.rgb(66, 66, 66))
        val off = roadOffset.toInt()
        var y = (off % 32) - 32
        while (y < roadH) {   // kraweznik czerwono-bialy
            fill(c, 0f, y.toFloat(), CURB_W, 16f, Color.RED); fill(c, 0f, y + 16f, CURB_W, 16f, Color.WHITE)
            fill(c, ROAD_W - CURB_W, y.toFloat(), CURB_W, 16f, Color.RED); fill(c, ROAD_W - CURB_W, y + 16f, CURB_W, 16f, Color.WHITE)
            y += 32
        }
        for (l in 1 until LANES) {   // przerywane linie
            val lx = CURB_W + LANE_W * l - 1
            var yy = (off % 40) - 40
            while (yy < roadH) { fill(c, lx, yy.toFloat(), 2f, 20f, Color.rgb(200, 200, 200)); yy += 40 }
        }

        gifts.forEach { if (it.on) drawGift(c, it) }
        val mega = megaOn() && state == State.RACE
        if (mega) {   // smugi predkosci
            line.color = Color.argb(160, 230, 230, 255); line.strokeWidth = 1f
            repeat(12) {
                val lx = rnd(CURB_W.toInt(), (ROAD_W - CURB_W).toInt()).toFloat(); val ly = rnd(roadH.toInt()).toFloat()
                c.drawLine(lx, ly, lx, ly + 18 + rnd(30), line)
            }
        }
        for (car in traffic) {
            if (!car.on) continue
            if (car.knocked) {
                c.save()
                c.rotate(car.angle * 180f / PI.toFloat(), car.x, car.y + CAR_H / 2)
                drawCar(c, car.x, car.y, car.color, false)
                c.restore()
                p.color = if (rnd(2) == 0) Color.rgb(255, 150, 0) else Color.YELLOW   // plomienie
                repeat(3) { c.drawCircle(car.x + rnd(-6, 7), car.y + CAR_H / 2 + rnd(-12, 13), 2f + rnd(3), p) }
            } else drawCar(c, car.x, car.y, car.color, false)
        }
        if (state == State.RACE && (invuln == 0 || (invuln / 4) % 2 == 0)) {
            if (mega) {
                val my = playerY + CAR_H - MEGA_H
                repeat(5) {
                    p.color = if (rnd(2) == 0) Color.rgb(255, 150, 0) else Color.YELLOW
                    c.drawCircle(carX + rnd((-MEGA_W / 3).toInt(), (MEGA_W / 3).toInt() + 1), my + MEGA_H + 2 + rnd(10), 2f + rnd(4), p)
                }
                drawCar(c, carX, my, if ((gameMs / 100) % 2 == 0L) playerColor else Color.WHITE, true, MEGA_W, MEGA_H)
            } else drawCar(c, carX, playerY, playerColor, true)
        }
        drawParticles(c)

        // liczniki prezentow
        var ty = HUD_H + 6
        if (megaOn()) { drawTimer(c, ty, Color.rgb(40, 90, 255), "MEGA ${fmt(megaUntil - gameMs)} s"); ty += 22 }
        if (slowOn()) drawTimer(c, ty, Color.RED, "100 km/h ${fmt(slowUntil - gameMs)} s")
        if (combo >= 2 && comboTimer > 0)
            text(c, "COMBO x$combo", ROAD_W / 2, HUD_H + 64, 22f, if ((comboTimer / 4) % 2 == 0) Color.MAGENTA else Color.YELLOW)

        if (state == State.OVER) {
            p.color = Color.argb(230, 0, 0, 0)
            rect.set(14f, roadH / 2 - 44, ROAD_W - 14, roadH / 2 + 40)
            c.drawRoundRect(rect, 8f, 8f, p)
            text(c, "KONIEC", ROAD_W / 2, roadH / 2 - 14, 26f, Color.RED)
            text(c, "wynik $score", ROAD_W / 2, roadH / 2 + 8, 14f, Color.WHITE)
            text(c, "dotknij = jeszcze raz", ROAD_W / 2, roadH / 2 + 28, 10f, Color.LTGRAY)
        }
        c.translate(-(ROAD_X + sx), 0f)
        drawHud(c, roadH)
        c.restore()
    }

    private fun fmt(ms: Long) = String.format("%.1f", ms / 1000f)

    private fun drawTimer(c: Canvas, y: Float, color: Int, s: String) {
        p.color = color
        rect.set(ROAD_W / 2 - 56, y, ROAD_W / 2 + 56, y + 18)
        c.drawRoundRect(rect, 4f, 4f, p)
        text(c, s, ROAD_W / 2, y + 13, 12f, Color.WHITE)
    }

    private fun drawHud(c: Canvas, roadH: Float) {
        // pasek gorny
        p.color = Color.argb(200, 0, 0, 0)
        c.drawRect(0f, 0f, WORLD_W, HUD_H, p)
        text(c, "$score", 8f, 15f, 14f, Color.WHITE, Paint.Align.LEFT)
        text(c, "rekord ${max(best, score)}", 8f, 28f, 9f, Color.rgb(170, 255, 170), Paint.Align.LEFT)
        text(c, "POZ. $level", WORLD_W / 2 + 6, 15f, 13f, Color.YELLOW)
        val kmh = if (state == State.RACE) (speed * KMH_PER_SPEED).roundToInt() else 0
        text(c, "$kmh km/h", WORLD_W / 2 + 6, 28f, 9f, Color.LTGRAY)
        p.color = Color.RED
        for (i in 0 until lives) { rect.set(WORLD_W - 16 - i * 14f, 10f, WORLD_W - 6 - i * 14f, 20f); c.drawRoundRect(rect, 2f, 2f, p) }

        // pionowy pasek postepu do wygranej przy prawej krawedzi
        val bx = ROAD_X + ROAD_W + 3; val bw = WORLD_W - bx - 3; val by = HUD_H + 6; val bh = roadH - by - 8
        p.color = Color.BLACK
        c.drawRect(bx, by, bx + bw, by + bh, p)
        val frac = min(score, WIN_SCORE).toFloat() / WIN_SCORE
        if (frac > 0) {
            p.shader = LinearGradient(0f, by + bh, 0f, by, intArrayOf(Color.GREEN, Color.YELLOW, Color.RED), null, Shader.TileMode.CLAMP)
            c.drawRect(bx, by + bh * (1 - frac), bx + bw, by + bh, p)
            p.shader = null
        }
        line.color = Color.WHITE; line.strokeWidth = 0.8f
        c.drawRect(bx, by, bx + bw, by + bh, line)
        for (l in 1 until WIN_LEVELS) { val ly = by + bh - l * bh / WIN_LEVELS; c.drawLine(bx - 2, ly, bx + 2, ly, line) }
    }

    private fun drawIntro(c: Canvas) {
        val s = scaleUi(); val h = height / s
        c.save(); c.scale(s, s)
        p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(Color.rgb(4, 10, 40), Color.rgb(20, 30, 70), Color.rgb(30, 30, 34)),
            floatArrayOf(0f, 0.55f, 0.56f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 320f, h, p)
        p.shader = null

        val cy = h * 0.46f
        // obrotowa platforma: znaczniki na krawedzi pokazuja, ze sie kreci
        val gy = cy + 52
        p.color = Color.rgb(50, 50, 56); rect.set(10f, gy - 34, 310f, gy + 34); c.drawOval(rect, p)
        line.color = Color.GRAY; line.strokeWidth = 1.5f; c.drawOval(rect, line)
        p.color = Color.YELLOW
        for (i in 0 until 12) {
            val a = introAngle + i * PI.toFloat() / 6
            c.drawCircle(160 + cos(a) * 140, gy + sin(a) * 30, 2f, p)
        }
        model.draw(c, 160f, cy, 300f, introAngle)

        text(c, "TURBO TRIKI", 160f, 52f, 34f, Color.YELLOW)
        text(c, "rekord $best", 160f, 76f, 14f, Color.rgb(180, 190, 200))
        val blink = (gameMs / 500) % 2 == 0L
        text(c, "Dotknij ekranu, aby zacząć", 160f, h - 64, 16f, if (blink) Color.WHITE else Color.GREEN)
        text(c, "przechylaj telefon = skręt", 160f, h - 42, 11f, Color.LTGRAY)
        text(c, "przytrzymaj palec = turbo", 160f, h - 26, 11f, Color.LTGRAY)
        if (tiltSensor == null) text(c, "Brak czujnika ruchu w tym telefonie", 160f, h - 8, 10f, Color.RED)
        c.restore()
    }

    // ludzik: biodra w (x, y), faza t w sekundach
    private fun drawDancer(c: Canvas, x: Float, y: Float, t: Float, shirt: Int) {
        val beat = t * 2 * PI.toFloat() * 1.6f
        val hy = y - abs(sin(beat)) * 8
        val sway = sin(beat) * 0.25f
        val sx = x + sin(sway) * 44; val sy = hy - cos(sway) * 44
        val skin = Color.rgb(255, 205, 150); val pants = Color.rgb(40, 76, 250)

        fun seg(x0: Float, y0: Float, x1: Float, y1: Float, w: Float, col: Int) {
            line.color = col; line.strokeWidth = w; c.drawLine(x0, y0, x1, y1, line)
        }
        for (side in intArrayOf(-1, 1)) {   // nogi na zmiane zgiete, stopy przytupuja
            val lift = max(0f, sin(beat + if (side > 0) PI.toFloat() else 0f))
            val kx = x + side * (10 + lift * 8); val ky = hy + 24 - lift * 8
            val fx = x + side * 14; val fy = y + 46 - lift * 10
            seg(x + side * 4, hy, kx, ky, 6f, pants); seg(kx, ky, fx, fy, 6f, pants)
            p.color = Color.BLACK
            rect.set(fx - if (side < 0) 10 else 0, fy - 2, fx + if (side < 0) 1 else 11, fy + 3); c.drawRoundRect(rect, 2f, 2f, p)
        }
        seg(x, hy, sx, sy, 12f, shirt)
        for (side in intArrayOf(-1, 1)) {   // rece machaja nad glowa naprzemiennie
            val a = -PI.toFloat() / 2 + side * (0.6f + 0.7f * sin(beat * 2 + if (side > 0) 0f else PI.toFloat()))
            val ex = sx + cos(a + side * 0.5f) * 20; val ey = sy + sin(a + side * 0.5f) * 20 + 6
            val hx = ex + cos(a) * 20; val hy2 = ey + sin(a) * 20
            seg(sx, sy + 4, ex, ey, 5f, shirt); seg(ex, ey, hx, hy2, 4f, skin)
            p.color = skin; c.drawCircle(hx, hy2, 3f, p)
        }
        val gx = sx + sin(beat * 2) * 3; val gy = sy - 16
        p.color = skin; c.drawCircle(gx, gy, 13f, p)
        p.color = Color.rgb(100, 50, 0); rect.set(gx - 13, gy - 14, gx + 13, gy - 4); c.drawRoundRect(rect, 6f, 6f, p)
        p.color = Color.BLACK; c.drawCircle(gx - 5, gy - 2, 2f, p); c.drawCircle(gx + 5, gy - 2, 2f, p)
        line.color = Color.BLACK; line.strokeWidth = 1.5f
        rect.set(gx - 7, gy - 5, gx + 7, gy + 7); c.drawArc(rect, 30f, 120f, false, line)   // usmiech
    }

    private fun drawWin(c: Canvas) {
        val s = scaleUi(); val h = height / s
        val t = (gameMs - winAt) / 1000f
        c.save(); c.scale(s, s)
        c.drawColor(Color.rgb(8, 0, 48))
        for (i in 0 until 4) {   // swiatla disco
            val a = t * (0.8f + i * 0.3f) + i * PI.toFloat() / 2
            p.color = (PARTY[(i + t.toInt()) % 8] and 0x00FFFFFF) or (0x99 shl 24)
            c.drawCircle(160 + cos(a) * 120, h * 0.45f + sin(a * 1.3f) * 90, 46f, p)
        }
        val floor = h * 0.72f
        fill(c, 0f, floor, 320f, h - floor, Color.rgb(34, 34, 38))
        for (i in 0 until 8) fill(c, i * 40f, floor, 40f, 6f, if ((i + (t * 4).toInt()) % 2 == 0) Color.MAGENTA else Color.CYAN)

        drawDancer(c, 160f, floor - 46, t, PARTY[(t * 2).toInt() % 8])

        for (cf in confetti) fill(c, cf.x, cf.y, cf.size, cf.size + 1, cf.color)

        text(c, "GRATULACJE!", 160f, 60f, 34f, PARTY[(t * 6).toInt() % 8])
        text(c, "Wszystkie 10 poziomów ukończone!", 160f, 86f, 14f, Color.WHITE)
        text(c, "wynik $winScore", 160f, 106f, 14f, Color.WHITE)
        if (t > 2f && (t * 2).toInt() % 2 == 0) text(c, "dotknij = nowa gra", 160f, h - 20, 15f, Color.WHITE)
        c.restore()
    }
}
