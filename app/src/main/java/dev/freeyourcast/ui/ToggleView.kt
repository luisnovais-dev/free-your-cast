package dev.freeyourcast.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.widget.Checkable
import androidx.core.content.ContextCompat
import dev.freeyourcast.R

/**
 * Seletor ligado/desligado do mock (`Config`): trilho de 69×37 dp e knob de 27 dp.
 *
 * Desenho próprio, não o SwitchCompat: o SwitchPreferenceCompat sincroniza
 * qualquer view [Checkable] com o valor da preferência (`android:id/switch_widget`).
 * Ligado: trilho em accent, knob em onAccent à direita. Desligado: cartão com
 * borda muted de 2 dp, knob muted à esquerda. Desabilitado: 50% de opacidade.
 */
class ToggleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs), Checkable {

    private var checked = false
    private val density = resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackRect = RectF()
    private val colorAccent = ContextCompat.getColor(context, R.color.fyc_accent)
    private val colorOnAccent = ContextCompat.getColor(context, R.color.fyc_on_accent)
    private val colorCard = ContextCompat.getColor(context, R.color.fyc_card)
    private val colorMuted = ContextCompat.getColor(context, R.color.fyc_muted)

    init {
        // Só o SwitchPreferenceCompat controla o valor; a view não captura toque nem foco
        // (o foco fica na linha). O estado é anunciado pela descrição de acessibilidade.
        isFocusable = false
        isClickable = false
        contentDescription = context.getString(R.string.toggle_off)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize((TRACK_W_DP * density).toInt(), widthMeasureSpec),
            resolveSize((TRACK_H_DP * density).toInt(), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val strokeW = STROKE_DP * density
        val knobD = KNOB_DP * density
        val margin = (h - knobD) / 2f
        val alpha = if (isEnabled) 255 else 128

        trackRect.set(strokeW / 2, strokeW / 2, w - strokeW / 2, h - strokeW / 2)
        val radius = (h - strokeW) / 2f
        trackPaint.style = Paint.Style.FILL
        trackPaint.color = if (checked) colorAccent else colorCard
        trackPaint.alpha = alpha
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint)
        if (!checked) {
            trackPaint.style = Paint.Style.STROKE
            trackPaint.strokeWidth = strokeW
            trackPaint.color = colorMuted
            trackPaint.alpha = alpha
            canvas.drawRoundRect(trackRect, radius, radius, trackPaint)
        }

        val knobCx = if (checked) w - margin - knobD / 2f else margin + knobD / 2f
        knobPaint.color = if (checked) colorOnAccent else colorMuted
        knobPaint.alpha = alpha
        canvas.drawCircle(knobCx, h / 2f, knobD / 2f, knobPaint)
    }

    override fun isChecked(): Boolean = checked

    override fun setChecked(value: Boolean) {
        if (checked != value) {
            checked = value
            contentDescription = context.getString(
                if (value) R.string.toggle_on else R.string.toggle_off,
            )
            invalidate()
        }
    }

    override fun toggle() {
        isChecked = !checked
    }

    private companion object {
        const val TRACK_W_DP = 69f
        const val TRACK_H_DP = 37f
        const val KNOB_DP = 27f
        const val STROKE_DP = 2f
    }
}
