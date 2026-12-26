package com.goreecloud.mobilecommander

import android.app.Activity
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.goreecloud.ui.material3.GoreeCloudExpressiveTheme
import kotlinx.coroutines.launch
import com.goreecloud.ui.material3.GoreeExpressiveTypography

/*
 * The look I approved on December 24, 2026. The approved icon becomes the screen: a command
 * arrives and the phone answers. Color shows the state, and words always say it too.
 */

private val Teal = Color(0xFF0E4A54)
private val DeepTeal = Color(0xFF0B3840)
private val Mist = Color(0xFFF4FBFA)
private val Amber = Color(0xFFFFC04D)

/** The colored top of a screen and the artwork on it. */
@Immutable
internal class StateColors(
    val ground: Color, val text: Color, val soft: Color, val button: Color, val onButton: Color,
    val body: Color, val screen: Color, val mark: Color, val arrow: Color, val trail: Color)

/** Everything works. */
internal val Good = StateColors(Teal, Mist, Color(0xFFCFE6E6), Mist, DeepTeal, Mist, DeepTeal, Mist, Amber, Color(0xFF1D616C))
/** The owner has something to do. */
internal val NeedsYou = StateColors(Amber, Color(0xFF0B2A30), Color(0xFF3A3520), DeepTeal, Mist, DeepTeal, Mist, DeepTeal, DeepTeal, Color(0xFFE5A32C))
/** Nothing is on. */
internal val Quiet: StateColors
    @Composable get() = if (isSystemInDarkTheme()) QuietDark else QuietLight
private val QuietLight = StateColors(Color(0xFFD9E9E9), Color(0xFF0B2A30), Color(0xFF3C5960), Teal, Mist, Teal, Color(0xFFD9E9E9), Teal, Teal, Teal)
private val QuietDark = StateColors(Color(0xFF102A30), Color(0xFFE6F3F2), Color(0xFFA6C0C2), Color(0xFF93D3D9), Color(0xFF07272D),
    Color(0xFF5E8F96), Color(0xFF102A30), Color(0xFF5E8F96), Color(0xFF5E8F96), Color(0xFF5E8F96))
private val Barrier = Color(0xFFB23A20)

private fun colors(dark: Boolean) = if (dark) darkColorScheme(
    primary = Color(0xFF93D3D9), onPrimary = Color(0xFF07272D),
    primaryContainer = Color(0xFF1E535D), onPrimaryContainer = Color(0xFFE6F3F2),
    secondary = Color(0xFF93D3D9), onSecondary = Color(0xFF07272D),
    secondaryContainer = Color(0xFF1E535D), onSecondaryContainer = Color(0xFFE6F3F2),
    background = Color(0xFF07191D), onBackground = Color(0xFFE6F3F2),
    surface = Color(0xFF07191D), onSurface = Color(0xFFE6F3F2),
    surfaceVariant = Color(0xFF1D383E), onSurfaceVariant = Color(0xFFA6C0C2),
    surfaceContainerLowest = Color(0xFF07191D), surfaceContainerLow = Color(0xFF0D2329),
    surfaceContainer = Color(0xFF132E34), surfaceContainerHigh = Color(0xFF132E34), surfaceContainerHighest = Color(0xFF07191D),
    outline = Color(0xFF8FA9AC), outlineVariant = Color(0xFF1D383E),
    error = Color(0xFFFFB4A3), onError = Color(0xFF3B1D17), surfaceTint = Color(0xFF93D3D9)
) else lightColorScheme(
    primary = Teal, onPrimary = Mist,
    primaryContainer = Color(0xFFC9E4E6), onPrimaryContainer = DeepTeal,
    secondary = Teal, onSecondary = Mist,
    secondaryContainer = Color(0xFFC9E4E6), onSecondaryContainer = DeepTeal,
    background = Mist, onBackground = Color(0xFF0B2A30),
    surface = Mist, onSurface = Color(0xFF0B2A30),
    surfaceVariant = Color(0xFFD6E5E4), onSurfaceVariant = Color(0xFF47636A),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Mist,
    outline = Color(0xFF5B757A), outlineVariant = Color(0xFFD6E5E4),
    error = Color(0xFFA3331C), onError = Color.White, surfaceTint = Teal)

