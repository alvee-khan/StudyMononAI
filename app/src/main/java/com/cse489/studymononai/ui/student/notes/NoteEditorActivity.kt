package com.cse489.studymononai.ui.student.notes

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.ActivityNoteEditorBinding
import com.cse489.studymononai.model.StudyNote
import com.cse489.studymononai.utils.CloudinaryUploader
import com.cse489.studymononai.utils.UiUtils
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlin.math.min

class NoteEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityNoteEditorBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private var noteId: String = ""
    private var subjectId: String = ""
    private var subjectTitle: String = ""
    private var isReadOnly: Boolean = false
    private var existingHandwritingUrl: String = ""
    private var latestHandwritingBitmap: Bitmap? = null
    private var isHandwritingMode: Boolean = false
    private var isFullScreenCanvas: Boolean = false
    private var handwritingModified: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNoteEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiUtils.applyFullSystemBarInsets(binding.rootNoteEditor)

        noteId = intent.getStringExtra("NOTE_ID").orEmpty()
        subjectId = intent.getStringExtra("SUBJECT_ID").orEmpty()
        subjectTitle = intent.getStringExtra("SUBJECT_TITLE").orEmpty().ifEmpty { "General" }
        isReadOnly = intent.getBooleanExtra("READ_ONLY", false)

        binding.tvEditorHeader.text = when {
            isReadOnly -> "Shared Study Note"
            noteId.isEmpty() -> "New Study Note"
            else -> "Edit Study Note"
        }
        binding.tvSubjectBadge.text = "Subject: $subjectTitle"

        binding.btnBackNote.setOnClickListener { finish() }

        // Tap the handwritten preview image itself to view full screen (works in Edit & Read-Only modes)
        binding.ivHandwritingPreview.isClickable = true
        binding.ivHandwritingPreview.isFocusable = true
        binding.ivHandwritingPreview.setOnClickListener {
            openFullScreenHandwritingViewer()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isFullScreenCanvas) {
                    setFullScreenCanvas(false)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        binding.etNoteContent.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val text = s?.toString().orEmpty().trim()
                val words = if (text.isEmpty()) 0 else text.split(Regex("\\s+")).size
                binding.tvWordCount.text = "$words words • ${text.length} chars"
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        if (isReadOnly) {
            applyReadOnlyMode()
        } else {
            setupHandwritingControls()
        }

        if (noteId.isNotEmpty()) {
            loadExistingNote()
        }

        binding.btnSaveNote.setOnClickListener { saveNote() }
    }

    private fun applyReadOnlyMode() {
        binding.btnSaveNote.visibility = View.GONE
        binding.btnFullScreenCanvas.visibility = View.GONE
        binding.btnQuickPenPill.visibility = View.GONE
        binding.btnEditHandwriting.visibility = View.GONE
        binding.btnRemoveHandwriting.visibility = View.GONE

        binding.etNoteTitle.isEnabled = false
        binding.etNoteTitle.isFocusable = false
        binding.etNoteContent.isEnabled = false
        binding.etNoteContent.isFocusable = false
    }

    private fun setupHandwritingControls() {
        binding.btnQuickPenPill.setOnClickListener {
            setHandwritingMode(!isHandwritingMode)
        }

        binding.btnFullScreenCanvas.setOnClickListener {
            setFullScreenCanvas(!isFullScreenCanvas)
        }

        binding.btnExitFullScreen.setOnClickListener {
            setFullScreenCanvas(false)
        }

        binding.btnDoneHandwriting.setOnClickListener {
            if (isFullScreenCanvas) {
                setFullScreenCanvas(false)
            }
            setHandwritingMode(false)
        }

        binding.btnEditHandwriting.setOnClickListener {
            setHandwritingMode(true)
        }

        binding.btnRemoveHandwriting.setOnClickListener {
            binding.handwritingCanvas.clearAll()
            existingHandwritingUrl = ""
            latestHandwritingBitmap = null
            handwritingModified = true
            binding.cardHandwritingPreview.visibility = View.GONE
            binding.ivHandwritingPreview.setImageDrawable(null)
            Toast.makeText(this, "Handwritten note removed", Toast.LENGTH_SHORT).show()
        }

        binding.handwritingCanvas.onStrokeChanged = {
            handwritingModified = true
            binding.tvCanvasHint.visibility =
                if (binding.handwritingCanvas.hasContent()) View.GONE else View.VISIBLE
        }

        val swatches = listOf(
            binding.swatchIndigo to Color.parseColor("#4F46E5"),
            binding.swatchBlack to Color.parseColor("#1E293B"),
            binding.swatchRed to Color.parseColor("#DC2626"),
            binding.swatchGreen to Color.parseColor("#059669"),
            binding.swatchBlue to Color.parseColor("#2563EB")
        )

        fun highlightSwatch(activeView: View) {
            swatches.forEach { (view, _) ->
                view.scaleX = if (view == activeView) 1.2f else 1.0f
                view.scaleY = if (view == activeView) 1.2f else 1.0f
            }
            binding.btnToolEraser.imageTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.text_secondary)
            )
        }

        swatches.forEach { (view, color) ->
            view.setOnClickListener {
                binding.handwritingCanvas.setPenColor(color)
                highlightSwatch(view)
            }
        }
        highlightSwatch(binding.swatchIndigo)

        val thicknessButtons = listOf(
            binding.btnStrokeThin to 3.5f,
            binding.btnStrokeMedium to 6.5f,
            binding.btnStrokeBold to 11.0f
        )

        fun selectThickness(selectedView: View, dp: Float) {
            binding.handwritingCanvas.setPenThicknessDp(dp)
            binding.handwritingCanvas.setEraserEnabled(false)
            thicknessButtons.forEach { (btn, _) ->
                if (btn == selectedView) {
                    btn.setBackgroundResource(R.drawable.bg_status_pill)
                    btn.setTextColor(ContextCompat.getColor(this, R.color.primary_indigo))
                } else {
                    btn.background = null
                    btn.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                }
            }
        }

        thicknessButtons.forEach { (btn, dp) ->
            btn.setOnClickListener { selectThickness(btn, dp) }
        }
        selectThickness(binding.btnStrokeThin, 3.5f)

        binding.btnToolEraser.setOnClickListener {
            binding.handwritingCanvas.setEraserEnabled(true)
            binding.btnToolEraser.imageTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.primary_indigo)
            )
        }

        binding.btnToolUndo.setOnClickListener {
            binding.handwritingCanvas.undo()
        }

        binding.btnToolClear.setOnClickListener {
            binding.handwritingCanvas.clearAll()
            existingHandwritingUrl = ""
            latestHandwritingBitmap = null
            handwritingModified = true
        }
    }

    private fun setHandwritingMode(enabled: Boolean) {
        if (isReadOnly) return
        isHandwritingMode = enabled

        if (enabled) {
            hideKeyboard()
            binding.containerTextEditorMode.visibility = View.GONE
            binding.containerHandwritingMode.visibility = View.VISIBLE
            binding.btnFullScreenCanvas.visibility = View.VISIBLE
            binding.tvCanvasHint.visibility =
                if (binding.handwritingCanvas.hasContent()) View.GONE else View.VISIBLE
            binding.tvQuickPenPillLabel.text = "Type"
        } else {
            if (isFullScreenCanvas) {
                setFullScreenCanvas(false)
            }
            binding.containerHandwritingMode.visibility = View.GONE
            binding.containerTextEditorMode.visibility = View.VISIBLE
            binding.btnFullScreenCanvas.visibility = View.GONE
            binding.tvQuickPenPillLabel.text = "Pen"

            updatePreviewCard()
        }
    }

    private fun setFullScreenCanvas(fullScreen: Boolean) {
        isFullScreenCanvas = fullScreen
        val dp16 = (16 * resources.displayMetrics.density).toInt()
        val dp10 = (10 * resources.displayMetrics.density).toInt()
        val dp18 = (18 * resources.displayMetrics.density).toInt()
        val cardParams = binding.cardNotePaper.layoutParams as ViewGroup.MarginLayoutParams

        if (fullScreen) {
            binding.topAppBarNote.visibility = View.GONE
            binding.rowNoteTitleHeader.visibility = View.GONE
            binding.dividerNoteHeader.visibility = View.GONE
            binding.btnExitFullScreen.visibility = View.VISIBLE

            cardParams.topMargin = 0
            binding.cardNotePaper.layoutParams = cardParams
            binding.cardNotePaper.setPadding(dp10, dp10, dp10, dp10)
        } else {
            binding.topAppBarNote.visibility = View.VISIBLE
            binding.rowNoteTitleHeader.visibility = View.VISIBLE
            binding.dividerNoteHeader.visibility = View.VISIBLE
            binding.btnExitFullScreen.visibility = View.GONE

            cardParams.topMargin = dp16
            binding.cardNotePaper.layoutParams = cardParams
            binding.cardNotePaper.setPadding(dp18, dp18, dp18, dp18)
        }
    }

    private fun updatePreviewCard() {
        val previewBmp: Bitmap? = binding.handwritingCanvas.renderPreviewBitmap()
        if (previewBmp != null) {
            latestHandwritingBitmap = previewBmp
            binding.cardHandwritingPreview.visibility = View.VISIBLE
            binding.ivHandwritingPreview.setImageBitmap(previewBmp)
        } else if (existingHandwritingUrl.isEmpty()) {
            latestHandwritingBitmap = null
            binding.cardHandwritingPreview.visibility = View.GONE
        }
    }

    private fun openFullScreenHandwritingViewer() {
        val bitmapToView = latestHandwritingBitmap
            ?: (binding.ivHandwritingPreview.drawable as? BitmapDrawable)?.bitmap
        if (bitmapToView == null) {
            Toast.makeText(this, "No handwritten image to view", Toast.LENGTH_SHORT).show()
            return
        }

        val density = resources.displayMetrics.density
        val dialog = Dialog(this, android.R.style.Theme_Material_NoActionBar_Fullscreen)

        val rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        val zoomableImage = ZoomableImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setImageBitmap(bitmapToView)
        }
        rootContainer.addView(zoomableImage)

        // Top Glass Header Bar inside Full-Screen Image Viewer
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                (16 * density).toInt(),
                (38 * density).toInt(),
                (16 * density).toInt(),
                (12 * density).toInt()
            )
            setBackgroundColor(Color.parseColor("#CC0F172A"))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val tvTitle = TextView(this).apply {
            text = binding.etNoteTitle.text.toString().trim().ifEmpty { "Handwritten Note" }
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

        val tvHint = TextView(this).apply {
            text = "Pinch to zoom • Double-tap to reset"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 12f
        }
        titleCol.addView(tvTitle)
        titleCol.addView(tvHint)

        val btnClose = ImageButton(this).apply {
            val sizePx = (40 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#33FFFFFF"))
            }
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            contentDescription = "Close Full Screen View"
            setOnClickListener { dialog.dismiss() }
        }

        topBar.addView(titleCol)
        topBar.addView(btnClose)
        rootContainer.addView(topBar)

        dialog.setContentView(rootContainer)
        dialog.show()
    }

    private fun loadExistingNote() {
        lifecycleScope.launch {
            try {
                val doc = db.collection("notes").document(noteId).get().await()
                val note = doc.toObject(StudyNote::class.java) ?: return@launch
                binding.etNoteTitle.setText(note.title)
                binding.etNoteContent.setText(note.content)
                existingHandwritingUrl = note.handwritingUrl

                if (existingHandwritingUrl.isNotEmpty()) {
                    val downloaded = CloudinaryUploader.downloadBitmap(existingHandwritingUrl)
                    if (downloaded != null) {
                        latestHandwritingBitmap = downloaded
                        binding.handwritingCanvas.loadExistingBitmap(downloaded)
                        binding.cardHandwritingPreview.visibility = View.VISIBLE
                        binding.ivHandwritingPreview.setImageBitmap(downloaded)
                        binding.tvCanvasHint.visibility = View.GONE
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun saveNote() {
        if (isReadOnly) return
        val uid = auth.currentUser?.uid ?: return
        val title = binding.etNoteTitle.text.toString().trim()
        val content = binding.etNoteContent.text.toString().trim()

        if (title.isEmpty()) {
            binding.etNoteTitle.error = "Enter a note title"
            return
        }

        val docRef = if (noteId.isEmpty()) {
            db.collection("notes").document()
        } else {
            db.collection("notes").document(noteId)
        }

        binding.btnSaveNote.isEnabled = false
        binding.btnSaveNote.text = "Saving..."

        lifecycleScope.launch {
            try {
                val finalHandwritingUrl = if (handwritingModified) {
                    val pngBytes = binding.handwritingCanvas.exportToPngBytes()
                    if (pngBytes != null) {
                        val upload = CloudinaryUploader.uploadPngBytes(
                            bytes = pngBytes,
                            fileName = "handwriting_${docRef.id}.png"
                        )
                        upload.secureUrl
                    } else {
                        ""
                    }
                } else {
                    existingHandwritingUrl
                }

                val note = StudyNote(
                    id = docRef.id,
                    userId = uid,
                    subjectId = subjectId,
                    subjectTitle = subjectTitle,
                    title = title,
                    content = content,
                    handwritingUrl = finalHandwritingUrl,
                    updatedAt = System.currentTimeMillis()
                )

                docRef.set(note).await()
                Toast.makeText(this@NoteEditorActivity, "Note saved", Toast.LENGTH_SHORT).show()
                finish()
            } catch (e: Exception) {
                binding.btnSaveNote.isEnabled = true
                binding.btnSaveNote.text = "Save"
                Toast.makeText(this@NoteEditorActivity, e.localizedMessage, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun hideKeyboard() {
        val view = currentFocus ?: binding.root
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    /**
     * Pinch-to-zoom, pan, and double-tap ImageView for viewing handwritten notes full screen.
     */
    private class ZoomableImageView(context: Context) : AppCompatImageView(context) {
        private val transformMatrix = Matrix()
        private val matrixValues = FloatArray(9)
        private var baseScale = 1f
        private var lastTouchX = 0f
        private var lastTouchY = 0f
        private var isDragging = false

        private val scaleDetector = ScaleGestureDetector(
            context,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val currentScale = getCurrentScale()
                    var factor = detector.scaleFactor
                    val targetScale = (currentScale * factor).coerceIn(baseScale, baseScale * 5f)
                    factor = targetScale / currentScale
                    transformMatrix.postScale(factor, factor, detector.focusX, detector.focusY)
                    imageMatrix = transformMatrix
                    return true
                }
            }
        )

        private val gestureDetector = GestureDetector(
            context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    val currentScale = getCurrentScale()
                    if (currentScale > baseScale * 1.15f) {
                        fitToScreen()
                    } else {
                        val targetScale = baseScale * 2.5f
                        val factor = targetScale / currentScale
                        transformMatrix.postScale(factor, factor, e.x, e.y)
                        imageMatrix = transformMatrix
                    }
                    return true
                }
            }
        )

        init {
            scaleType = ScaleType.MATRIX
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            fitToScreen()
        }

        override fun setImageBitmap(bm: Bitmap?) {
            super.setImageBitmap(bm)
            post { fitToScreen() }
        }

        private fun getCurrentScale(): Float {
            transformMatrix.getValues(matrixValues)
            return matrixValues[Matrix.MSCALE_X]
        }

        private fun fitToScreen() {
            val d = drawable ?: return
            if (width <= 0 || height <= 0 || d.intrinsicWidth <= 0 || d.intrinsicHeight <= 0) return

            val vw = width.toFloat()
            val vh = height.toFloat()
            val dw = d.intrinsicWidth.toFloat()
            val dh = d.intrinsicHeight.toFloat()

            baseScale = min(vw / dw, vh / dh)
            val dx = (vw - dw * baseScale) / 2f
            val dy = (vh - dh * baseScale) / 2f

            transformMatrix.reset()
            transformMatrix.postScale(baseScale, baseScale)
            transformMatrix.postTranslate(dx, dy)
            imageMatrix = transformMatrix
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = event.x
                    lastTouchY = event.y
                    isDragging = true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isDragging && !scaleDetector.isInProgress && event.pointerCount == 1) {
                        if (getCurrentScale() > baseScale * 1.02f) {
                            val dx = event.x - lastTouchX
                            val dy = event.y - lastTouchY
                            transformMatrix.postTranslate(dx, dy)
                            imageMatrix = transformMatrix
                        }
                        lastTouchX = event.x
                        lastTouchY = event.y
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                }
            }
            return true
        }
    }
}