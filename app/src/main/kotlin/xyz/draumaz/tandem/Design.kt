package xyz.draumaz.tandem

import android.graphics.Rect
import androidx.activity.ComponentActivity
import androidx.compose.animation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlin.math.*

val colors @Composable get() = MaterialTheme.colorScheme

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PairTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val palette = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    val family = remember {
        FontFamily(listOf(450, 650, 850).map {
            Font(R.font.google_sans_flex, weight = FontWeight(it), variationSettings =
                FontVariation.Settings(FontVariation.Setting("wght", it.toFloat()),
                    FontVariation.Setting("ROND", 100f), FontVariation.Setting("opsz", 32f)))
        })
    }
    MaterialExpressiveTheme(colorScheme = palette, motionScheme = MotionScheme.expressive()) {
        ProvideTextStyle(TextStyle(fontFamily = family, fontSize = 16.sp, fontWeight = FontWeight(450))) {
            CompositionLocalProvider(LocalContentColor provides colors.onSurface, content = content)
        }
    }
}

@Composable
fun Panes(activity: ComponentActivity, top: @Composable () -> Unit, bottom: @Composable () -> Unit) {
    val layout by remember(activity) {
        WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity)
    }.collectAsState(null)
    val fold = layout?.displayFeatures?.filterIsInstance<FoldingFeature>()?.firstOrNull { it.isSeparating }
    val hinge = fold?.bounds ?: Rect()
    val density = LocalDensity.current
    val bg = Modifier.fillMaxSize().background(colors.surface)
    if (fold == null) {
        Box(bg.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Page { top(); bottom() }
        }
    } else if (fold.orientation == FoldingFeature.Orientation.VERTICAL) {
        Row(bg) {
            Box(Modifier.width(with(density) { hinge.left.toDp() }).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) { Page(top) }
            Spacer(Modifier.width(with(density) { hinge.width().toDp() }))
            Box(Modifier.weight(1f).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) { Page(bottom) }
        }
    } else {
        Column(bg, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.height(with(density) { hinge.top.toDp() }).safeDrawingPadding()) { Page(top) }
            Spacer(Modifier.height(with(density) { hinge.height().toDp() }))
            Box(Modifier.weight(1f).safeDrawingPadding()) { Page(bottom) }
        }
    }
}

@Composable
private fun Page(content: @Composable () -> Unit) {
    Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState())
        .padding(horizontal = 18.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        content()
    }
}

@Composable
fun Badge(busy: Boolean, active: Boolean) {
    val badgeScale by animateFloatAsState(
        when { busy -> 0.91f; active -> 1.08f; else -> 1f },
        spring(dampingRatio = 0.55f, stiffness = 440f), label = "Signal scale"
    )
    val angle = if (busy) {
        rememberInfiniteTransition().animateFloat(0f, 360f,
            infiniteRepeatable(tween(5000, easing = LinearEasing))).value
    } else 0f
    val tint = colors.primary
    Box(Modifier.size(88.dp).scale(badgeScale), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().rotate(angle)) {
            val path = Path()
            for (i in 0..240) {
                val t = i * PI / 120
                val r = size.width * (0.47 + 0.029 * cos(t * 12))
                val x = center.x + (r * cos(t)).toFloat()
                val y = center.y + (r * sin(t)).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, tint)
        }
        Icon(painterResource(R.drawable.ic_pair), null, Modifier.size(48.dp), tint = colors.onPrimary)
    }
}

@Composable
fun Hero(title: String, subtitle: String, busy: Boolean = false, active: Boolean = false,
         action: @Composable ColumnScope.() -> Unit = {}) {
    val background by animateColorAsState(if (active) colors.tertiaryContainer else colors.primaryContainer)
    val foreground by animateColorAsState(if (active) colors.onTertiaryContainer else colors.onPrimaryContainer)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(40.dp)).background(background).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Badge(busy, active)
        MotionLabel(title) {
            Text(it, fontWeight = FontWeight(850), fontSize = 34.sp, lineHeight = 36.sp, color = foreground)
        }
        MotionLabel(subtitle) { Text(it, color = foreground, lineHeight = 21.sp) }
        AnimatedVisibility(busy) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        action()
    }
}

@Composable
fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)),
        verticalArrangement = Arrangement.spacedBy(3.dp), content = content)
}

@Composable
fun Entry(icon: ImageVector, label: String, hint: String, selected: Boolean = false,
          click: (() -> Unit)? = null) {
    val bg by animateColorAsState(if (selected) colors.secondaryContainer else colors.surfaceContainer)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val pressScale by animateFloatAsState(if (pressed) 0.975f else 1f,
        spring(dampingRatio = 0.7f, stiffness = 720f), label = "Row press")
    val tap = if (click == null) Modifier else Modifier.clickable(
        interactionSource = source, indication = LocalIndication.current,
        role = androidx.compose.ui.semantics.Role.Button, onClick = tactile(action = click)
    )
    Row(Modifier.fillMaxWidth().scale(pressScale).clip(RoundedCornerShape(7.dp)).background(bg)
        .then(tap)
        .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(icon, null, tint = colors.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, fontWeight = FontWeight(650), fontSize = 18.sp)
            MotionLabel(hint) { Text(it, fontSize = 14.sp, lineHeight = 18.sp, color = colors.onSurfaceVariant) }
        }
        if (click != null) MotionLabel(if (selected) "✓" else "›") { Text(it, fontSize = 24.sp, color = colors.primary) }
    }
}

@Composable
internal fun Primary(label: String, enabled: Boolean = true, feedback: Feedback = Feedback.TAP, click: () -> Unit) {
    val style = LocalTextStyle.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val radius by animateDpAsState(if (pressed) 18.dp else 32.dp,
        spring(dampingRatio = 0.65f, stiffness = 620f), label = "Action shape")
    Button(onClick = tactile(feedback, click), enabled = enabled, interactionSource = interaction,
        shape = RoundedCornerShape(radius), modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp)) {
        MotionLabel(label) { Text(it, style = style, fontWeight = FontWeight(650), fontSize = 18.sp) }
    }
}