/** GoreeCloud UI's Material 3 Expressive shapes, type and motion with this app's own colors. */
@Composable
internal fun CommanderTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    GoreeCloudExpressiveTheme(darkTheme = dark, reduceMotion = true) {
        MaterialTheme(colorScheme = remember(dark) { colors(dark) }, typography = GoreeExpressiveTypography, content = content)
    }
}

/** Large text gets its own arrangement, so nothing is squeezed onto one line. */
internal val largeText: Boolean @Composable get() = LocalDensity.current.fontScale > 1.3f

/** The color behind the clock. It stays while the page scrolls, so text never runs through the icons. */
private val LocalBand = staticCompositionLocalOf<MutableState<Color>?> { null }

/** Keeps the clock and battery icons readable on whatever color is behind them. */
@Composable
internal fun StatusIcons(over: Color) {
    val view = LocalView.current
    val band = LocalBand.current
    val darkIcons = over.luminance() > 0.3f
    SideEffect {
        band?.value = over
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = darkIcons
    }
}

// ---- Artwork ----

internal enum class Art { ANSWERED, REFUSED, WAITING, RESTING, BLOCKED, LOST, FAILED }

/** Drawn in the icon's own 108-unit space, about three times its size. The icon itself is not changed. */
@Composable
private fun CommandArt(art: Art, c: StateColors, tall: Boolean, modifier: Modifier) {
    val unit = if (tall) 3.6.dp else 3.dp
    Canvas(modifier.size(unit * 99.3f, unit * if (tall) 86f else 75.3f)) {
        val u = unit.toPx()
        box(c.body, 87f, 36f, 6f, 15f, 3f, u)
        box(c.body, 45f, 13f, 45f, 82f, 12f, u)
        box(c.screen, 51f, 19f, 33f, 70f, 6.5f, u)
        drawCircle(c.mark, 2.6f * u, Offset(67.5f * u, 26 * u))
        when (art) {
            Art.ANSWERED -> {
                line(c.mark, 6.5f, u, 58.5f to 55f, 65f to 61.5f, 76.5f to 47f)
                arrow(-14f, c.trail, u); arrow(2f, c.trail, u); arrow(18f, c.arrow, u)
            }
            Art.REFUSED -> {
                line(c.mark, 6.5f, u, 60.5f to 47f, 74.5f to 61f)
                line(c.mark, 6.5f, u, 74.5f to 47f, 60.5f to 61f)
                arrow(-14f, c.trail, u); arrow(2f, c.trail, u)
            }
            Art.WAITING -> {
                for (x in listOf(58.5f, 67.5f, 76.5f)) drawCircle(c.mark, 3.2f * u, Offset(x * u, 54 * u))
                arrow(-14f, c.trail, u); arrow(2f, c.trail, u); arrow(18f, c.trail, u)
            }
            Art.FAILED -> {
                line(c.mark, 7f, u, 67.5f to 41f, 67.5f to 55f)
                line(c.mark, 7f, u, 67.5f to 66f, 67.5f to 66.1f)
                arrow(-14f, c.trail, u); arrow(2f, c.trail, u); arrow(18f, c.trail, u)
            }
            Art.RESTING -> line(c.mark, 6.5f, u, 60f to 54f, 75f to 54f)
            Art.LOST -> {
                line(c.mark, 6.5f, u, 60f to 54f, 75f to 54f)
                arrow(-14f, c.trail, u); arrow(2f, c.trail, u)
            }
            Art.BLOCKED -> {
                line(c.mark, 6.5f, u, 60f to 54f, 75f to 54f)
                arrow(-20f, c.trail, u); arrow(-4f, c.arrow, u)
                line(Barrier, 8f, u, 29f to 38f, 29f to 70f)
            }
        }
    }
}

private fun DrawScope.box(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float, u: Float) =
    drawRoundRect(color, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u))

