package ai.antigem.ui.settings

import ai.antigem.i18n.L
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/*
 * The Gem Vault: the game behind the About easter egg (the icon, 5 taps → gem rain → here). Drag the crystal cradle,
 * catch gems (gold is rare and worth the most), dodge the cracked stones: three of those and the vault closes. Catches
 * in a row build a combo. The best score is kept. Everything here exists only while the vault is open, and the game
 * stands still while the app is in the background.
 */

private enum class VaultScreen { INTRO, PLAYING, OVER }

private const val KIND_GEM = 0
private const val KIND_SAPPHIRE = 1
private const val KIND_GOLD = 2
private const val KIND_STONE = 3

private val GEM_COLORS = listOf(Color(0xFF34D399), Color(0xFFF43F5E), Color(0xFFA78BFA), Color(0xFFF472B6), Color(0xFF2DD4BF))
private val SAPPHIRE = Color(0xFF60A5FA)
private val GOLD = Color(0xFFFFC94A)
private val STONE = Color(0xFF3B3946)

private class Falling(var x: Float, var y: Float, val vy: Float, val size: Float, val kind: Int, val color: Color, var t: Float, val wobble: Float)
private class Spark(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, val color: Color, val r: Float)
private class FloatText(var x: Float, var y: Float, var life: Float, val text: String, val color: Color)
private class Star(val x: Float, var y: Float, val r: Float, val speed: Float, val phase: Float)

/** The playfield's own things (not snapshot state: [VaultContent]'s frame counter redraws them). */
private class VaultWorld {
    var w = 0f
    var h = 0f
    var dp = 1f
    var catcherX = 0f
    var targetX = 0f
    var elapsed = 0f
    var spawnIn = 0f
    var shake = 0f
    var time = 0f
    var catchPulse = 0f
    val items = ArrayList<Falling>()
    val sparks = ArrayList<Spark>()
    val texts = ArrayList<FloatText>()
    val stars = ArrayList<Star>()
    val rnd = Random(System.nanoTime())

    val catcherY get() = h - 120f * dp
    val catcherHalf get() = 54f * dp

    fun resize(width: Float, height: Float, density: Float) {
        val first = w == 0f
        w = width; h = height; dp = density
        if (first) {
            catcherX = w / 2; targetX = w / 2
            repeat(90) { stars += Star(rnd.nextFloat(), rnd.nextFloat() * h, (0.6f + rnd.nextFloat() * 1.4f) * dp, (4f + rnd.nextFloat() * 14f) * dp, rnd.nextFloat() * 6.28f) }
        }
    }

    fun burst(x: Float, y: Float, color: Color, n: Int, power: Float) {
        repeat(n) {
            val a = rnd.nextFloat() * 2 * PI.toFloat()
            val v = (60f + rnd.nextFloat() * 220f) * dp * power
            sparks += Spark(x, y, cos(a) * v, sin(a) * v - 120f * dp, 0.5f + rnd.nextFloat() * 0.4f, color, (1.5f + rnd.nextFloat() * 2.5f) * dp)
        }
    }
}

@Composable
internal fun GemVaultGame(onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false)
    ) {
        // full screen and no dimming around it
        val view = LocalView.current
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.setDimAmount(0f) }
        VaultContent(onClose)
    }
}

