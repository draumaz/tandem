package xyz.draumaz.tandem

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal enum class Screen {
    HOME, SHARE, CONNECT, MANUAL_SHARE, MANUAL_CONNECT, SETTINGS;

    val manual get() = this == MANUAL_SHARE || this == MANUAL_CONNECT
    val pairing get() = this != HOME && this != SETTINGS
    val host get() = this == SHARE || this == MANUAL_SHARE
}

private val emphasized = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val gesture = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)
internal fun edgeDirection(edge: Int) = if (edge == BackEventCompat.EDGE_RIGHT) -1 else 1

@Composable
internal fun TandemNavigation(nav: NavHostController, page: @Composable (Screen) -> Unit) {
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    val currentPage by rememberUpdatedState(page)
    NavHost(
        navController = nav,
        startDestination = Screen.HOME.name,
        modifier = Modifier.fillMaxSize().background(colors.surface),
        enterTransition = {
            scaleIn(tween(400, easing = emphasized), 0.86f) +
                slideInHorizontally(tween(400, easing = emphasized)) { forward * it / 4 } +
                fadeIn(tween(65))
        },
        exitTransition = {
            slideOutHorizontally(tween(400, easing = emphasized)) { -forward * it / 8 } +
                fadeOut(tween(300, easing = emphasized))
        },
        popEnterTransition = {
            slideInHorizontally(tween(320, easing = emphasized)) { -forward * it / 8 } +
                fadeIn(tween(230))
        },
        popExitTransition = {
            scaleOut(tween(300, easing = emphasized), 0.9f) +
                slideOutHorizontally(tween(320, easing = emphasized)) { forward * it / 4 } +
                fadeOut(tween(140, delayMillis = 35))
        },
        predictivePopEnterTransition = { edge ->
            slideInHorizontally(tween(300, easing = gesture)) { -edgeDirection(edge) * it / 5 } +
                fadeIn(tween(300, easing = gesture), initialAlpha = 0.75f)
        },
        predictivePopExitTransition = { edge ->
            scaleOut(tween(300, easing = gesture), targetScale = 0.85f) +
                slideOutHorizontally(tween(300, easing = LinearEasing)) { edgeDirection(edge) * it / 5 } +
                fadeOut(tween(120, delayMillis = 180, easing = LinearEasing))
        }
    ) {
        Screen.entries.forEach { destination ->
            composable(destination.name) {
                val corner = transition.animateDp(label = "Screen corners") { state ->
                    if (state == EnterExitState.Visible) 0.dp else 36.dp
                }
                Box(Modifier.fillMaxSize().graphicsLayer {
                    clip = corner.value > 0.dp
                    shape = RoundedCornerShape(corner.value)
                }) { currentPage(destination) }
            }
        }
    }
}

// The camera and the pending Bluetooth exchange stay alive until Back commits.
@Composable
internal fun Modifier.pairingBack(active: Boolean, dismiss: () -> Unit): Modifier {
    var progress by remember { mutableFloatStateOf(0f) }
    var direction by remember { mutableIntStateOf(1) }
    var restore by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val latestDismiss by rememberUpdatedState(dismiss)
    LaunchedEffect(active) {
        restore?.cancel()
        progress = 0f
    }
    PredictiveBackHandler(enabled = active) { events ->
        restore?.cancel()
        try {
            events.collect { event ->
                direction = edgeDirection(event.swipeEdge)
                progress = event.progress
            }
            latestDismiss()
        } catch (cancelled: CancellationException) {
            restore = scope.launch {
                animate(progress, 0f, animationSpec = tween(140)) { value, _ -> progress = value }
            }
            throw cancelled
        }
    }
    return graphicsLayer {
        val fraction = progress.coerceIn(0f, 1f)
        translationX = direction * size.width * fraction / 8f
        scaleX = 1f - 0.14f * fraction
        scaleY = scaleX
        alpha = 1f - fraction * 0.8f
    }
}

@Composable
internal fun MotionLabel(value: String, text: @Composable (String) -> Unit) {
    AnimatedContent(value, transitionSpec = {
        (fadeIn(tween(160, 55)) + slideInVertically(tween(240, easing = emphasized)) { it / 4 })
            .togetherWith(fadeOut(tween(90)) + slideOutVertically(tween(120)) { -it / 5 })
    }, label = "Status change") { text(it) }
}

internal enum class Feedback(val signal: Int) {
    TAP(HapticFeedbackConstants.VIRTUAL_KEY),
    ON(HapticFeedbackConstants.TOGGLE_ON),
    OFF(HapticFeedbackConstants.TOGGLE_OFF),
    SUCCESS(HapticFeedbackConstants.CONFIRM),
    ERROR(HapticFeedbackConstants.REJECT)
}

internal fun connectionFeedback(previous: State, next: State, client: Boolean): Feedback? {
    if (!client || !previous.busy || next.busy) return null
    return when (next.phase) {
        Phase.ERROR, Phase.LOCAL -> Feedback.ERROR
        Phase.CONNECTED, Phase.READY -> Feedback.SUCCESS
        else -> null
    }
}

internal fun View.pulse(feedback: Feedback) {
    if (hasWindowFocus() && isShown) performHapticFeedback(feedback.signal)
}

@Composable
internal fun tactile(feedback: Feedback = Feedback.TAP, action: () -> Unit): () -> Unit {
    val view = LocalView.current
    return {
        view.pulse(feedback)
        action()
    }
}

@Composable
internal fun TextAction(label: String, feedback: Feedback = Feedback.TAP, action: () -> Unit) {
    TextButton(onClick = tactile(feedback, action)) { Text(label) }
}
