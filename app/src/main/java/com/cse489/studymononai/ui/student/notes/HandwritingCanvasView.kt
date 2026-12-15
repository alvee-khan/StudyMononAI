package com.cse489.studymononai.ui.student.notes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import java.io.ByteArrayOutputStream

class HandwritingCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class StrokeRecord(
        val path: Path,
        val color: Int,
        val width: Float,
        val isEraser: Boolean
    )

    private val strokes = mutableListOf<StrokeRecord>()
    private var activePath: Path? = null
    private var lastX = 0f
    private var lastY = 0f

    private var currentColor: Int = Color.parseColor("#4F46E5")
    private var baseStrokeWidth: Float = 3.5f * resources.displayMetrics.density
    private var isEraserMode: Boolean = false

    private var baseBitmap: Bitmap? = null
    private var inkBitmap: Bitmap? = null
    private var inkCanvas: Canvas? = null

    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val eraserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    private val ruleLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2294A3B8")
        strokeWidth = 1f * resources.displayMetrics.density
    }

    var onStrokeChanged: (() -> Unit)? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        if (oldw > 0 && oldh > 0 && (w != oldw || h != oldh)) {
            val scaleMatrix = Matrix().apply {
                setScale(w.toFloat() / oldw.toFloat(), h.toFloat() / oldh.toFloat())
            }
            strokes.forEach { record ->
                record.path.transform(scaleMatrix)
            }
        }

        inkBitmap?.recycle()
        inkBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        inkCanvas = Canvas(inkBitmap!!)
        redrawAllStrokes()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val lineSpacing = 34f * resources.displayMetrics.density
        var y = lineSpacing
        while (y < height) {
            canvas.drawLine(0f, y, width.toFloat(), y, ruleLinePaint)
            y += lineSpacing
        }

        inkBitmap?.let { canvas.drawBitmap(it, 0f, 0f, null) }

        activePath?.let { path ->
            if (!isEraserMode) {
                drawPaint.color = currentColor
                drawPaint.strokeWidth = baseStrokeWidth
                canvas.drawPath(path, drawPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y

        val toolType = event.getToolType(0)
        val hardwareEraser = toolType == MotionEvent.TOOL_TYPE_ERASER ||
                (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
        val effectiveEraser = isEraserMode || hardwareEraser

        val pressureMultiplier = if (toolType == MotionEvent.TOOL_TYPE_STYLUS) {
            (0.65f + 0.7f * event.pressure.coerceIn(0.2f, 1.4f))
        } else {
            1f
        }
        val effectiveWidth = if (effectiveEraser) {
            baseStrokeWidth * 3.2f
        } else {
            baseStrokeWidth * pressureMultiplier
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                activePath = Path().apply {
                    moveTo(x, y)
                    lineTo(x + 0.1f, y + 0.1f)
                }
                lastX = x
                lastY = y

                if (effectiveEraser) {
                    eraserPaint.strokeWidth = effectiveWidth
                    inkCanvas?.drawPath(activePath!!, eraserPaint)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val path = activePath ?: return false
                val midX = (x + lastX) / 2f
                val midY = (y + lastY) / 2f
                path.quadTo(lastX, lastY, midX, midY)
                lastX = x
                lastY = y

                if (effectiveEraser) {
                    eraserPaint.strokeWidth = effectiveWidth
                    inkCanvas?.drawPath(path, eraserPaint)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val finishedPath = activePath ?: return false
                finishedPath.lineTo(x, y)

                val record = StrokeRecord(
                    path = finishedPath,
                    color = currentColor,
                    width = effectiveWidth,
                    isEraser = effectiveEraser
                )
                strokes.add(record)
                commitStrokeToCanvas(record)

                activePath = null
                invalidate()
                onStrokeChanged?.invoke()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun commitStrokeToCanvas(record: StrokeRecord) {
        val canvas = inkCanvas ?: return
        if (record.isEraser) {
            eraserPaint.strokeWidth = record.width
            canvas.drawPath(record.path, eraserPaint)
        } else {
            drawPaint.color = record.color
            drawPaint.strokeWidth = record.width
            canvas.drawPath(record.path, drawPaint)
        }
    }

    private fun redrawAllStrokes() {
        val canvas = inkCanvas ?: return
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        baseBitmap?.let { bmp ->
            val destRect = Rect(0, 0, width, height)
            canvas.drawBitmap(bmp, null, destRect, null)
        }

        strokes.forEach { commitStrokeToCanvas(it) }
        invalidate()
    }

    fun setPenColor(color: Int) {
        isEraserMode = false
        currentColor = color
    }

    fun setPenThicknessDp(dp: Float) {
        baseStrokeWidth = dp * resources.displayMetrics.density
    }

    fun setEraserEnabled(enabled: Boolean) {
        isEraserMode = enabled
    }

    fun undo(): Boolean {
        if (strokes.isEmpty()) return false
        strokes.removeAt(strokes.lastIndex)
        redrawAllStrokes()
        onStrokeChanged?.invoke()
        return true
    }

    fun clearAll() {
        strokes.clear()
        baseBitmap = null
        redrawAllStrokes()
        onStrokeChanged?.invoke()
    }

    fun loadExistingBitmap(bitmap: Bitmap) {
        baseBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        strokes.clear()
        if (width > 0 && height > 0) {
            redrawAllStrokes()
        }
        onStrokeChanged?.invoke()
    }

    fun hasContent(): Boolean = strokes.isNotEmpty() || baseBitmap != null

    fun renderPreviewBitmap(): Bitmap? {
        if (!hasContent() || width <= 0 || height <= 0) return null
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)

        val lineSpacing = 34f * resources.displayMetrics.density
        val exportRulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E2E8F0")
            strokeWidth = 1f * resources.displayMetrics.density
        }
        var y = lineSpacing
        while (y < height) {
            canvas.drawLine(0f, y, width.toFloat(), y, exportRulePaint)
            y += lineSpacing
        }

        inkBitmap?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        return out
    }

    fun exportToPngBytes(): ByteArray? {
        val bmp = renderPreviewBitmap() ?: return null
        val stream = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 95, stream)
        bmp.recycle()
        return stream.toByteArray()
    }
}