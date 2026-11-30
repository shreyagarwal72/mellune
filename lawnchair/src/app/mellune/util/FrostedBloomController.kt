package app.mellune.util

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.PowerManager
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import app.mellune.preferences2.PreferenceManager2
import app.mellune.preferences2.firstCached
import com.android.launcher3.BubbleTextView
import com.android.launcher3.Launcher
import com.android.launcher3.icons.ColorExtractor
import com.android.launcher3.icons.FastBitmapDrawable
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.ItemInfoWithIcon
import com.android.launcher3.util.RunnableList
import com.android.launcher3.util.Themes
import com.android.systemui.shared.system.BlurUtils
import com.android.systemui.shared.system.QuickStepContract
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Coordinates the "frosted bloom" app-open animation across Mode A (Quickstep remote animation)
 * and Mode B (fallback dragLayer overlay when recents is disabled).
 */
object FrostedBloomController {

    private const val MAX_SPARKLES = 16
    private const val MODE_B_DURATION_MS = 460L
    private const val MODE_B_HARD_TIMEOUT_MS = 700L
    private const val HANDOFF_FADE_MS = 130L
    private const val DEFAULT_DARK_CARD_COLOR = 0xFF121318.toInt()

    private val bloomEase = PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)
    private val cardEase = PathInterpolator(0.20f, 0.0f, 0.15f, 1.0f)

    private var activeSession: BloomSession? = null
    private var sessionGeneration = 0

    data class BloomConfig(
        val enabled: Boolean,
        val frosted: Boolean,
        val blurStrength: Float,
        val sparkles: Boolean,
        val useIconColor: Boolean,
        val canBlurWindow: Boolean,
        val canBlurRenderEffect: Boolean,
    )

    class ModeASession internal constructor(
        private val generation: Int,
        private val overlay: FrostedBloomOverlayView,
        private val dragLayer: ViewGroup,
    ) {
        fun onUpdate(percent: Float) {
            if (generation != sessionGeneration) return
            overlay.setProgress(percent.coerceIn(0f, 1f))
        }

        fun finish() {
            if (generation != sessionGeneration) return
            cleanupSession(fadeOut = false)
        }
    }

    private class BloomSession(
        val generation: Int,
        val overlay: FrostedBloomOverlayView,
        val dragLayer: ViewGroup,
        val isModeB: Boolean,
        var animator: ValueAnimator? = null,
        var fadeAnimator: ValueAnimator? = null,
        var timeoutRunnable: Runnable? = null,
        var handoffRequested: Boolean = false,
        var animCompleted: Boolean = false,
    )

    @JvmStatic
    fun isEnabled(context: Context): Boolean {
        return PreferenceManager2.getInstance(context).appOpenBloom.firstCached()
    }

    @JvmStatic
    fun readConfig(context: Context): BloomConfig {
        val prefs = PreferenceManager2.getInstance(context)
        val enabled = prefs.appOpenBloom.firstCached()
        val frosted = prefs.appOpenBloomStyle.firstCached() != "flat"
        val blurStrength = prefs.appOpenBloomBlurStrength.firstCached().coerceIn(0.3f, 1.5f)
        val lowEndOrPowerSave = isBatterySaver(context) || isLowEndDevice(context)
        val sparkles = prefs.appOpenBloomSparkles.firstCached() && !lowEndOrPowerSave
        val useIconColor = prefs.appOpenBloomColorMode.firstCached() != "fixed"
        val api31Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val canBlurRenderEffect = api31Plus && frosted && !lowEndOrPowerSave
        val canBlurWindow = canBlurRenderEffect && BlurUtils.supportsBlursOnWindows()
        return BloomConfig(
            enabled = enabled,
            frosted = frosted,
            blurStrength = blurStrength,
            sparkles = sparkles,
            useIconColor = useIconColor,
            canBlurWindow = canBlurWindow,
            canBlurRenderEffect = canBlurRenderEffect,
        )
    }

    @JvmStatic
    fun canBlurWindow(context: Context): Boolean = readConfig(context).canBlurWindow

    @JvmStatic
    fun getTargetWindowBlurRadiusPx(context: Context): Int {
        val config = readConfig(context)
        if (!config.canBlurWindow) return 0
        val density = context.resources.displayMetrics.density
        return (28f * density * config.blurStrength).toInt().coerceIn(0, 120)
    }

    @JvmStatic
    fun isLowPowerOrLowEnd(context: Context): Boolean =
        isBatterySaver(context) || isLowEndDevice(context)

    @JvmStatic
    fun startModeA(
        launcher: Launcher,
        launchedView: View?,
        item: ItemInfo?,
        appTargetsAreTranslucent: Boolean,
    ): ModeASession? {
        val config = readConfig(launcher)
        if (!config.enabled) return null
        val dragLayer = launcher.dragLayer ?: return null
        if (!dragLayer.isAttachedToWindow || dragLayer.width <= 0 || dragLayer.height <= 0) {
            return null
        }

        cancelActiveImmediately()
        val gen = ++sessionGeneration

        val startBounds = resolveStartBounds(dragLayer, launchedView)
        val dominantColor = resolveDominantColor(launcher, launchedView, item, config.useIconColor)
        val deviceRadius = runCatching { QuickStepContract.getWindowCornerRadius(launcher) }
            .getOrDefault(28f * launcher.resources.displayMetrics.density)

        val overlay = FrostedBloomOverlayView(
            context = launcher,
            startBounds = startBounds,
            dominantColor = dominantColor,
            iconDrawable = null,
            deviceCornerRadius = deviceRadius,
            isFrosted = config.frosted,
            sparklesEnabled = config.sparkles,
            drawGlyph = false,
            drawCard = !appTargetsAreTranslucent,
            blurStrength = config.blurStrength,
        ).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            isClickable = false
            isFocusable = false
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }
        dragLayer.addView(overlay)

        activeSession = BloomSession(
            generation = gen,
            overlay = overlay,
            dragLayer = dragLayer,
            isModeB = false,
        )
        return ModeASession(gen, overlay, dragLayer)
    }

    @JvmStatic
    fun startModeB(
        launcher: Launcher,
        launchedView: View?,
        item: ItemInfo?,
        onEndCallback: RunnableList,
    ): Boolean {
        val config = readConfig(launcher)
        if (!config.enabled) return false
        val dragLayer = launcher.dragLayer ?: return false
        if (!dragLayer.isAttachedToWindow || dragLayer.width <= 0 || dragLayer.height <= 0) {
            return false
        }

        cancelActiveImmediately()
        val gen = ++sessionGeneration

        val startBounds = resolveStartBounds(dragLayer, launchedView)
        val dominantColor = resolveDominantColor(launcher, launchedView, item, config.useIconColor)
        val iconDrawable = resolveIconDrawable(launchedView)
        val deviceRadius = runCatching { QuickStepContract.getWindowCornerRadius(launcher) }
            .getOrDefault(28f * launcher.resources.displayMetrics.density)

        val overlay = FrostedBloomOverlayView(
            context = launcher,
            startBounds = startBounds,
            dominantColor = dominantColor,
            iconDrawable = iconDrawable,
            deviceCornerRadius = deviceRadius,
            isFrosted = config.frosted,
            sparklesEnabled = config.sparkles,
            drawGlyph = iconDrawable != null,
            drawCard = true,
            blurStrength = config.blurStrength,
        ).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            isClickable = false
            isFocusable = false
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }
        dragLayer.addView(overlay)

        val session = BloomSession(
            generation = gen,
            overlay = overlay,
            dragLayer = dragLayer,
            isModeB = true,
        )
        activeSession = session

        val timeoutRunnable = Runnable {
            if (sessionGeneration == gen) {
                triggerModeBHandoff(gen)
            }
        }
        session.timeoutRunnable = timeoutRunnable
        dragLayer.postDelayed(timeoutRunnable, MODE_B_HARD_TIMEOUT_MS)

        onEndCallback.add(
            Runnable {
                if (sessionGeneration == gen) {
                    triggerModeBHandoff(gen)
                }
            },
        )

        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MODE_B_DURATION_MS
            interpolator = bloomEase
            addUpdateListener { anim ->
                if (sessionGeneration != gen) return@addUpdateListener
                val p = anim.animatedValue as Float
                overlay.setProgress(p)
                if (config.canBlurRenderEffect && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    applyOverlayBackdropBlur(launcher, p, config.blurStrength)
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (sessionGeneration != gen) return
                    session.animCompleted = true
                    if (session.handoffRequested) {
                        triggerModeBHandoff(gen)
                    }
                }

                override fun onAnimationCancel(animation: Animator) {
                    if (sessionGeneration == gen) {
                        cleanupSession(fadeOut = false)
                    }
                }
            })
        }
        session.animator = animator
        animator.start()
        return true
    }

    @JvmStatic
    fun onWindowFocusLost() {
        val session = activeSession ?: return
        if (!session.isModeB) return
        session.handoffRequested = true
        if (session.animCompleted || (session.animator?.animatedFraction ?: 0f) >= 0.45f) {
            triggerModeBHandoff(session.generation)
        }
    }

    @JvmStatic
    fun dismissIfShowing(fadeOut: Boolean = true) {
        if (activeSession == null) return
        cleanupSession(fadeOut = fadeOut)
    }

    private fun triggerModeBHandoff(generation: Int) {
        val session = activeSession ?: return
        if (session.generation != generation || session.fadeAnimator != null) return

        session.timeoutRunnable?.let { session.dragLayer.removeCallbacks(it) }
        session.timeoutRunnable = null

        val fade = ValueAnimator.ofFloat(session.overlay.alpha, 0f).apply {
            duration = HANDOFF_FADE_MS
            addUpdateListener { anim ->
                if (sessionGeneration == generation) {
                    session.overlay.alpha = anim.animatedValue as Float
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (sessionGeneration == generation) {
                        cleanupSession(fadeOut = false)
                    }
                }

                override fun onAnimationCancel(animation: Animator) {
                    if (sessionGeneration == generation) {
                        cleanupSession(fadeOut = false)
                    }
                }
            })
        }
        session.fadeAnimator = fade
        fade.start()
    }

    private fun cleanupSession(fadeOut: Boolean) {
        val session = activeSession ?: return
        if (fadeOut && session.fadeAnimator == null && session.overlay.isAttachedToWindow) {
            triggerModeBHandoff(session.generation)
            return
        }
        activeSession = null
        session.timeoutRunnable?.let { session.dragLayer.removeCallbacks(it) }
        session.animator?.cancel()
        session.fadeAnimator?.cancel()
        if (session.overlay.parent === session.dragLayer) {
            session.dragLayer.removeView(session.overlay)
        }
        session.overlay.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    private fun cancelActiveImmediately() {
        cleanupSession(fadeOut = false)
    }

    private fun applyOverlayBackdropBlur(launcher: Launcher, progress: Float, blurStrength: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val workspace = launcher.workspace ?: return
        // Only apply a subtle RenderEffect boost if workspace doesn't already have a stronger one
        val envelope = sin(progress.coerceIn(0f, 1f) * Math.PI).toFloat()
        val radius = 10f * blurStrength * envelope
        if (radius <= 0.4f) {
            if (progress > 0.85f) {
                workspace.setRenderEffect(null)
            }
        } else {
            workspace.setRenderEffect(
                RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP),
            )
        }
    }

    private fun resolveStartBounds(dragLayer: ViewGroup, v: View?): RectF {
        if (v == null || !v.isAttachedToWindow || v.width <= 0 || v.height <= 0) {
            val size = 56f * dragLayer.resources.displayMetrics.density
            val cx = dragLayer.width / 2f
            val cy = dragLayer.height / 2f
            return RectF(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        }

        val dlLoc = IntArray(2)
        val vLoc = IntArray(2)
        dragLayer.getLocationInWindow(dlLoc)
        v.getLocationInWindow(vLoc)

        var left = (vLoc[0] - dlLoc[0]).toFloat()
        var top = (vLoc[1] - dlLoc[1]).toFloat()
        var width = v.width.toFloat()
        var height = v.height.toFloat()

        if (v is BubbleTextView) {
            val icon = v.icon
            if (icon != null && !icon.bounds.isEmpty) {
                val b = icon.bounds
                left += (width - b.width()) / 2f
                top += v.paddingTop.toFloat()
                width = b.width().toFloat()
                height = b.height().toFloat()
            }
        }

        return RectF(left, top, left + width, top + height)
    }

    private fun resolveIconDrawable(v: View?): Drawable? {
        if (v is BubbleTextView) {
            val icon = v.icon ?: return null
            return icon.constantState?.newDrawable()?.mutate() ?: icon
        }
        return null
    }

    private fun resolveDominantColor(
        context: Context,
        v: View?,
        item: ItemInfo?,
        useIconColor: Boolean,
    ): Int {
        val fallback = Themes.getColorAccent(context)
        if (!useIconColor) return fallback

        if (item is ItemInfoWithIcon && item.bitmap.color != 0) {
            return normalizeBloomColor(item.bitmap.color, fallback)
        }

        if (v is BubbleTextView) {
            val icon = v.icon
            if (icon is FastBitmapDrawable && icon.getIconColor() != 0) {
                return normalizeBloomColor(icon.getIconColor(), fallback)
            }
            if (icon != null) {
                val extracted = extractDominantFromDrawable(icon)
                if (extracted != 0) {
                    return normalizeBloomColor(extracted, fallback)
                }
            }
        }

        return fallback
    }

    private fun extractDominantFromDrawable(drawable: Drawable): Int {
        return runCatching {
            val size = 24
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val oldBounds = Rect(drawable.bounds)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            drawable.bounds = oldBounds
            val color = ColorExtractor.findDominantColorByHue(bmp)
            bmp.recycle()
            color
        }.getOrDefault(0)
    }

    private fun normalizeBloomColor(color: Int, fallback: Int): Int {
        if (Color.alpha(color) < 32) return fallback
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        // Avoid muddy grays or near-black washes while preserving the icon's hue.
        if (hsv[1] < 0.18f) {
            return fallback
        }
        hsv[1] = hsv[1].coerceIn(0.35f, 0.88f)
        hsv[2] = hsv[2].coerceIn(0.45f, 0.92f)
        return Color.HSVToColor(255, hsv)
    }

    private fun isBatterySaver(context: Context): Boolean {
        return (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.isPowerSaveMode == true
    }

    private fun isLowEndDevice(context: Context): Boolean {
        return (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
            ?.isLowRamDevice == true
    }

    /**
     * Single hardware-layer overlay view that renders the frosted/flat color wash, ripple ring,
     * up to 16 sparkles, optional springing icon glyph (Mode B), and dark rounded card morph
     * with zero per-frame allocations.
     */
    class FrostedBloomOverlayView(
        context: Context,
        private val startBounds: RectF,
        private val dominantColor: Int,
        private val iconDrawable: Drawable?,
        private val deviceCornerRadius: Float,
        private val isFrosted: Boolean,
        private val sparklesEnabled: Boolean,
        private val drawGlyph: Boolean,
        private val drawCard: Boolean,
        private val blurStrength: Float,
    ) : View(context) {

        private val washPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val sparklePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = DEFAULT_DARK_CARD_COLOR
        }
        private val cardStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }

        private val cardRect = RectF()
        private val glyphBounds = Rect()
        private val density = context.resources.displayMetrics.density

        private val baseR = Color.red(dominantColor)
        private val baseG = Color.green(dominantColor)
        private val baseB = Color.blue(dominantColor)

        private class Sparkle(
            val angleRad: Float,
            val distancePx: Float,
            val radiusPx: Float,
            val phaseOffset: Float,
        )

        private val sparkles: Array<Sparkle> = if (sparklesEnabled) {
            Array(MAX_SPARKLES) { i ->
                val angle = ((i.toFloat() / MAX_SPARKLES) * (Math.PI * 2.0) + (i % 3) * 0.21).toFloat()
                val dist = (38f + (i % 4) * 20f) * density
                val rad = (1.6f + (i % 3) * 0.9f) * density
                val phase = (i % 4) * 0.04f
                Sparkle(angle, dist, rad, phase)
            }
        } else {
            emptyArray()
        }

        private var progress = 0f

        fun setProgress(value: Float) {
            progress = value.coerceIn(0f, 1f)
            postInvalidateOnAnimation()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val p = progress
            val startCx = startBounds.centerX()
            val startCy = startBounds.centerY()
            val screenCx = w * 0.5f
            val screenCy = h * 0.5f

            // 1. Full-screen translucent wash in dominant color
            val washIn = (p / 0.28f).coerceIn(0f, 1f)
            val washOut = if (p <= 0.62f) 1f else (1f - ((p - 0.62f) / 0.38f)).coerceIn(0f, 1f)
            val maxWashAlpha = if (isFrosted) (0.34f + 0.08f * blurStrength).coerceAtMost(0.46f) else 0.62f
            val washAlpha = (maxWashAlpha * washIn * washOut * 255f).toInt().coerceIn(0, 255)
            if (washAlpha > 0) {
                washPaint.color = Color.argb(washAlpha, baseR, baseG, baseB)
                canvas.drawRect(0f, 0f, w, h, washPaint)

                // Subtle specular bloom at icon origin for frosted glass depth
                if (isFrosted) {
                    val glowAlpha = (washAlpha * 0.45f).toInt().coerceIn(0, 255)
                    highlightPaint.color = Color.argb(glowAlpha, 255, 255, 255)
                    val glowR = max(w, h) * (0.22f + 0.45f * p)
                    canvas.drawCircle(startCx, startCy, glowR, highlightPaint)
                }
            }

            // 2. Ripple ring on tap (0.0 -> 0.48)
            if (p < 0.48f) {
                val rp = (p / 0.48f).coerceIn(0f, 1f)
                val easedRp = bloomEase.getInterpolation(rp)
                val startR = min(startBounds.width(), startBounds.height()) * 0.45f
                val maxRingR = startR + 88f * density
                val ringR = startR + (maxRingR - startR) * easedRp
                val ringAlpha = ((1f - easedRp) * 195f).toInt().coerceIn(0, 255)
                if (ringAlpha > 0) {
                    ringPaint.strokeWidth = (2.5f * (1f - easedRp * 0.6f)) * density
                    ringPaint.color = Color.argb(ringAlpha, baseR, baseG, baseB)
                    canvas.drawCircle(startCx, startCy, ringR, ringPaint)
                }
            }

            // 3. Up to 16 sparkles bursting from icon center (0.0 -> 0.56)
            if (sparkles.isNotEmpty() && p < 0.56f) {
                for (s in sparkles) {
                    val sp = ((p - s.phaseOffset) / 0.48f).coerceIn(0f, 1f)
                    if (sp <= 0f || sp >= 1f) continue
                    val easedSp = bloomEase.getInterpolation(sp)
                    val sx = startCx + cos(s.angleRad) * s.distancePx * easedSp
                    val sy = startCy + sin(s.angleRad) * s.distancePx * easedSp
                    val alpha = (sin(sp * Math.PI) * 230.0).toInt().coerceIn(0, 255)
                    if (alpha > 0) {
                        sparklePaint.color = Color.argb(
                            alpha,
                            min(255, baseR + 90),
                            min(255, baseG + 90),
                            min(255, baseB + 90),
                        )
                        canvas.drawCircle(sx, sy, s.radiusPx * (1f - sp * 0.4f), sparklePaint)
                    }
                }
            }

            // 4. Dark rounded card morph from icon bounds to full screen (0.14 -> 0.92)
            if (drawCard && p >= 0.14f) {
                val cp = ((p - 0.14f) / 0.72f).coerceIn(0f, 1f)
                val easedCp = cardEase.getInterpolation(cp)
                val left = startBounds.left + (0f - startBounds.left) * easedCp
                val top = startBounds.top + (0f - startBounds.top) * easedCp
                val right = startBounds.right + (w - startBounds.right) * easedCp
                val bottom = startBounds.bottom + (h - startBounds.bottom) * easedCp
                cardRect.set(left, top, right, bottom)

                val iconRadius = min(startBounds.width(), startBounds.height()) * 0.5f
                val cornerRadius = if (easedCp < 0.55f) {
                    val t = easedCp / 0.55f
                    iconRadius + (deviceCornerRadius - iconRadius) * t
                } else {
                    val t = (easedCp - 0.55f) / 0.45f
                    deviceCornerRadius * (1f - t)
                }

                // Card fades in from icon, then clears smoothly at the end to reveal app
                val cardFadeIn = (cp / 0.18f).coerceIn(0f, 1f)
                val cardClear = if (p <= 0.78f) 1f else (1f - ((p - 0.78f) / 0.22f)).coerceIn(0f, 1f)
                val cardAlpha = (cardFadeIn * cardClear * 238f).toInt().coerceIn(0, 255)

                if (cardAlpha > 0) {
                    cardPaint.alpha = cardAlpha
                    canvas.drawRoundRect(cardRect, cornerRadius, cornerRadius, cardPaint)

                    val strokeAlpha = (cardAlpha * 0.25f).toInt().coerceIn(0, 255)
                    cardStrokePaint.strokeWidth = 1.2f * density
                    cardStrokePaint.color = Color.argb(strokeAlpha, baseR, baseG, baseB)
                    canvas.drawRoundRect(cardRect, cornerRadius, cornerRadius, cardStrokePaint)
                }
            }

            // 5. Mode B: Icon glyph springs to screen center and fades as card expands
            if (drawGlyph && iconDrawable != null && p < 0.65f) {
                val gp = (p / 0.45f).coerceIn(0f, 1f)
                val springGp = bloomEase.getInterpolation(gp)
                val gx = startCx + (screenCx - startCx) * springGp
                val gy = startCy + (screenCy - startCy) * springGp
                val scale = 1f + 0.28f * sin(gp * Math.PI).toFloat()
                val halfW = startBounds.width() * 0.5f * scale
                val halfH = startBounds.height() * 0.5f * scale
                val glyphAlpha = if (p < 0.35f) 255 else ((1f - ((p - 0.35f) / 0.30f)) * 255f).toInt().coerceIn(0, 255)

                if (glyphAlpha > 0) {
                    glyphBounds.set(
                        (gx - halfW).toInt(),
                        (gy - halfH).toInt(),
                        (gx + halfW).toInt(),
                        (gy + halfH).toInt(),
                    )
                    iconDrawable.bounds = glyphBounds
                    iconDrawable.alpha = glyphAlpha
                    iconDrawable.draw(canvas)
                }
            }
        }
    }
}