@Composable
private fun VaultContent(onClose: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("gem_vault", Context.MODE_PRIVATE) }
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current.density
    val textMeasurer = rememberTextMeasurer()
    val world = remember { VaultWorld() }

    var screen by remember { mutableStateOf(VaultScreen.INTRO) }
    var best by remember { mutableIntStateOf(prefs.getInt("best", 0)) }
    var score by remember { mutableIntStateOf(0) }
    var lives by remember { mutableIntStateOf(3) }
    var combo by remember { mutableIntStateOf(0) }
    var newBest by remember { mutableStateOf(false) }
    var frame by remember { mutableLongStateOf(0L) }
    var paused by remember { mutableStateOf(false) }

    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { paused = true }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { paused = false }

    fun start() {
        world.items.clear(); world.sparks.clear(); world.texts.clear()
        world.elapsed = 0f; world.spawnIn = 0.7f; world.shake = 0f
        score = 0; lives = 3; combo = 0; newBest = false
        screen = VaultScreen.PLAYING
    }

    fun gameOver() {
        if (score > best) {
            best = score
            newBest = true
            prefs.edit().putInt("best", score).apply()
        }
        screen = VaultScreen.OVER
    }

    fun spawn() {
        val r = world.rnd
        val d = (world.elapsed / 70f).coerceAtMost(1f)
        val stoneChance = 0.17f + 0.16f * d
        val roll = r.nextFloat()
        val kind = when {
            roll < stoneChance -> KIND_STONE
            roll < stoneChance + 0.05f -> KIND_GOLD
            roll < stoneChance + 0.27f -> KIND_SAPPHIRE
            else -> KIND_GEM
        }
        val color = when (kind) {
            KIND_STONE -> STONE
            KIND_GOLD -> GOLD
            KIND_SAPPHIRE -> SAPPHIRE
            else -> GEM_COLORS[r.nextInt(GEM_COLORS.size)]
        }
        val size = (if (kind == KIND_STONE) 30f else 26f + r.nextFloat() * 8f) * world.dp
        val margin = 24f * world.dp
        world.items += Falling(
            x = margin + r.nextFloat() * (world.w - 2 * margin),
            y = -size,
            vy = world.h * (0.30f + 0.34f * d) * (0.85f + r.nextFloat() * 0.35f) * (if (kind == KIND_GOLD) 1.15f else 1f),
            size = size, kind = kind, color = color, t = r.nextFloat() * 6f, wobble = 0.8f + r.nextFloat() * 1.6f
        )
        world.spawnIn = (0.85f - 0.5f * d) * (0.7f + r.nextFloat() * 0.5f)
    }

    fun step(dt: Float) {
        world.elapsed += dt
        world.spawnIn -= dt
        if (world.spawnIn <= 0f) spawn()
        val cy = world.catcherY
        val half = world.catcherHalf
        val it = world.items.iterator()
        while (it.hasNext()) {
            val f = it.next()
            f.y += f.vy * dt
            f.t += dt
            val inBand = f.y + f.size * 0.5f >= cy - 6f * world.dp && f.y - f.size * 0.5f <= cy + 16f * world.dp
            if (inBand && abs(f.x - world.catcherX) < half + f.size * 0.25f) {
                it.remove()
                if (f.kind == KIND_STONE) {
                    lives -= 1
                    combo = 0
                    world.shake = 0.35f
                    world.burst(f.x, cy, Color(0xFF8B8A99), 18, 1.1f)
                    world.texts += FloatText(f.x, cy - 30f * world.dp, 1f, "−1 ♥", Color(0xFFFF6B6B))
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (lives <= 0) { gameOver(); return }
                } else {
                    combo += 1
                    val mult = 1 + (combo / 5).coerceAtMost(4)
                    val base = when (f.kind) { KIND_GOLD -> 5; KIND_SAPPHIRE -> 2; else -> 1 }
                    val pts = base * mult
                    score += pts
                    world.catchPulse = 1f
                    world.burst(f.x, cy, f.color, if (f.kind == KIND_GOLD) 26 else 12, if (f.kind == KIND_GOLD) 1.4f else 1f)
                    world.texts += FloatText(f.x, cy - 30f * world.dp, 1f, "+$pts", if (f.kind == KIND_GOLD) GOLD else Color.White)
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            } else if (f.y - f.size > world.h) {
                it.remove()
                // a gem that got away ends the combo
                if (f.kind != KIND_STONE) combo = 0
            }
        }
    }

    // the loop: the sky always moves, the game only while playing (and not in the background)
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
                last = now
                if (paused) return@withFrameNanos
                world.time += dt
                world.stars.forEach { s -> s.y += s.speed * dt; if (s.y > world.h) s.y -= world.h }
                world.catcherX += (world.targetX - world.catcherX) * min(1f, dt * 18f)
                world.shake = (world.shake - dt).coerceAtLeast(0f)
                world.catchPulse = (world.catchPulse - dt * 3f).coerceAtLeast(0f)
                if (screen == VaultScreen.PLAYING) step(dt)
                val sp = world.sparks.iterator()
                while (sp.hasNext()) {
                    val s = sp.next()
                    s.life -= dt
                    if (s.life <= 0f) { sp.remove(); continue }
                    s.vy += 520f * world.dp * dt
                    s.x += s.vx * dt; s.y += s.vy * dt
                }
                val tx = world.texts.iterator()
                while (tx.hasNext()) {
                    val t = tx.next()
                    t.life -= dt * 1.2f
                    t.y -= 50f * world.dp * dt
                    if (t.life <= 0f) tx.remove()
                }
                frame = now
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0820))
            .onSizeChanged { world.resize(it.width.toFloat(), it.height.toFloat(), density) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    world.targetX = down.position.x
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull() ?: break
                        if (!c.pressed) break
                        world.targetX = c.position.x
                        c.consume()
                    }
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // read, so every frame of the loop redraws
            if (frame < 0L) return@Canvas
            drawSky(world)
            val shakeX = if (world.shake > 0f) sin(world.time * 90f) * 10f * world.dp * (world.shake / 0.35f) else 0f
            translate(left = shakeX) {
                world.items.forEach { f ->
                    if (f.kind == KIND_STONE) drawStone(Offset(f.x, f.y), f.size, f.t)
                    else drawGem(Offset(f.x, f.y), f.size, f.color, sin(f.t * f.wobble) * 14f, f.kind == KIND_GOLD, world.time)
                }
                if (screen != VaultScreen.INTRO) drawCradle(world)
                world.sparks.forEach { s -> drawCircle(s.color.copy(alpha = (s.life * 1.6f).coerceIn(0f, 1f)), s.r, Offset(s.x, s.y)) }
                world.texts.forEach { t ->
                    val layout = textMeasurer.measure(t.text, TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Black, color = t.color.copy(alpha = t.life.coerceIn(0f, 1f))))
                    drawText(layout, topLeft = Offset(t.x - layout.size.width / 2f, t.y - layout.size.height / 2f))
                }
            }
        }

        // HUD
        if (screen == VaultScreen.PLAYING) {
            Column(Modifier.systemBarsPadding().padding(start = 20.dp, top = 12.dp)) {
                Text("$score", fontSize = 40.sp, fontWeight = FontWeight.Black, color = Color.White)
                if (combo >= 5) {
                    Text(L.settings.gemVault.combo(1 + (combo / 5).coerceAtMost(4)), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = GOLD)
                }
            }
            Row(Modifier.align(Alignment.TopEnd).systemBarsPadding().padding(top = 22.dp, end = 64.dp)) {
                repeat(3) { i ->
                    Text("♥", fontSize = 22.sp, color = if (i < lives) Color(0xFFFF5C7A) else Color.White.copy(alpha = 0.18f), modifier = Modifier.padding(start = 4.dp))
                }
            }
        }

        // the start screen
        AnimatedVisibility(screen == VaultScreen.INTRO, enter = fadeIn(tween(500)), exit = fadeOut(tween(300))) {
            IntroScreen(best = best, onStart = { start() })
        }
        // the end
        AnimatedVisibility(screen == VaultScreen.OVER, enter = fadeIn(tween(400)) + scaleIn(tween(400), initialScale = 0.92f), exit = fadeOut(tween(200))) {
            OverScreen(score = score, best = best, newBest = newBest, onAgain = { start() }, onClose = onClose)
        }

        IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).systemBarsPadding().padding(8.dp)) {
            Icon(Icons.Filled.Close, L.common.close, tint = Color.White.copy(alpha = 0.8f))
        }
    }
}

