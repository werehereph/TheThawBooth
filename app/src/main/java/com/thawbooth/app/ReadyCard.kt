package com.thawbooth.app

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** The pause notice: "GET READY", a ring that empties around the seconds, then who is next. */
class ReadyCard(context: Context, title: String, private val bold: Typeface, semi: Typeface) : LinearLayout(context) {
    private val d = resources.displayMetrics.density
    private fun px(v: Int) = (v * d).toInt()
    private val yellow = Color.parseColor("#FFC83D")
    private var seconds = 0
    private var fraction = 1f

    private val ring = object : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val stroke = 11 * d
            val box = RectF(stroke / 2, stroke / 2, width - stroke / 2, height - stroke / 2)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = stroke
            paint.color = Color.argb(38, 255, 255, 255)
            canvas.drawOval(box, paint)
            paint.color = yellow
            canvas.drawArc(box, -90f, 360f * fraction, false, paint)
            paint.style = Paint.Style.FILL; paint.color = Color.WHITE
            paint.typeface = bold; paint.textSize = 64 * d; paint.textAlign = Paint.Align.CENTER
            canvas.drawText(seconds.toString(), width / 2f, height / 2f - (paint.ascent() + paint.descent()) / 2, paint)
        }
    }

    private fun line(size: Float, color: Int, font: Typeface) = TextView(context).apply {
        textSize = size; setTextColor(color); typeface = font; gravity = Gravity.CENTER; includeFontPadding = false
    }
    private val head = line(14f, yellow, bold).apply { text = title.uppercase(); letterSpacing = 0.35f }
    private val who = line(30f, Color.WHITE, semi)
    private val detail = line(15f, Color.argb(180, 255, 255, 255), Typeface.DEFAULT)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(px(20), px(24), px(20), px(24))
        background = GradientDrawable().apply { setColor(Color.parseColor("#EE16223B")); cornerRadius = 32 * d }
        addView(head)
        addView(ring, LayoutParams(px(130), px(130)).apply { topMargin = px(16); bottomMargin = px(16) })
        addView(who)
        addView(detail, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = px(6) })
    }

    fun show(next: String, info: String, left: Int, part: Float) {
        who.text = next
        detail.text = info
        detail.visibility = if (info.isEmpty()) GONE else VISIBLE
        seconds = left
        fraction = part.coerceIn(0f, 1f)
        ring.invalidate()
    }
}
