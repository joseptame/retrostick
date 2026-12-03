package com.retrostick.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.View

/**
 * Detalles' duration ruler: the time played as a bar, with a mark for each HowLongToBeat time and its label
 * under it. Times that are equal or close keep every label: they move aside instead of overlapping.
 */
class DurationRuler(
    context: Context,
    /** The times to mark, shortest first: hours and name («Historia»). */
    private val marks: List<Pair<Double, String>>,
    private val playedHours: Double,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hoursFont = context.resources.getFont(R.font.inter_bold)
    private val nameFont = context.resources.getFont(R.font.inter_regular)

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dp(26f).toInt())

    override fun onDraw(canvas: Canvas) {
        if (marks.isEmpty()) return
        val w = width.toFloat()
        // Past the longest time, the ruler grows to what has been played
        val scale = maxOf(marks.maxOf { it.first }, playedHours)
        fun x(h: Double) = (h / scale * w).toFloat()
        fun bar(to: Float, color: Int) {
            paint.color = color
            canvas.drawRoundRect(RectF(0f, dp(3f), to, dp(8f)), dp(2.5f), dp(2.5f), paint)
        }
        bar(w, Color.parseColor("#1FFFFFFF"))
        if (playedHours > 0) bar(maxOf(dp(4f), x(playedHours)), context.getColor(R.color.brand_accent))

        paint.color = context.getColor(R.color.text)
        marks.forEach { (h, _) ->
            val left = (x(h) - dp(1f)).coerceIn(0f, w - dp(2f))
            canvas.drawRect(left, dp(0.5f), left + dp(2f), dp(11f), paint)
        }

        paint.textSize = sp(9f)
        val space = dp(3f)
        val labels = marks.map { (h, name) ->
            val hours = Times.hours(h)
            paint.typeface = hoursFont
            val hoursWidth = paint.measureText(hours)
            paint.typeface = nameFont
            Triple(hours, name, hoursWidth to hoursWidth + space + paint.measureText(name))
        }
        val widths = labels.map { it.third.second }
        // Centred under its mark; then right to left so none runs into the next, then left to right so all fit
        val gap = dp(10f)
        val starts = FloatArray(marks.size) { x(marks[it].first) - widths[it] / 2 }
        var end = w
        for (i in marks.indices.reversed()) {
            starts[i] = minOf(starts[i], end - widths[i])
            end = starts[i] - gap
        }
        var start = 0f
        for (i in marks.indices) {
            starts[i] = maxOf(starts[i], start)
            start = starts[i] + widths[i] + gap
        }
        val baseline = dp(22f)
        labels.forEachIndexed { i, (hours, name, size) ->
            paint.typeface = hoursFont
            paint.color = context.getColor(R.color.text)
            canvas.drawText(hours, starts[i], baseline, paint)
            paint.typeface = nameFont
            paint.color = context.getColor(R.color.text_2)
            canvas.drawText(name, starts[i] + size.first + space, baseline, paint)
        }
    }
}