@Composable
private fun IntroScreen(best: Int, onStart: () -> Unit) {
    val pulse = rememberInfiniteTransition(label = "vaultIntro")
    val glow by pulse.animateFloat(0.45f, 1f, infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "glow")
    val spin by pulse.animateFloat(0f, 360f, infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "spin")
    Box(
        Modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onStart),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
            Canvas(Modifier.size(140.dp)) {
                val c = Offset(size.width / 2, size.height / 2)
                drawCircle(Brush.radialGradient(listOf(GOLD.copy(alpha = 0.35f * glow), Color.Transparent), c, size.minDimension / 2), size.minDimension / 2, c)
                // light rays turning slowly behind the gem
                rotate(spin, c) {
                    repeat(8) { i ->
                        rotate(i * 45f, c) {
                            drawLine(Brush.verticalGradient(listOf(GOLD.copy(alpha = 0.28f * glow), Color.Transparent), c.y - size.height / 2, c.y),
                                Offset(c.x, c.y), Offset(c.x, c.y - size.height / 2), strokeWidth = 3.dp.toPx())
                        }
                    }
                }
                drawGem(c, 64.dp.toPx(), GOLD, 0f, gold = true, time = spin / 40f)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                L.settings.gemVault.title,
                style = TextStyle(
                    brush = Brush.linearGradient(listOf(Color(0xFFFFE6A3), GOLD, Color(0xFFF472B6))),
                    fontSize = 36.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center
                )
            )
            Spacer(Modifier.height(8.dp))
            Text(L.settings.gemVault.tagline, fontSize = 15.sp, color = Color.White.copy(alpha = 0.8f), textAlign = TextAlign.Center)
            if (best > 0) {
                Spacer(Modifier.height(6.dp))
                Text(L.settings.gemVault.best(best), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = GOLD.copy(alpha = 0.9f))
            }
            Spacer(Modifier.height(40.dp))
            Text(
                L.settings.gemVault.tapToStart,
                fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White,
                modifier = Modifier.graphicsLayer { alpha = glow }
            )
            Spacer(Modifier.height(10.dp))
            Text(L.settings.gemVault.howTo, fontSize = 12.sp, color = Color.White.copy(alpha = 0.5f))
        }
    }
}

