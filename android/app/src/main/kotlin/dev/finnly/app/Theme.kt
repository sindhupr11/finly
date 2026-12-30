package dev.finnly.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** The icon's own colours: green and gold from the gauge icon. The same by day and by night. */
object Brand {
    val bar = Color(0xFF17452F); val onBar = Color(0xFFF7F0DC)
    /** For the one thing on a screen I'm most likely to tap. */
    val accent = Color(0xFFF3D27A); val onAccent = Color(0xFF2E2300)
}

private val Dark = darkColorScheme(
    primary = Color(0xFF9AD5B4), onPrimary = Color(0xFF08301C), primaryContainer = Color(0xFF2A6045), onPrimaryContainer = Color(0xFFD9F3E3), inversePrimary = Color(0xFF1F6B47),
    secondary = Color(0xFF9AD5B4), onSecondary = Color(0xFF08301C), secondaryContainer = Color(0xFF2A6045), onSecondaryContainer = Color(0xFFD9F3E3),
    tertiary = Color(0xFFF3D27A), onTertiary = Color(0xFF3B2D00), tertiaryContainer = Brand.accent, onTertiaryContainer = Brand.onAccent,
    background = Color(0xFF0B1711), onBackground = Color(0xFFECF4EE), surface = Color(0xFF0B1711), onSurface = Color(0xFFECF4EE), surfaceVariant = Color(0xFF234234), onSurfaceVariant = Color(0xFFAFC4B7), surfaceTint = Color(0xFF9AD5B4),
    inverseSurface = Color(0xFFD2E2D8), inverseOnSurface = Color(0xFF12211A), outline = Color(0xFF739080), outlineVariant = Color(0xFF2C4A3B), surfaceBright = Color(0xFF2B4E3E), surfaceDim = Color(0xFF07100B),
    surfaceContainerLowest = Color(0xFF07100B), surfaceContainerLow = Color(0xFF10211A), surfaceContainer = Color(0xFF142A20), surfaceContainerHigh = Color(0xFF1B3529), surfaceContainerHighest = Color(0xFF234234),
)

private val Light = lightColorScheme(
    primary = Color(0xFF1F6B47), onPrimary = Color(0xFFFFFFFF), primaryContainer = Color(0xFFC6E8D4), onPrimaryContainer = Color(0xFF0B3822), inversePrimary = Color(0xFF9AD5B4),
    secondary = Color(0xFF1F6B47), onSecondary = Color(0xFFFFFFFF), secondaryContainer = Color(0xFFC6E8D4), onSecondaryContainer = Color(0xFF0B3822),
    tertiary = Color(0xFF735500), onTertiary = Color(0xFFFFFFFF), tertiaryContainer = Brand.accent, onTertiaryContainer = Brand.onAccent,
    background = Color(0xFFF4F9F5), onBackground = Color(0xFF12211A), surface = Color(0xFFF4F9F5), onSurface = Color(0xFF12211A), surfaceVariant = Color(0xFFD2E2D8), onSurfaceVariant = Color(0xFF47594F), surfaceTint = Color(0xFF1F6B47),
    inverseSurface = Color(0xFF234234), inverseOnSurface = Color(0xFFECF4EE), outline = Color(0xFF687B70), outlineVariant = Color(0xFFC1D1C7), surfaceBright = Color(0xFFF4F9F5), surfaceDim = Color(0xFFD2E2D8),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFECF4EE), surfaceContainer = Color(0xFFE4EFE7), surfaceContainerHigh = Color(0xFFDCE9E0), surfaceContainerHighest = Color(0xFFD2E2D8),
)

private val Shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(20.dp))

/** Follows the phone's dark mode, but not its colours. */
@Composable
fun FinnlyTheme(content: @Composable () -> Unit) = MaterialTheme(if (isSystemInDarkTheme()) Dark else Light, shapes = Shapes) { Surface(Modifier.fillMaxSize(), content = content) }

/** The bar at the top, in the colour of the icon. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Bar(title: String, back: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) = TopAppBar(
    { Text(title, Modifier.semantics { heading() }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }, navigationIcon = { if (back != null) BackButton(back) },
    // Buttons with only words normally use the main colour, which wouldn't show up here.
    actions = { MaterialTheme(MaterialTheme.colorScheme.copy(primary = Brand.onBar)) { actions() } },
    colors = TopAppBarDefaults.topAppBarColors(containerColor = Brand.bar, scrolledContainerColor = Brand.bar, titleContentColor = Brand.onBar, navigationIconContentColor = Brand.onBar, actionIconContentColor = Brand.onBar),
)

/** The floating button for adding something. */
@Composable
fun AddButton(text: String, tap: () -> Unit) = ExtendedFloatingActionButton(tap, containerColor = Brand.accent, contentColor = Brand.onAccent) { Text(text, fontWeight = FontWeight.SemiBold) }
