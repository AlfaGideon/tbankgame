package com.tbankgame.coach

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

/**
 * Draws the glowing highlight over (a) the recommended hand card and
 * (b) the recommended board cell. Full-screen, non-touchable layer.
 */
class HighlightView(context: Context) : View(context) {

    private val mainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#FFEB3B")
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#66FFEB3B")
    }
    private val cellFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#33FFEB3B")
    }
    private val handFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#26FF9800")
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#FF6F00")
    }
    private val badgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeWidth = 3f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#E66A1B00")
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val rec = CoachRuntime.recommendation ?: return
        if (CoachRuntime.capturePaused) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val layout = CoachRuntime.lastLayout
        val density = resources.displayMetrics.density
        mainPaint.strokeWidth = 6f * density
        glowPaint.strokeWidth = 13f * density
        badgeStrokePaint.strokeWidth = 2.5f * density

        val pulse = ((System.currentTimeMillis() / 350L) % 2L == 0L)
        mainPaint.alpha = if (pulse) 255 else 190
        glowPaint.alpha = if (pulse) 110 else 60

        // Recommended cell
        val cellNorm = layout.boardCells()[rec.row * 3 + rec.col]
        val cell = cellNorm.toPixels(w, h)
        val corner = w * 0.018f
        canvas.drawRoundRect(cell, corner, corner, cellFillPaint)
        drawGlowRect(canvas, cell, corner)

        // Recommended hand card
        val slot = CoachRuntime.slotFor(rec.handIndex)
        val handNorm = layout.handSlotRect(slot, CoachRuntime.handCount.coerceIn(1, 3))
        val hand = handNorm.toPixels(w, h)
        canvas.drawRoundRect(hand, corner, corner, handFillPaint)
        drawGlowRect(canvas, hand, corner)

        // Numbered badge on the hand card: "1" = take this card
        val badgeR = w * 0.030f
        val bx = hand.left + badgeR * 0.9f
        val by = hand.top + badgeR * 0.9f
        canvas.drawCircle(bx, by, badgeR, badgePaint)
        canvas.drawCircle(bx, by, badgeR, badgeStrokePaint)
        textPaint.textSize = badgeR * 1.15f
        val label = "${rec.handIndex + 1}"
        val fontMetrics = textPaint.fontMetrics
        val textY = by - (fontMetrics.ascent + fontMetrics.descent) / 2f
        canvas.drawText(label, bx, textY, textPaint)

        // "СЮДА" label above the cell
        val labelText = "СЮДА"
        textPaint.textSize = w * 0.034f
        val textW = textPaint.measureText(labelText)
        val padX = w * 0.016f
        val labelH = w * 0.052f
        var labelTop = cell.top - labelH - w * 0.010f
        if (labelTop < w * 0.01f) labelTop = cell.bottom + w * 0.010f
        val labelRect = RectF(cell.centerX() - textW / 2f - padX, labelTop, cell.centerX() + textW / 2f + padX, labelTop + labelH)
        canvas.drawRoundRect(labelRect, labelH / 2f, labelH / 2f, labelBgPaint)
        val fm = textPaint.fontMetrics
        val ly = labelTop + labelH / 2f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(labelText, cell.centerX(), ly, textPaint)
    }

    private fun drawGlowRect(canvas: Canvas, rect: RectF, corner: Float) {
        canvas.drawRoundRect(rect, corner, corner, glowPaint)
        canvas.drawRoundRect(rect, corner, corner, mainPaint)
    }
}

/**
 * Owns the overlay windows:
 *  - the highlight layer (glowing frames on the card and the cell),
 *  - a SMALL SQUARE bubble (collapsed state, draggable, tap to expand),
 *  - a compact expanded panel (draggable by its header, tap "▾" to collapse).
 *
 * Screen analysis (CaptureService) runs independently of the collapsed /
 * expanded state: collapsing the widget never stops the analysis, the
 * bubble just keeps showing the current recommendation number.
 */