@Composable
private fun OverScreen(score: Int, best: Int, newBest: Boolean, onAgain: () -> Unit, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
        val shape = RoundedCornerShape(28.dp)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .padding(28.dp)
                .widthIn(max = 360.dp)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(Color(0xFF231A4A), Color(0xFF140F2C))))
                .border(1.dp, Brush.linearGradient(listOf(GOLD.copy(alpha = 0.7f), Color(0xFFA78BFA).copy(alpha = 0.5f))), shape)
                .padding(horizontal = 28.dp, vertical = 26.dp)
        ) {
            Text(L.settings.gemVault.gameOver, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.75f))
            Spacer(Modifier.height(6.dp))
            Text("$score", fontSize = 64.sp, fontWeight = FontWeight.Black, color = Color.White)
            Text(
                if (newBest) L.settings.gemVault.newBest else L.settings.gemVault.best(best),
                fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (newBest) GOLD else Color.White.copy(alpha = 0.6f)
            )
            Spacer(Modifier.height(24.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(Color(0xFFF59E0B), Color(0xFFF472B6))))
                    .clickable(onClick = onAgain)
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) { Text(L.settings.gemVault.playAgain, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White) }
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.fillMaxWidth().clip(CircleShape).clickable(onClick = onClose).padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) { Text(L.common.close, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.7f)) }
        }
    }
}

// ------------------------------------------------------------------ drawing

