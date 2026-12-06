package com.feixue.tv

import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.animation.doOnEnd
import kotlin.math.roundToInt

internal fun View.installFocusTrail(focusScale: Float = 1f) {
    val density = resources.displayMetrics.density
    val outline = GradientDrawable().apply {
        cornerRadius = 8 * density
        setStroke((2 * density).roundToInt(), ContextCompat.getColor(context, R.color.accent))
    }
    var trail: ValueAnimator? = null
    setOnFocusChangeListener { view, focused ->
        trail?.cancel()
        view.animate().cancel()
        val scale = if (focused) focusScale else 1f
        view.animate().scaleX(scale).scaleY(scale).setDuration(130L).start()

        if (!focused && view.isAttachedToWindow && view.isShown) {
            outline.setBounds(0, 0, view.width, view.height)
            outline.alpha = 155
            view.overlay.add(outline)
            trail = ValueAnimator.ofInt(155, 0).apply {
                duration = 220L
                addUpdateListener { outline.alpha = it.animatedValue as Int }
                doOnEnd { view.overlay.remove(outline) }
                start()
            }
        }
    }
}