private fun DrawScope.line(color: Color, width: Float, u: Float, vararg points: Pair<Float, Float>) {
    val path = Path()
    points.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x * u, y * u) else path.lineTo(x * u, y * u) }
    drawPath(path, color, style = Stroke(width * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.arrow(x: Float, color: Color, u: Float) = line(color, 8f, u, x to 40f, x + 14 to 54f, x to 68f)

/** The top of a screen: what is happening, in words, color and artwork, with its one main action. */
@Composable
internal fun StateField(c: StateColors, art: Art, title: String, detail: String, modifier: Modifier = Modifier,
                        action: String? = null, enabled: Boolean = true, tall: Boolean = false, onAction: () -> Unit = {}) {
    val height = if (tall) with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height * 0.6f).toDp() } else 380.dp
    val ground by animateColorAsState(c.ground, label = "state")
    StatusIcons(c.ground)
    Box(modifier.fillMaxWidth().heightIn(min = height.coerceAtLeast(380.dp)).background(ground).clipToBounds()) {
        CommandArt(art, c, tall, Modifier.align(AbsoluteAlignment.BottomRight))
        Column(Modifier.windowInsetsPadding(sides).statusBarsPadding()
            .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = if (tall) 290.dp else if (largeText) 200.dp else 168.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = c.text, style = if (title.length <= 9) MaterialTheme.typography.displayMediumEmphasized
                else MaterialTheme.typography.displaySmallEmphasized,
                modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite })
            Text(detail, color = c.soft, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.widthIn(max = 316.dp))
            if (action != null) FieldButton(c, action, Modifier.padding(top = 8.dp), enabled, onAction)
        }
    }
}

@Composable
internal fun FieldButton(c: StateColors, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, modifier.heightIn(min = 48.dp), enabled, MaterialTheme.shapes.medium,
        ButtonDefaults.buttonColors(c.button, c.onButton, c.text.copy(alpha = 0.12f), c.soft),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)) {
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}

// ---- Page parts ----

/** Keeps text clear of camera cutouts and side bars when the phone is turned. */
private val sides: WindowInsets @Composable get() = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)

/** Whether the floating bar is over the page. */
internal val LocalBar = staticCompositionLocalOf { true }

/** One scrolling page. The space at the end keeps the last row clear of the floating bar. */
@Composable
internal fun Page(content: @Composable ColumnScope.() -> Unit) {
    val canvas = MaterialTheme.colorScheme.background
    val bar = LocalBar.current
    val band = remember { mutableStateOf(Color.Transparent) }
    Box(Modifier.fillMaxSize().imePadding()) {
        val scroll = rememberScrollState()
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            CompositionLocalProvider(LocalBand provides band) { content() }
            Spacer(Modifier.navigationBarsPadding().height(if (!bar) 24.dp else if (largeText) 128.dp else 96.dp))
        }
        Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(band.value))
        // Says that there is more to see, because the floating bar can cover the start of it.
        val hidden = with(LocalDensity.current) { (if (bar) 40.dp else 25.dp).roundToPx() }
        val more by remember(scroll, hidden) { derivedStateOf { scroll.maxValue != Int.MAX_VALUE && scroll.maxValue - scroll.value > hidden } }
        // What scrolls under the floating bar and Android's own buttons fades out instead of showing through.
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            Spacer(Modifier.fillMaxWidth().height(48.dp).background(Brush.verticalGradient(listOf(canvas.copy(alpha = 0f), canvas))))
            // Without the bar, the arrow gets a strip of its own, so it never lies over a button.
            if (!bar && more) Spacer(Modifier.fillMaxWidth().height(48.dp).background(canvas))
            Spacer(Modifier.fillMaxWidth().windowInsetsBottomHeight(WindowInsets.navigationBars).background(canvas))
        }
        if (more) {
            val scope = rememberCoroutineScope()
            // Beside the floating bar, where the page has already faded out, it covers no row and takes no tap meant for one.
            // A narrow screen or large text leaves no room there, so then it stays above the bar.
            val room = (with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } - BAR_WIDTH) / 2 - 48.dp
            val beside = room >= 0.dp && !largeText
            IconButton({ scope.launch { scroll.scrollTo(scroll.value + scroll.viewportSize * 2 / 3) } },
                Modifier.align(Alignment.BottomEnd).navigationBarsPadding()
                    .padding(end = if (beside && bar) minOf(room / 2, 12.dp) else 12.dp, bottom = if (!bar) 0.dp else if (beside) 16.dp else 82.dp).size(48.dp)) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), Alignment.Center) {
                    Icon(Icons.more, stringResource(R.string.show_more), Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
        }
    }
}

@Composable
internal fun Body(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.windowInsetsPadding(sides).padding(horizontal = 24.dp).widthIn(max = 560.dp).fillMaxWidth(), content = content)