private fun DrawScope.drawSky(world: VaultWorld) {
    drawRect(Brush.verticalGradient(listOf(Color(0xFF0B0820), Color(0xFF1A1240), Color(0xFF2B1452))))
    val t = world.time
    // two slow nebulas
    val n1 = Offset(size.width * (0.25f + 0.08f * sin(t * 0.13f)), size.height * (0.28f + 0.05f * cos(t * 0.11f)))
    val n2 = Offset(size.width * (0.78f + 0.06f * cos(t * 0.09f)), size.height * (0.62f + 0.06f * sin(t * 0.12f)))
    drawCircle(Brush.radialGradient(listOf(Color(0xFF7C3AED).copy(alpha = 0.22f), Color.Transparent), n1, size.width * 0.6f), size.width * 0.6f, n1)
    drawCircle(Brush.radialGradient(listOf(Color(0xFF14B8A6).copy(alpha = 0.16f), Color.Transparent), n2, size.width * 0.55f), size.width * 0.55f, n2)
    world.stars.forEach { s ->
        val a = 0.25f + 0.75f * (0.5f + 0.5f * sin(t * 2.2f + s.phase))
        drawCircle(Color.White.copy(alpha = a * 0.85f), s.r, Offset(s.x * size.width, s.y))
    }
    // the floor's glow
    val floor = Offset(size.width / 2, size.height)
    drawCircle(Brush.radialGradient(listOf(Color(0xFFF472B6).copy(alpha = 0.18f), Color.Transparent), floor, size.width * 0.7f), size.width * 0.7f, floor)
}

/** A faceted gem with a glow; [tilt] in degrees, gold ones sparkle. */
private fun DrawScope.drawGem(c: Offset, s: Float, color: Color, tilt: Float, gold: Boolean, time: Float) {
    val glowR = s * (if (gold) 1.5f else 1.1f)
    drawCircle(Brush.radialGradient(listOf(color.copy(alpha = if (gold) 0.55f else 0.35f), Color.Transparent), c, glowR), glowR, c)
    rotate(tilt, c) {
        val h = s * 0.5f
        val body = gemPath(c, s)
        drawPath(body, Brush.verticalGradient(listOf(lerpWhite(color, 0.25f), color, darker(color, 0.35f)), c.y - h, c.y + h))
        // the table (top facet)
        val table = Path().apply {
            moveTo(c.x - h * 0.55f, c.y - h * 0.7f); lineTo(c.x + h * 0.55f, c.y - h * 0.7f)
            lineTo(c.x + h * 0.32f, c.y - h * 0.15f); lineTo(c.x - h * 0.32f, c.y - h * 0.15f); close()
        }
        drawPath(table, Color.White.copy(alpha = 0.32f))
        // the shaded left side
        val side = Path().apply {
            moveTo(c.x - h, c.y - h * 0.15f); lineTo(c.x - h * 0.32f, c.y - h * 0.15f); lineTo(c.x, c.y + h); close()
        }
        drawPath(side, Color.Black.copy(alpha = 0.16f))
        val facet = Color.White.copy(alpha = 0.3f)
        val sw = 1f.coerceAtLeast(s / 40f)
        drawLine(facet, Offset(c.x - h, c.y - h * 0.15f), Offset(c.x + h, c.y - h * 0.15f), sw)
        drawLine(facet, Offset(c.x - h * 0.32f, c.y - h * 0.15f), Offset(c.x, c.y + h), sw)
        drawLine(facet, Offset(c.x + h * 0.32f, c.y - h * 0.15f), Offset(c.x, c.y + h), sw)
        drawPath(body, Color.White.copy(alpha = 0.55f), style = Stroke(width = sw * 1.2f))
    }
    // a twinkle on its corner
    val tw = if (gold) 0.6f + 0.4f * sin(time * 6f) else (sin(time * 3f + c.x) - 0.6f).coerceAtLeast(0f) * 2.5f
    if (tw > 0.05f) {
        val p = Offset(c.x - s * 0.22f, c.y - s * 0.3f)
        val l = s * 0.28f * tw
        drawLine(Color.White.copy(alpha = tw.coerceAtMost(1f)), Offset(p.x - l, p.y), Offset(p.x + l, p.y), 1.5f)
        drawLine(Color.White.copy(alpha = tw.coerceAtMost(1f)), Offset(p.x, p.y - l), Offset(p.x, p.y + l), 1.5f)
    }
}

