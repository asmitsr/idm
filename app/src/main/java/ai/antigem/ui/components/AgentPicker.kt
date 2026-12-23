package ai.antigem.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L

val ClaudeAccent = Color(0xFFD97757)

/** Antigravity's color across the app (same blue as its settings group). */
val AgyAccent = Color(0xFF3B82F6)

/** OpenCode's color across the app. */
val OpenCodeAccent = Color(0xFF10B981)

/** Codex's color across the app. */
val CodexAccent = Color(0xFF8B5CF6)

/** The Local agent's (on-device models) color across the app. */
val LocalAccent = Color(0xFF0EA5E9)

/** DeepSeek Harness's color across the app (DeepSeek's blue). */
val DshAccent = Color(0xFF4D6BFE)
val GeminiAccent = Color(0xFF4796E3)

fun AgentKind.label(): String = when (this) {
    AgentKind.AGY -> L.common.antigravity
    AgentKind.CLAUDE -> L.common.claudeCode
    AgentKind.OPENCODE -> "OpenCode"
    AgentKind.CODEX -> L.common.codex
    AgentKind.LOCAL -> L.common.onDevice
    AgentKind.DSH -> L.common.deepseekHarness
    AgentKind.GEMINI -> L.common.geminiCli
}

fun AgentKind.accent(): Color = when (this) {
    AgentKind.AGY -> AgyAccent
    AgentKind.CLAUDE -> ClaudeAccent
    AgentKind.OPENCODE -> OpenCodeAccent
    AgentKind.CODEX -> CodexAccent
    AgentKind.LOCAL -> LocalAccent
    AgentKind.DSH -> DshAccent
    AgentKind.GEMINI -> GeminiAccent
}

/**
 * Picker for the agent of a new chat: a row of round badges (the agent's own drawn mark in its color, its name below, a ring
 * on the chosen one). Shows only [agents] (the enabled ones) and nothing when there is a single one; [statusColors]
 * adds each agent's status dot and [statusLabels] its status for TalkBack ("Codex, Not installed"). More agents than
 * fit the width scroll sideways.
 */
@Composable
fun AgentPicker(
    selected: AgentKind,
    onSelect: (AgentKind) -> Unit,
    modifier: Modifier = Modifier,
    agents: Collection<AgentKind> = AgentKind.entries,
    statusColors: Map<AgentKind, Color> = emptyMap(),
    statusLabels: Map<AgentKind, String> = emptyMap()
) {
    if (agents.size < 2) return
    Row(
        // the whole width, the badges centered in it: a sideways drag bounces them (like Settings' lists), also when
        // they all fit, and slides them within the full width instead of cutting them at the row's own edges
        modifier = modifier
            .fillMaxWidth()
            .bouncyHorizontalScroll(rememberScrollState())
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.Top
    ) {
        AgentKind.entries.filter { it in agents }.forEach { agent ->
            AgentBadge(
                agent = agent,
                isSelected = agent == selected,
                statusColor = statusColors[agent],
                statusLabel = statusLabels[agent],
                onClick = { onSelect(agent) }
            )
        }
    }
}

/**
 * The empty chat's column: its last child (the slot of the new chat's [AgentPicker]) at the bottom, the others centered
 * as a group in the space above it, so the picker doesn't move when the card above it changes. Stacked from the top
 * when they don't fit (the column then scrolls).
 */
val CenteredAbovePinnedLast: Arrangement.Vertical = object : Arrangement.Vertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        if (sizes.isEmpty()) return
        val last = sizes.size - 1
        var group = 0
        for (i in 0 until last) group += sizes[i]
        var y = ((totalSize - sizes[last] - group) / 2).coerceAtLeast(0)
        for (i in 0 until last) {
            outPositions[i] = y
            y += sizes[i]
        }
        outPositions[last] = (totalSize - sizes[last]).coerceAtLeast(y)
    }
}

/**
 * Each agent's own mark, drawn here as simple vector shapes (no copied logo files):
 * Antigravity an orbit ring, Claude a sunburst, OpenCode code brackets, Codex a hexagon,
 * DeepSeek a wave, Gemini a four-point sparkle. On-device keeps its phone icon.
 */
