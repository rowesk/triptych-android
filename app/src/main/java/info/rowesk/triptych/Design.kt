package info.rowesk.triptych

import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import java.util.Locale

private val Day = lightColorScheme(
    primary = Color(0xff284abb), onPrimary = Color.White,
    primaryContainer = Color(0xffedf1ff), onPrimaryContainer = Color(0xff203e9c),
    secondary = Color(0xff465882), onSecondary = Color.White,
    secondaryContainer = Color(0xffdce5ff), onSecondaryContainer = Color(0xff192e62),
    background = Color(0xfffcfbf7), onBackground = Color(0xff1c201f),
    surface = Color(0xfffcfbf7), onSurface = Color(0xff1c201f),
    surfaceVariant = Color(0xffeeeee8), onSurfaceVariant = Color(0xff555b56),
    surfaceContainer = Color(0xfff5f4ee), surfaceContainerHigh = Color(0xfff5f4ee),
    surfaceContainerHighest = Color(0xffeeeee8), outline = Color(0xff686e68)
)

private val Night = darkColorScheme(
    primary = Color(0xffb1c6ff), onPrimary = Color(0xff0b2768),
    primaryContainer = Color(0xff1d2c4d), onPrimaryContainer = Color(0xffdce5ff),
    secondary = Color(0xffb4c6ed), onSecondary = Color(0xff142e57),
    secondaryContainer = Color(0xff33476a), onSecondaryContainer = Color(0xffe1eaff),
    background = Color(0xff141615), onBackground = Color(0xfff6f5ef),
    surface = Color(0xff141615), onSurface = Color(0xfff6f5ef),
    surfaceVariant = Color(0xff292d2b), onSurfaceVariant = Color(0xffc0c7c1),
    surfaceContainer = Color(0xff202321), surfaceContainerHigh = Color(0xff252927),
    surfaceContainerHighest = Color(0xff303532), outline = Color(0xffa9b1ab)
)

val Paper: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.background
val Ink: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onBackground
val Muted: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurfaceVariant
val Blue: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary
val Stone: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceVariant
val Sky: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primaryContainer

val Body = FontFamily(Font(R.font.body), Font(R.font.semibold, FontWeight.SemiBold))
val Display = FontFamily(Font(R.font.display), Font(R.font.italic, style = FontStyle.Italic))
val Bold = FontWeight.SemiBold
val Soft = RoundedCornerShape(18.dp)
private val ButtonShape = RoundedCornerShape(26.dp)

private val Type = Typography(
    bodyLarge = TextStyle(fontFamily = Body, fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontFamily = Body, fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontFamily = Body, fontWeight = Bold, fontSize = 16.sp, lineHeight = 21.sp),
    labelMedium = TextStyle(fontFamily = Body, fontWeight = Bold, fontSize = 13.sp, lineHeight = 18.sp),
    headlineSmall = TextStyle(fontFamily = Display, fontSize = 30.sp, lineHeight = 34.sp)
)

@Composable fun Theme(content: @Composable () -> Unit) {
    ObservePhotoAccess()
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Night else Day, typography = Type) {
        CompositionLocalProvider(LocalContentColor provides Ink, LocalReducedMotion provides observeReducedMotion()) {
            ProvideTextStyle(Type.bodyLarge, content)
        }
    }
}

internal data class WindowMetrics(val width: Int, val height: Int, val fontScale: Float)

@Composable internal fun windowMetrics(): WindowMetrics {
    val pixels = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) {
        WindowMetrics(pixels.width.toDp().value.toInt(), pixels.height.toDp().value.toInt(), fontScale)
    }
}

