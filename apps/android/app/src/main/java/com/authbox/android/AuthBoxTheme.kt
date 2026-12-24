package com.authbox.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Day = lightColorScheme(
    primary = Color(0xFF0B6B53), onPrimary = Color.White,
    primaryContainer = Color(0xFFD6F2E6), onPrimaryContainer = Color(0xFF063B2D),
    secondary = Color(0xFF51605A), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE9EDEB), onSecondaryContainer = Color(0xFF1F2A26),
    tertiary = Color(0xFF2B5F86), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFDCEAF6), onTertiaryContainer = Color(0xFF12344D),
    background = Color(0xFFF5F6F7), onBackground = Color(0xFF15191B),
    surface = Color(0xFFF5F6F7), onSurface = Color(0xFF15191B),
    surfaceBright = Color.White, surfaceDim = Color(0xFFDCE0E2),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF9FAFA),
    surfaceContainer = Color(0xFFEFF1F2), surfaceContainerHigh = Color(0xFFE9ECED),
    surfaceContainerHighest = Color(0xFFE2E6E8), surfaceVariant = Color(0xFFE6E9EB),
    onSurfaceVariant = Color(0xFF5A6368), outline = Color(0xFF8A9398), outlineVariant = Color(0xFFDDE1E4),
    inverseSurface = Color(0xFF23292C), inverseOnSurface = Color(0xFFF1F3F4),
    inversePrimary = Color(0xFF6FD9B0), surfaceTint = Color(0xFF0B6B53)
)

private val Night = darkColorScheme(
    primary = Color(0xFF6FD9B0), onPrimary = Color(0xFF00382A),
    primaryContainer = Color(0xFF0F4D3C), onPrimaryContainer = Color(0xFFC9F2E0),
    secondary = Color(0xFFB4C0BB), onSecondary = Color(0xFF1F2A26),
    secondaryContainer = Color(0xFF262D30), onSecondaryContainer = Color(0xFFD5DCD9),
    tertiary = Color(0xFF9CC8EA), onTertiary = Color(0xFF0C3049),
    tertiaryContainer = Color(0xFF1D4560), onTertiaryContainer = Color(0xFFD3E8F8),
    background = Color(0xFF0F1214), onBackground = Color(0xFFE6E9EA),
    surface = Color(0xFF0F1214), onSurface = Color(0xFFE6E9EA),
    surfaceBright = Color(0xFF353C40), surfaceDim = Color(0xFF0B0D0F),
    surfaceContainerLowest = Color(0xFF191D20), surfaceContainerLow = Color(0xFF15191B),
    surfaceContainer = Color(0xFF1C2124), surfaceContainerHigh = Color(0xFF242A2E),
    surfaceContainerHighest = Color(0xFF2D3439), surfaceVariant = Color(0xFF272D31),
    onSurfaceVariant = Color(0xFFA7B0B5), outline = Color(0xFF7A858B), outlineVariant = Color(0xFF2E353A),
    inverseSurface = Color(0xFFE6E9EA), inverseOnSurface = Color(0xFF1C2124),
    inversePrimary = Color(0xFF0B6B53), surfaceTint = Color(0xFF6FD9B0)
)

private val DefaultType = Typography()
private val AuthType = Typography(
    headlineLarge = DefaultType.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = DefaultType.headlineMedium.copy(fontWeight = FontWeight.Bold),
    headlineSmall = DefaultType.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = DefaultType.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = DefaultType.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = DefaultType.labelLarge.copy(fontWeight = FontWeight.SemiBold)
)

@Composable internal fun AuthBoxTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Night else Day,
        typography = AuthType,
        shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(24.dp)),
        content = content
    )
}

