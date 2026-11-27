package com.group6.roommate.ui.theme

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

object RmMotion {
    val Standard = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
    val Emphasized = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
    const val ScreenMs = 420
    const val TabMs = 220
    const val TabFadeOutMs = 90

    fun <T> press() = spring<T>(dampingRatio = 1f, stiffness = 1500f)
    fun <T> sheet() = spring<T>(dampingRatio = 0.86f, stiffness = 380f)
    fun <T> standard() = tween<T>(280, easing = Standard)
    fun <T> push() = tween<T>(ScreenMs, easing = Emphasized)
}

@Composable
fun Modifier.pressScale(interactionSource: InteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = RmMotion.press(),
        label = "press scale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

fun AnimatedContentTransitionScope<*>.rmScreenEnter(popping: Boolean = false) =
    slideInHorizontally(RmMotion.push()) { width -> if (popping) -width / 3 else width }

fun AnimatedContentTransitionScope<*>.rmScreenExit(popping: Boolean = false) = if (popping) {
    slideOutHorizontally(RmMotion.push()) { it }
} else {
    slideOutHorizontally(RmMotion.push()) { -it / 3 } + fadeOut(RmMotion.push(), targetAlpha = 0.7f)
}

fun rmTabEnter() = fadeIn(tween(RmMotion.TabMs, RmMotion.TabFadeOutMs)) +
    scaleIn(tween(RmMotion.TabMs, RmMotion.TabFadeOutMs), initialScale = 0.98f)

fun rmTabExit() = fadeOut(tween(RmMotion.TabFadeOutMs))