@Composable fun Title(first: String, accent: String = "", size: Int = 46) {
    val window = windowMetrics()
    // Use a smaller type step in narrow windows. Android still applies the user's font scale.
    val limit = when {
        window.fontScale >= 1.5f || window.width < 340 -> 32
        window.width < 380 || window.height < 560 || window.fontScale >= 1.25f -> 38
        else -> size
    }
    val points = minOf(size, limit)
    val accentColor = Blue
    Text(
        buildAnnotatedString {
            append(first)
            withStyle(SpanStyle(color = accentColor, fontStyle = FontStyle.Italic)) { append(accent) }
        },
        modifier = Modifier.semantics { heading() },
        fontFamily = Display, fontSize = points.sp, lineHeight = (points * 1.12f).sp,
        letterSpacing = (-0.015).em
    )
}

@Composable fun BodyCopy(value: String, small: Boolean = false) {
    Text(value, color = Muted, style = if (small) Type.bodyMedium else Type.bodyLarge)
}

@Composable fun Label(value: String) {
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    Text(value.uppercase(locale), color = Blue, style = Type.labelMedium, letterSpacing = 0.07.em)
}

// Place before clickable/selectable so the ring observes the same focus target.
// The outer stroke is drawn last. Neither border changes layout or clips the tap area.
internal fun Modifier.focusRing(shape: Shape = RectangleShape): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    onFocusChanged { focused = it.isFocused }
        .then(if (focused) Modifier.border(2.dp, Color.Black, shape).border(4.dp, Color.White, shape) else Modifier)
}

@Composable fun Action(label: String, enabled: Boolean = true, secondary: Boolean = false, onClick: () -> Unit) {
    val compact = windowMetrics().height < 600
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        CommandButton(label, Modifier.widthIn(max = 520.dp).fillMaxWidth()
            .heightIn(min = if (compact) 48.dp else 54.dp), enabled, secondary, inline = false, onClick)
    }
}

@Composable internal fun Command(
    label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit
) = CommandButton(label, modifier, enabled, secondary = true, inline = true, onClick)

@Composable private fun CommandButton(
    label: String, modifier: Modifier, enabled: Boolean, secondary: Boolean, inline: Boolean, onClick: () -> Unit
) {
    Button(
        onClick, modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).focusRing(ButtonShape),
        enabled = enabled, shape = ButtonShape,
        contentPadding = PaddingValues(horizontal = if (inline) 12.dp else 18.dp, vertical = 8.dp),
        border = if (enabled && secondary) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (secondary) Paper else Blue,
            contentColor = if (secondary) Ink else MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = Stone, disabledContentColor = Muted
        )
    ) {
        Text(label, fontSize = if (inline) 15.sp else 16.sp, textAlign = TextAlign.Center)
    }
}

@Composable internal fun Choice(
    label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit
) {
    val color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else Ink
    Row(modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(ButtonShape)
        .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Paper)
        .focusRing(ButtonShape).selectable(selected, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        // Reserve the same space in either state so a selection cannot reflow a row.
        Canvas(Modifier.size(16.dp)) {
            if (selected) {
                val joint = Offset(size.width * .36f, size.height * .77f)
                drawLine(color, Offset(size.width * .08f, size.height * .5f), joint, 2.dp.toPx(), StrokeCap.Round)
                drawLine(color, joint, Offset(size.width * .92f, size.height * .22f), 2.dp.toPx(), StrokeCap.Round)
            } else drawCircle(color, radius = 6.dp.toPx(), style = Stroke(1.5.dp.toPx()))
        }
        Spacer(Modifier.width(6.dp))
        Text(label, color = color, fontSize = 15.sp, fontWeight = Bold, textAlign = TextAlign.Center)
    }
}

private val linkInset = 10.dp

@Composable fun Link(label: String, onClick: () -> Unit) = TextLink(label, Modifier, onClick)

// At the start of an inset header, put the tap padding into the page margin.
@Composable internal fun RailLink(label: String, onClick: () -> Unit) =
    TextLink(label, Modifier.offset(x = -linkInset), onClick)

@Composable private fun TextLink(label: String, modifier: Modifier, onClick: () -> Unit) {
    TextButton(
        onClick, modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).focusRing(ButtonShape),
        shape = ButtonShape, contentPadding = PaddingValues(horizontal = linkInset, vertical = 8.dp)
    ) {
        Text(label, fontSize = 15.sp, textAlign = TextAlign.Center)
    }
}