internal enum class AppGlyph(val drawing: String) {
    Vault("M5,3h14a2,2 0,0 1,2 2v14a2,2 0,0 1,-2 2H5a2,2 0,0 1,-2 -2V5a2,2 0,0 1,2 -2z M9,12a3,3 0,1 0,6 0a3,3 0,1 0,-6 0 M5,8h2 M5,16h2"),
    Lock("M6,10h12a1,1 0,0 1,1 1v8a1,1 0,0 1,-1 1H6a1,1 0,0 1,-1 -1v-8a1,1 0,0 1,1 -1z M8,10V7a4,4 0,0 1,8 0v3 M12,14v2"),
    User("M8,7a4,4 0,1 0,8 0a4,4 0,1 0,-8 0 M4,21v-2a8,6 0,0 1,16 0v2"),
    Cloud("M7,18a5,5 0,0 1,-1 -10a6,6 0,0 1,11 -1a5.5,5.5 0,0 1,0 11z"),
    Folder("M3,7V5h6l2,3h10v11H3z"),
    Tag("M3,3h8l10,10l-8,8L3,11z M7.5,7.5h0.1"),
    Scan("M3,8V3h5 M16,3h5v5 M21,16v5h-5 M8,21H3v-5 M6,12h12"),
    Image("M3,4h18v16H3z M3,16l5,-5l4,4l3,-3l6,6 M15,8h0.1"),
    Add("M12,5v14 M5,12h14"),
    Menu("M4,6h16 M4,12h16 M4,18h16"),
    Copy("M9,8h11v13H9z M16,4V3H4v13h1"),
    Search("M3,10a7,7 0,1 0,14 0a7,7 0,1 0,-14 0 M15,15l6,6"),
    Star("M12,3l2.7,5.7l6.3,0.9l-4.5,4.4l1.1,6.2l-5.6,-3l-5.6,3l1.1,-6.2L3,9.6l6.3,-0.9z"),
    More("M5,12h0.4 M11.8,12h0.4 M18.6,12h0.4"),
    Settings("M9,3h6l0.7,2.6l2,1.1l2.5,-0.6l2,4l-1.9,1.8v1.8l1.6,1.7l-2.1,3.7l-2.4,-0.6l-1.8,1L15,22H9l-0.6,-2.5l-1.9,-1.1l-2.4,0.6l-2.1,-3.7l1.8,-1.8v-1.8L2,10l2.1,-3.9l2.4,0.6l1.9,-1.1z M9,12a3,3 0,1 0,6 0a3,3 0,1 0,-6 0"),
    Back("M19,12H5 M11,5l-7,7l7,7"),
    Forward("M9,5l7,7l-7,7"),
    Download("M12,3v12 M7,10l5,5l5,-5 M4,16v5h16v-5"),
    Upload("M12,16V4 M7,9l5,-5l5,5 M4,16v5h16v-5"),
    Key("M3,8a5,5 0,1 0,10 0a5,5 0,1 0,-10 0 M12,12l9,9 M16,16l2,-2 M19,19l2,-2"),
    Shield("M12,2l8,3v6c0,5 -3.3,8.8 -8,11c-4.7,-2.2 -8,-6 -8,-11V5z M8.5,12l2.5,2.5l4.5,-5"),
    History("M3,10a9,9 0,1 1,0.5 6 M3,4v6h6 M12,7v5l3,2"),
    Devices("M3,4h14v9 M9,17H3V4 M7,17v3 M4,20h6 M14,9h7v12h-7z"),
    Check("M4,12l5,5l11,-11"),
    Recovery("M4,11a8,8 0,1 1,2 7 M4,5v6h6 M10,12h4 M12,10v4"),
    Edit("M4,16l12,-12l4,4L8,20l-5,1z M13,7l4,4"),
    Close("M5,5l14,14 M19,5L5,19"),
    Flash("M13,2L5,13h6l-1,9l8,-11h-6z"),
    Tune("M3,6h3 M10,6h11 M3,12h11 M18,12h3 M3,18h3 M10,18h11 M8,4v4 M16,10v4 M8,16v4"),
    Sync("M20,10a8,8 0,0 0,-14 -4L3,9 M3,4v5h5 M4,14a8,8 0,0 0,14 4l3,-3 M21,20v-5h-5"),
    File("M5,3h9l5,5v13H5z M14,3v6h5 M8,14h8 M8,17h5"),
    Grid("M3,3h7v7H3z M14,3h7v7h-7z M3,14h7v7H3z M14,14h7v7h-7z"),
    Eye("M2,12c5,-9 15,-9 20,0c-5,9 -15,9 -20,0z M9,12a3,3 0,1 0,6 0a3,3 0,1 0,-6 0")
}

@Composable internal fun AuthGlyph(glyph: AppGlyph, modifier: Modifier = Modifier.size(24.dp),
    tint: Color = LocalContentColor.current, description: String? = null) {
    val vector = remember(glyph) {
        ImageVector.Builder(glyph.name, 24.dp, 24.dp, 24f, 24f)
            .addPath(PathParser().parsePathString(glyph.drawing).toNodes(), stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            .build()
    }
    Icon(vector, description, modifier, tint)
}

@Composable internal fun AuthBrand(modifier: Modifier = Modifier, size: Dp = 42.dp) {
    Image(painterResource(R.drawable.ic_authbox), contentDescription = null, modifier = modifier.size(size))
}

@Composable internal fun AuthCheckRow(checked: Boolean, change: (Boolean) -> Unit, label: String,
    modifier: Modifier = Modifier, enabled: Boolean = true) {
    Row(modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = change)
        .heightIn(min = 48.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable internal fun AuthPageHeader(title: String, backLabel: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalIconButton(onBack) { AuthGlyph(AppGlyph.Back, Modifier.size(21.dp), description = backLabel) }
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable internal fun AuthSection(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable internal fun AuthMenuRow(title: String, glyph: AppGlyph, onClick: () -> Unit, detail: String? = null, enabled: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small,
        color = Color.Transparent, contentColor = if (enabled) colors.onSurface else colors.onSurfaceVariant) {
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(shape = MaterialTheme.shapes.small, color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
                Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) { AuthGlyph(glyph, Modifier.size(20.dp)) }
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            AuthGlyph(AppGlyph.Forward, Modifier.size(17.dp), tint = colors.onSurfaceVariant)
        }
    }
}

@Composable internal fun AuthFullScreenDialog(onDismiss: () -> Unit, lightBars: Boolean = !isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    androidx.compose.runtime.DisposableEffect(lightBars) {
        val window = (view.context as? android.app.Activity)?.window
        val bars = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val previous = bars?.isAppearanceLightStatusBars
        bars?.isAppearanceLightStatusBars = lightBars
        onDispose { if (previous != null) bars.isAppearanceLightStatusBars = previous }
    }
    Surface(Modifier.fillMaxSize()) { content() }
}