@Composable
internal fun PageTitle(title: String, detail: String? = null, back: (() -> Unit)? = null) {
    StatusIcons(MaterialTheme.colorScheme.background)
    Column(Modifier.windowInsetsPadding(sides).statusBarsPadding().padding(start = 24.dp, end = 24.dp, top = if (back == null) 20.dp else 4.dp, bottom = 8.dp)) {
        if (back != null) IconButton(back, Modifier.offset(x = (-12).dp).size(48.dp)) {
            Icon(Icons.back, stringResource(R.string.go_back), tint = MaterialTheme.colorScheme.primary)
        }
        Text(title, style = MaterialTheme.typography.displaySmallEmphasized, modifier = Modifier.semantics { heading() })
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
internal fun Group(title: String, top: Int = 18) = Text(title, style = MaterialTheme.typography.titleMedium,
    modifier = Modifier.padding(top = top.dp, bottom = 4.dp).semantics { heading() })

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) = Text(text, modifier, style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun Rule() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun RowScope.Lead(icon: ImageVector, label: String, below: String? = null, tint: Color = MaterialTheme.colorScheme.primary) {
    Icon(icon, null, Modifier.size(24.dp), tint = tint)
    Spacer(Modifier.width(16.dp))
    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        if (below != null) Text(below, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.width(12.dp))
}

@Composable
internal fun SwitchRow(icon: ImageVector, label: String, on: Boolean, change: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(on, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        Lead(icon, label)
        Switch(on, null)
    }

@Composable
internal fun CheckRow(icon: ImageVector, label: String, on: Boolean, change: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).toggleable(on, role = Role.Checkbox, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        Lead(icon, label)
        val shape = RoundedCornerShape(8.dp)
        Box(Modifier.size(24.dp).clip(shape).then(if (on) Modifier.background(MaterialTheme.colorScheme.primary)
            else Modifier.border(2.dp, MaterialTheme.colorScheme.outline, shape)), contentAlignment = Alignment.Center) {
            if (on) Icon(Icons.tick, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
    }

/** [leaves] marks a row that opens something outside this app. */
@Composable
internal fun LinkRow(icon: ImageVector, label: String, value: String? = null, leaves: Boolean = false,
                     tint: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically) {
        val stacked = largeText
        Lead(icon, label, value.takeIf { stacked }, tint)
        if (value != null && !stacked) Text(value, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.End,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Icon(if (leaves) Icons.leaves else Icons.next, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }

@Composable
internal fun ChoiceRow(label: String, detail: String?, chosen: Boolean, choose: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).selectable(chosen, role = Role.RadioButton, onClick = choose),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(chosen, null)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Note(detail)
        }
    }

@Composable
internal fun MainButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, modifier.fillMaxWidth().heightIn(min = 56.dp), enabled, MaterialTheme.shapes.medium) {
        Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }

@Composable
internal fun OtherButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier.fillMaxWidth().heightIn(min = 56.dp), shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        border = androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.outline)) {
        Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }

/** Three places of 92 dp, with the space between and around them. */
private val BAR_WIDTH = 288.dp

/** The GoreeCloud UI floating bar, with this app's own colors. */
@Composable
internal fun FloatingBar(current: Place, open: (Place) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 4.dp) {
            Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup().padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for ((place, label, icon) in listOf(Triple(Place.ACCESS, R.string.place_access, Icons.access),
                    Triple(Place.INSPECT, R.string.place_inspect, Icons.inspect), Triple(Place.SETTINGS, R.string.place_settings, Icons.settings))) {
                    val here = place == current
                    val color = if (here) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                    Column(Modifier.widthIn(min = 92.dp).heightIn(min = 52.dp).clip(MaterialTheme.shapes.medium)
                        .background(if (here) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .selectable(here, role = Role.Tab) { open(place) }.padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                        Icon(icon, null, Modifier.size(24.dp), tint = color)
                        Text(stringResource(label), color = color, style = if (here) MaterialTheme.typography.labelMediumEmphasized
                            else MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

/** A thin bar for a share between 0 and 1. The words beside it carry the number. */
@Composable
internal fun Meter(share: Float) = Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
    .background(MaterialTheme.colorScheme.surfaceVariant)) {
    Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primary))
}

@Composable
internal fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    errorContainerColor = MaterialTheme.colorScheme.surfaceContainerLow)

/** Figures that change should not shift the text around them. */
internal val steadyFigures = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum", letterSpacing = (-1).sp)