/** A cracked stone with a faint red warning glow. */
private fun DrawScope.drawStone(c: Offset, s: Float, t: Float) {
    val r = s * 0.5f
    drawCircle(Brush.radialGradient(listOf(Color(0xFFEF4444).copy(alpha = 0.28f), Color.Transparent), c, r * 2f), r * 2f, c)
    rotate(t * 60f, c) {
        val path = Path().apply {
            val k = listOf(1f, 0.82f, 0.95f, 0.78f, 1f, 0.86f, 0.92f)
            k.forEachIndexed { i, m ->
                val a = i * (2 * PI / k.size).toFloat()
                val p = Offset(c.x + cos(a) * r * m, c.y + sin(a) * r * m)
                if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
            }
            close()
        }
        drawPath(path, Brush.radialGradient(listOf(Color(0xFF5A5866), STONE, Color(0xFF1E1C26)), Offset(c.x - r * 0.3f, c.y - r * 0.3f), r * 1.4f))
        val crack = Color(0xFFFF7A7A).copy(alpha = 0.75f)
        val w = 1.4f.coerceAtLeast(s / 26f)
        drawLine(crack, Offset(c.x - r * 0.5f, c.y - r * 0.4f), Offset(c.x, c.y), w)
        drawLine(crack, Offset(c.x, c.y), Offset(c.x + r * 0.15f, c.y + r * 0.55f), w)
        drawLine(crack, Offset(c.x, c.y), Offset(c.x + r * 0.5f, c.y - r * 0.2f), w)
    }
}

/** The crystal cradle the player moves. */
private fun DrawScope.drawCradle(world: VaultWorld) {
    val x = world.catcherX
    val y = world.catcherY
    val hw = world.catcherHalf
    val dp = world.dp
    val pulse = world.catchPulse
    drawOval(
        Brush.radialGradient(listOf(Color(0xFF67E8F9).copy(alpha = 0.35f + 0.3f * pulse), Color.Transparent), Offset(x, y + 10f * dp), hw * 1.6f),
        topLeft = Offset(x - hw * 1.6f, y - 30f * dp), size = Size(hw * 3.2f, hw * 1.6f)
    )
    val bowl = Path().apply {
        moveTo(x - hw, y)
        cubicTo(x - hw * 0.9f, y + 30f * dp, x + hw * 0.9f, y + 30f * dp, x + hw, y)
        lineTo(x + hw - 9f * dp, y)
        cubicTo(x + hw * 0.7f, y + 18f * dp, x - hw * 0.7f, y + 18f * dp, x - hw + 9f * dp, y)
        close()
    }
    drawPath(bowl, Brush.horizontalGradient(listOf(Color(0xFF67E8F9), Color(0xFFA78BFA), Color(0xFFF472B6)), x - hw, x + hw))
    drawPath(bowl, Color.White.copy(alpha = 0.6f), style = Stroke(width = 1.4f * dp))
    // the rim's light
    drawLine(Color.White.copy(alpha = 0.55f + 0.45f * pulse), Offset(x - hw + 4f * dp, y), Offset(x + hw - 4f * dp, y), 2f * dp)
}

private fun lerpWhite(c: Color, f: Float) = Color(c.red + (1 - c.red) * f, c.green + (1 - c.green) * f, c.blue + (1 - c.blue) * f, c.alpha)
private fun darker(c: Color, f: Float) = Color(c.red * (1 - f), c.green * (1 - f), c.blue * (1 - f), c.alpha)