@Composable fun Note(title: String, body: String) {
    val inset = if (windowMetrics().width < 360) 12.dp else 16.dp
    Column(
        Modifier.fillMaxWidth().background(Sky, Soft).padding(inset),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(title, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = Bold)
        BodyCopy(body, true)
    }
}

@Composable fun Wordmark() {
    val name = stringResource(R.string.ui_brand)
    BoxWithConstraints {
        val scale = LocalDensity.current.fontScale
        val emblemOnly = maxWidth < 44.dp + 96.dp * scale
        val compact = maxWidth < 44.dp + 125.dp * scale
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            val face = Blue
            val rim = Paper
            Canvas(Modifier.size(34.dp, 32.dp).semantics { if (emblemOnly) contentDescription = name }) {
                // Draw the paper first. No blue pixels sit under its antialiased outer edge.
                listOf(-23f, -5f, 14f).forEachIndexed { i, turn ->
                    val pivot = center + Offset((i * 7 - 7).dp.toPx(), 0f)
                    rotate(turn, pivot) {
                        val corner = pivot - Offset(9.5.dp.toPx(), 13.dp.toPx())
                        drawRoundRect(rim, corner, Size(19.dp.toPx(), 26.dp.toPx()), CornerRadius(3.dp.toPx()))
                        drawRoundRect(face, corner + Offset(1.dp.toPx(), 1.dp.toPx()),
                            Size(17.dp.toPx(), 24.dp.toPx()), CornerRadius(2.dp.toPx()))
                    }
                }
            }
            if (!emblemOnly) {
                Text(name, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
                    letterSpacing = (-1).sp, fontSize = if (compact) 19.sp else 25.sp,
                    lineHeight = 1.15.em)
            }
        }
    }
}

@Composable fun Postcards() {
    val window = windowMetrics()
    if (window.height < 440 || (window.height < 600 && window.fontScale >= 1.5f)) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fraction = when {
            window.fontScale >= 1.5f || window.height < 600 -> .17f
            window.fontScale >= 1.2f || window.height < 720 -> .26f
            else -> .37f
        }
        val height = minOf(maxWidth / 1.13f, window.height.dp * fraction, 360.dp)
        val cardWidth = minOf(maxWidth * .32f, height * .5f)
        Box(Modifier.fillMaxWidth().height(height)) {
            Image(painterResource(R.drawable.coast), null, Modifier.fillMaxWidth().fillMaxHeight(.86f)
                .clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)), contentScale = ContentScale.Crop)
            if (height >= 135.dp) {
                listOf(R.drawable.lemons, R.drawable.boat).forEachIndexed { i, res ->
                    Image(painterResource(res), null, Modifier.align(Alignment.BottomEnd)
                        .padding(end = cardWidth * (if (i == 0) .91f else .23f),
                            bottom = cardWidth * (if (i == 0) .14f else .08f))
                        .rotate(if (i == 0) -10f else 8f).width(cardWidth).aspectRatio(.93f)
                        .shadow(5.dp).background(Color.White).padding(5.dp, 5.dp, 5.dp, 10.dp),
                        contentScale = ContentScale.Crop)
                }
            }
        }
    }
}

// A short list should use the available width without turning a single photo
// into a screen-height square on a tablet.
internal data class PhotoCells(val minimum: Dp, val count: Int) : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        val fit = ((availableSize + spacing) / (minimum.roundToPx() + spacing)).coerceAtLeast(1)
        val columns = minOf(count.coerceAtLeast(1), fit)
        val room = (availableSize - (columns - 1) * spacing).coerceAtLeast(0)
        return List(columns) { room / columns + if (it < room % columns) 1 else 0 }
    }
}

@Composable internal fun Modifier.photoFrame(count: Int, ratio: Float): Modifier =
    if (count <= 2) height((windowMetrics().height * .36f).dp.coerceIn(144.dp, 360.dp)) else aspectRatio(ratio)