object OverlayController {

    private var highlightView: HighlightView? = null
    private var panelRoot: LinearLayout? = null
    private var bubbleRoot: LinearLayout? = null
    private var titleView: TextView? = null
    private var bodyView: TextView? = null
    private var detailView: TextView? = null
    private var pauseButton: Button? = null
    private var bubbleMainView: TextView? = null
    private var bubbleSubView: TextView? = null
    private var bubbleBackground: GradientDrawable? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    /** false = small square bubble only; true = expanded panel. */
    private var expanded: Boolean = false
    private var bubbleX: Int = -1
    private var bubbleY: Int = -1
    private var expandedX: Int = -1
    private var expandedY: Int = -1

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pulseRunnable = object : Runnable {
        override fun run() {
            highlightView?.invalidate()
            if (highlightView != null) mainHandler.postDelayed(this, 300L)
        }
    }

    fun isShowing(): Boolean = highlightView != null
    fun isExpanded(): Boolean = expanded

    private fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).toInt()

    @Synchronized
    fun show(context: Context) {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = context.resources.displayMetrics
        val screenW = metrics.widthPixels
        val screenH = metrics.heightPixels
        val bubbleSize = dp(context, 62f)

        if (highlightView == null) {
            val hv = HighlightView(context)
            val highlightParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.START }
            wm.addView(hv, highlightParams)
            highlightView = hv
            mainHandler.post(pulseRunnable)
        }

        if (bubbleRoot == null) {
            val bubbleBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 16f).toFloat()
                setColor(Color.parseColor("#E61D0733"))
                setStroke(dp(context, 2f), Color.parseColor("#FFEB3B"))
            }
            bubbleBackground = bubbleBg
            val bubble = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(context, 2f), dp(context, 4f), dp(context, 2f), dp(context, 4f))
                background = bubbleBg
            }
            val bubbleMain = TextView(context).apply {
                text = "★"
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#FFEB3B"))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            val bubbleSub = TextView(context).apply {
                text = "···"
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            bubble.addView(bubbleMain)
            bubble.addView(bubbleSub)
            bubbleMainView = bubbleMain
            bubbleSubView = bubbleSub

            if (bubbleX < 0) {
                bubbleX = (screenW - bubbleSize - dp(context, 12f)).coerceAtLeast(0)
                bubbleY = (screenH * 0.42f).toInt()
            }
            val bParams = WindowManager.LayoutParams(
                bubbleSize,
                bubbleSize,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                android.graphics.PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = bubbleX
                y = bubbleY
            }
            bubbleParams = bParams

            // Drag the bubble around; a tap (no drag) expands the panel.
            var downRawX = 0f
            var downRawY = 0f
            var startX = 0
            var startY = 0
            var moved = false
            bubble.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startX = bParams.x
                        startY = bParams.y
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - downRawX).toInt()
                        val dy = (event.rawY - downRawY).toInt()
                        if (abs(dx) > dp(context, 6f) || abs(dy) > dp(context, 6f)) moved = true
                        if (moved) {
                            bParams.x = (startX + dx).coerceIn(0, maxOf(0, screenW - bubbleSize))
                            bParams.y = (startY + dy).coerceIn(0, maxOf(0, screenH - bubbleSize))
                            bubbleX = bParams.x
                            bubbleY = bParams.y
                            runCatching { wm.updateViewLayout(bubble, bParams) }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) setExpanded(context, true)
                        true
                    }
                    else -> true
                }
            }
            wm.addView(bubble, bParams)
            bubbleRoot = bubble
        }

        if (panelRoot == null) {
            val panelWidth = (screenW * 0.92f).toInt()
                .coerceAtMost(dp(context, 360f))
                .coerceAtLeast(dp(context, 220f))

            val panel = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(context, 10f), dp(context, 7f), dp(context, 10f), dp(context, 7f))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(context, 14f).toFloat()
                    setColor(Color.parseColor("#E61D0733"))
                    setStroke(dp(context, 1f), Color.parseColor("#8E6FD8"))
                }
            }

            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val title = TextView(context).apply {
                // flex width; this area is also the drag handle of the panel
                textSize = 14f
                setTextColor(Color.parseColor("#FFEB3B"))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            fun smallButton(text: String, onClick: () -> Unit): Button =
                Button(context).apply {
                    this.text = text
                    textSize = 13f
                    setTextColor(Color.WHITE)
                    setPadding(dp(context, 6f), dp(context, 2f), dp(context, 6f), dp(context, 2f))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(context, 10f).toFloat()
                        setColor(Color.parseColor("#FF6F00"))
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(context, 6f) }
                    setOnClickListener { onClick() }
                }

            val collapseBtn = smallButton("▾") { setExpanded(context, false) }
            val pauseBtn = smallButton("⏸") {
                CoachRuntime.capturePaused = !CoachRuntime.capturePaused
                pauseButton?.text = if (CoachRuntime.capturePaused) "▶" else "⏸"
                highlightView?.invalidate()
                updateFromRuntime(context)
            }
            pauseButton = pauseBtn
            val manualBtn = smallButton("✎") {
                val intent = Intent(context, ManualActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
            val closeBtn = smallButton("✕") {
                hide(context)
                context.stopService(Intent(context, CaptureService::class.java))
                context.stopService(Intent(context, OverlayService::class.java))
            }
            header.addView(title)
            header.addView(collapseBtn)
            header.addView(pauseBtn)
            header.addView(manualBtn)
            header.addView(closeBtn)

            val body = TextView(context).apply {
                textSize = 12f
                setTextColor(Color.parseColor("#F3EFFF"))
                setPadding(0, dp(context, 3f), 0, 0)
            }
            val detail = TextView(context).apply {
                textSize = 10.5f
                setTextColor(Color.parseColor("#C9B8F2"))
                setPadding(0, dp(context, 2f), 0, 0)
            }
            panel.addView(header)
            panel.addView(body)
            panel.addView(detail)
            titleView = title
            bodyView = body
            detailView = detail

            if (expandedX < 0) {
                expandedX = ((screenW - panelWidth) / 2).coerceAtLeast(0)
                expandedY = (screenH * (CoachRuntime.lastLayout.boardRect().bottom + 0.012f)).toInt()
            }
            val params = WindowManager.LayoutParams(
                panelWidth,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                android.graphics.PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = expandedX
                y = expandedY
            }
            panelParams = params

            // Drag the expanded panel by its header (title area).
            var downRawX = 0f
            var downRawY = 0f
            var startX = 0
            var startY = 0
            header.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startX = params.x
                        startY = params.y
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - downRawX).toInt()
                        val dy = (event.rawY - downRawY).toInt()
                        params.x = (startX + dx).coerceIn(0, maxOf(0, screenW - panelWidth))
                        params.y = (startY + dy).coerceIn(0, maxOf(0, screenH - dp(context, 90f)))
                        expandedX = params.x
                        expandedY = params.y
                        runCatching { wm.updateViewLayout(panel, params) }
                        true
                    }
                    else -> true
                }
            }

            wm.addView(panel, params)
            panelRoot = panel
        } else if (!expanded) {
            // Panel exists but is collapsed; nothing to re-anchor.
        } else if (expandedX < 0) {
            panelParams?.y =
                (screenH * (CoachRuntime.lastLayout.boardRect().bottom + 0.012f)).toInt()
        }

        applyExpandedVisibility()
        updateFromRuntime(context)
        highlightView?.invalidate()
    }

    private fun applyExpandedVisibility() {
        panelRoot?.visibility = if (expanded) View.VISIBLE else View.GONE
        bubbleRoot?.visibility = if (expanded) View.GONE else View.VISIBLE
    }

    @Synchronized
    fun setExpanded(context: Context, toExpanded: Boolean) {
        expanded = toExpanded
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = context.resources.displayMetrics
        if (toExpanded) {
            val p = panelParams
            val root = panelRoot
            if (p != null && root != null) {
                if (expandedX < 0) {
                    expandedX = p.x
                    expandedY = (metrics.heightPixels *
                        (CoachRuntime.lastLayout.boardRect().bottom + 0.012f)).toInt()
                    p.y = expandedY
                } else {
                    p.x = expandedX
                    p.y = expandedY
                }
                runCatching { wm.updateViewLayout(root, p) }
            }
        } else {
            val b = bubbleParams
            val root = bubbleRoot
            if (b != null && root != null) {
                if (bubbleX >= 0) {
                    b.x = bubbleX
                    b.y = bubbleY
                }
                runCatching { wm.updateViewLayout(root, b) }
            }
        }
        applyExpandedVisibility()
        updateFromRuntime(context)
    }

    @Synchronized
    fun updateFromRuntime(context: Context) {
        val rec = CoachRuntime.recommendation
        val paused = CoachRuntime.capturePaused
        titleView?.text = when {
            paused -> "Т-тренер на паузе"
            CoachRuntime.ourTurn == false && rec != null -> "Ход соперника — готовлю подсказку"
            rec != null -> "★ Лучший ход"
            else -> "Т-тренер карт"
        }
        bodyView?.text = when {
            paused -> "Нажмите ▶, чтобы продолжить. Кнопка ✎ открывает ручной ввод позиции."
            rec != null -> rec.explanation
            else -> CoachRuntime.bodyText
        }
        val details = mutableListOf<String>()
        CoachRuntime.detailText.takeIf { it.isNotBlank() }?.let { details.add(it) }
        if (rec != null && rec.alternatives.isNotEmpty()) {
            val altText = rec.alternatives.joinToString("\n") { alt ->
                val altName = CardLibrary.nameFor(alt.card)
                "• карта №${alt.handIndex + 1} «$altName» → ${Dir.cellNameRu(alt.row, alt.col)}" +
                    if (alt.captures > 0) " (захват: ${alt.captures})" else ""
            }
            details.add("Запасные варианты:\n$altText")
        }
        detailView?.visibility = if (details.isEmpty()) View.GONE else View.VISIBLE
        detailView?.text = details.joinToString("\n")
        pauseButton?.text = if (paused) "▶" else "⏸"

        // --- Collapsed bubble content (analysis keeps running meanwhile) ---
        val bubbleBgColor: String
        when {
            paused -> {
                bubbleMainView?.text = "⏸"
                bubbleSubView?.text = "ПАУЗА"
                bubbleBgColor = "#37474F"
            }
            rec != null -> {
                bubbleMainView?.text = "★"
                val capSuffix = if (rec.captures > 0) " +${rec.captures}" else ""
                bubbleSubView?.text = "№${rec.handIndex + 1}$capSuffix"
                bubbleBgColor = when {
                    CoachRuntime.ourTurn == false -> "#4527A0"
                    rec.safeAgainstKnown -> "#1B5E20"
                    else -> "#E65100"
                }
            }
            else -> {
                bubbleMainView?.text = "★"
                bubbleSubView?.text = "···"
                bubbleBgColor = "#E61D0733"
            }
        }
        bubbleBackground?.setColor(Color.parseColor(bubbleBgColor))
    }

    @Synchronized
    fun hide(context: Context) {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        highlightView?.let { runCatching { wm.removeView(it) } }
        panelRoot?.let { runCatching { wm.removeView(it) } }
        bubbleRoot?.let { runCatching { wm.removeView(it) } }
        highlightView = null
        panelRoot = null
        bubbleRoot = null
        titleView = null
        bodyView = null
        detailView = null
        pauseButton = null
        bubbleMainView = null
        bubbleSubView = null
        bubbleBackground = null
        panelParams = null
        bubbleParams = null
        expanded = false
        mainHandler.removeCallbacks(pulseRunnable)
    }
}

fun overlayToast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
}