@Composable
private fun AgentGlyph(agent: AgentKind, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width; val h = size.height
        val cx = w / 2f; val cy = h / 2f
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round)
        fun pt(x: Float, y: Float) = Offset(w * x, h * y)
        when (agent) {
            AgentKind.AGY -> {
                // orbit ring tilted, with a planet dot on it and a core dot
                drawArc(color = tint, startAngle = -30f, sweepAngle = 300f, useCenter = false,
                    topLeft = pt(0.08f, 0.22f), size = androidx.compose.ui.geometry.Size(w * 0.84f, h * 0.56f), style = stroke)
                drawCircle(color = tint, radius = w * 0.10f, center = pt(0.86f, 0.30f))
                drawCircle(color = tint, radius = w * 0.11f, center = Offset(cx, cy))
            }
            AgentKind.CLAUDE -> {
                // sunburst: eight rays of alternating length
                for (i in 0 until 8) {
                    val a = Math.toRadians((i * 45).toDouble())
                    val inner = w * 0.14f
                    val outer = if (i % 2 == 0) w * 0.46f else w * 0.34f
                    drawLine(color = tint,
                        start = Offset(cx + (inner * kotlin.math.cos(a)).toFloat(), cy + (inner * kotlin.math.sin(a)).toFloat()),
                        end = Offset(cx + (outer * kotlin.math.cos(a)).toFloat(), cy + (outer * kotlin.math.sin(a)).toFloat()),
                        strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                }
            }
            AgentKind.OPENCODE -> {
                // code brackets </> without the slash: < >
                val left = Path().apply { moveTo(w * 0.38f, h * 0.22f); lineTo(w * 0.16f, cy); lineTo(w * 0.38f, h * 0.78f) }
                val right = Path().apply { moveTo(w * 0.62f, h * 0.22f); lineTo(w * 0.84f, cy); lineTo(w * 0.62f, h * 0.78f) }
                drawPath(left, tint, style = stroke); drawPath(right, tint, style = stroke)
                drawCircle(color = tint, radius = w * 0.07f, center = Offset(cx, cy))
            }
            AgentKind.CODEX -> {
                // hexagon knot outline with a core dot
                val hex = Path()
                for (i in 0 until 6) {
                    val a = Math.toRadians((i * 60 - 90).toDouble())
                    val x = cx + (w * 0.42f * kotlin.math.cos(a)).toFloat()
                    val y = cy + (h * 0.42f * kotlin.math.sin(a)).toFloat()
                    if (i == 0) hex.moveTo(x, y) else hex.lineTo(x, y)
                }
                hex.close()
                drawPath(hex, tint, style = stroke)
                drawCircle(color = tint, radius = w * 0.10f, center = Offset(cx, cy))
            }
            AgentKind.DSH -> {
                // two stacked waves
                for (row in 0..1) {
                    val yBase = h * (0.38f + row * 0.26f)
                    val wave = Path().apply {
                        moveTo(w * 0.10f, yBase)
                        cubicTo(w * 0.28f, yBase - h * 0.18f, w * 0.40f, yBase + h * 0.10f, w * 0.55f, yBase)
                        cubicTo(w * 0.70f, yBase - h * 0.10f, w * 0.80f, yBase - h * 0.16f, w * 0.90f, yBase - h * 0.06f)
                    }
                    drawPath(wave, tint, style = stroke)
                }
            }
            AgentKind.GEMINI -> {
                // four-point sparkle
                val spark = Path().apply {
                    moveTo(cx, h * 0.06f)
                    quadraticBezierTo(cx, cy, w * 0.94f, cy)
                    quadraticBezierTo(cx, cy, cx, h * 0.94f)
                    quadraticBezierTo(cx, cy, w * 0.06f, cy)
                    quadraticBezierTo(cx, cy, cx, h * 0.06f)
                    close()
                }
                drawPath(spark, tint)
            }
            AgentKind.LOCAL -> Unit
        }
    }
}

@Composable
private fun AgentBadge(
    agent: AgentKind,
    isSelected: Boolean,
    statusColor: Color?,
    statusLabel: String?,
    onClick: () -> Unit
) {
    val accent = agent.accent()
    val name = agent.label()
    val description = if (statusLabel.isNullOrBlank()) name else "$name, $statusLabel"
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(58.dp)
            .clip(RoundedCornerShape(12.dp))
            // selectable: TalkBack says which agent is chosen (same tap and ripple as clickable)
            .selectable(selected = isSelected, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(vertical = 4.dp)
    ) {
        // the ring around the chosen agent, 2dp off its circle
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(52.dp)
                .clearAndSetSemantics {}
                .then(if (isSelected) Modifier.border(2.dp, accent, CircleShape) else Modifier)
        ) {
            Box(Modifier.size(44.dp)) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(if (isSelected) accent else accent.copy(alpha = 0.14f))
                ) {
                    val tint = if (isSelected) Color.White else accent
                    if (agent == AgentKind.LOCAL) {
                        Icon(imageVector = Icons.Outlined.PhoneAndroid, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                    } else {
                        AgentGlyph(agent = agent, tint = tint, modifier = Modifier.size(24.dp))
                    }
                }
                statusColor?.let { dot ->
                    // the dot sits on the circle's edge, cut out of it by a ring of the page's color
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.background)
                            .padding(2.dp)
                            .clip(CircleShape)
                            .background(dot)
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = name,
            fontSize = 10.5.sp,
            lineHeight = 12.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            modifier = Modifier.clearAndSetSemantics {}
        )
    }
}

/** Small badge marking a Claude Code conversation in lists. */
@Composable
fun ClaudeBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(ClaudeAccent.copy(alpha = 0.16f))
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(text = L.common.claude, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = ClaudeAccent)
    }
}
