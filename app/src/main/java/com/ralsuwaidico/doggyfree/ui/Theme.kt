package com.ralsuwaidico.doggyfree.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ralsuwaidico.doggyfree.core.Quality
import com.ralsuwaidico.doggyfree.warnings.Zone

/**
 * Doggyfree design tokens. One palette drives every screen.
 * bg = screen, panel = instrument panels/tiles, cardHi = pressed/selected surfaces,
 * accent = active navigation and primary actions (restrained), caution/critical are reserved for warnings.
 */
data class Palette(
    val bg: Color, val card: Color, val cardHi: Color, val text: Color, val dim: Color, val accent: Color,
    val normal: Color, val caution: Color, val critical: Color, val line: Color,
    val mapBg: Color, val track: Color, val route: Color, val isDay: Boolean = false,
)

val NightPalette = Palette(
    bg = Color(0xFF090E12), card = Color(0xFF131C24), cardHi = Color(0xFF1E2A33), text = Color(0xFFF3F6F8), dim = Color(0xFF8FA1AD),
    accent = Color(0xFF6FDEB3), normal = Color(0xFF6FDEB3), caution = Color(0xFFEFBB66), critical = Color(0xFFEE6B65), line = Color(0xFF2A3640),
    mapBg = Color(0xFF16222B), track = Color(0xFFEFBB66), route = Color(0xFF4FA3E6),
)
val DayPalette = Palette(
    bg = Color(0xFFF4F6F7), card = Color(0xFFFFFFFF), cardHi = Color(0xFFE1E7EB), text = Color(0xFF000000), dim = Color(0xFF3B4650),
    accent = Color(0xFF00785A), normal = Color(0xFF00785A), caution = Color(0xFFA35F00), critical = Color(0xFFC0001A), line = Color(0xFFC3CCD2),
    mapBg = Color(0xFFE7E1D3), track = Color(0xFFB35A00), route = Color(0xFF0057B8), isDay = true,
)
val RedPalette = Palette(
    bg = Color(0xFF000000), card = Color(0xFF100303), cardHi = Color(0xFF1E0606), text = Color(0xFFFF4A3A), dim = Color(0xFF9A2A20), accent = Color(0xFFFF5A3C),
    normal = Color(0xFFC23A2C), caution = Color(0xFFFF8A3C), critical = Color(0xFFFF1A1A), line = Color(0xFF330C08),
    mapBg = Color(0xFF0A0101), track = Color(0xFFFF6A3C), route = Color(0xFFB03020),
)

val LocalPalette = compositionLocalOf { NightPalette }

/** Typography tokens: big tabular numbers, small spaced capitals for labels. */
object Type {
    val label = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
    val unit = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium)
    val number = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")
    val body = TextStyle(fontSize = 14.sp)
    val title = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold)
}

@Composable
fun DoggyTheme(p: Palette, content: @Composable () -> Unit) {
    val scheme = if (p.isDay) lightColorScheme(primary = p.accent, background = p.bg, surface = p.card, onSurface = p.text, onBackground = p.text, surfaceVariant = p.cardHi)
    else darkColorScheme(primary = p.accent, background = p.bg, surface = p.card, onSurface = p.text, onBackground = p.text, surfaceVariant = p.cardHi)
    androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

fun Palette.zone(z: Zone) = when (z) { Zone.NORMAL -> normal; Zone.CAUTION -> caution; Zone.CRITICAL -> critical }

fun Palette.quality(q: Quality) = when (q) {
    Quality.LIVE -> normal; Quality.ESTIMATED -> Color(0xFF65A8E6); Quality.CALCULATED -> Color(0xFF9B8CFF)
    Quality.STALE -> caution; Quality.UNAVAILABLE -> dim; Quality.SIMULATED -> Color(0xFFFF4FD8)
}

/** Fixed series colours: same sensor position = same colour everywhere. */
val SeriesColors = listOf(Color(0xFFEFBB66), Color(0xFF65A8E6), Color(0xFF65D5A7), Color(0xFFE57BB5), Color(0xFFB98CFF), Color(0xFFE6E07A))
