// Placeholder assistant avatar for the white-label UI: a brand-coloured rounded tile with the "新" mark.
// Keeps the AgentFace(mood, modifier, animated) API and the mood-driven hop, shake and idle breathing.
package ai.manina.agent.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.sin

enum class Mood { Sleeping, Idle, Listening, Thinking, Acting, Success, Failure }

private val BrandTile = Color(0xFFB8660A)
private val BrandInk = Color.White

@Composable
fun AgentFace(mood: Mood, modifier: Modifier = Modifier, animated: Boolean = true) {
    var t by remember { mutableFloatStateOf(0f) }
    if (animated) LaunchedEffect(Unit) {
        val start = withFrameMillis { it }
        while (true) withFrameMillis { t = (it - start) / 1000f }
    }
    val hop = remember { Animatable(0f) }
    val shake = remember { Animatable(0f) }
    LaunchedEffect(mood) {
        if (!animated) return@LaunchedEffect
        when (mood) {
            Mood.Acting, Mood.Success -> repeat(if (mood == Mood.Success) 2 else 1) {
                hop.animateTo(-14f, spring(0.6f, 900f)); hop.animateTo(0f, spring(0.55f, 400f)); delay(40)
            }
            Mood.Failure -> { shake.animateTo(6f, spring(0.2f, 2500f)); shake.animateTo(0f, spring(0.4f, 300f)) }
            else -> {}
        }
    }
    val breathe = if (mood == Mood.Idle) 1f + 0.012f * sin(t * 1.6f) else 1f
    BoxWithConstraints(
        modifier
            .graphicsLayer {
                translationY = hop.value * density
                translationX = shake.value * density
                scaleX = breathe
                scaleY = breathe
            }
            .clip(RoundedCornerShape(percent = 22))
            .background(if (mood == Mood.Sleeping) BrandTile.copy(alpha = 0.6f) else BrandTile),
        contentAlignment = Alignment.Center,
    ) {
        val side = minOf(maxWidth, maxHeight)
        val fontSize = if (side.value.isFinite()) (side.value * 0.46f).coerceAtLeast(10f).sp else 24.sp
        Text("新", color = BrandInk, fontSize = fontSize, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
