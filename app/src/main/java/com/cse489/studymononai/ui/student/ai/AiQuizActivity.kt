package com.cse489.studymononai.ui.student.ai

import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.ActivityAiQuizBinding
import com.cse489.studymononai.databinding.BottomSheetSelectSourceBinding
import com.cse489.studymononai.databinding.ItemAiSourcePickerBinding
import com.cse489.studymononai.model.GeneratedQuiz
import com.cse489.studymononai.model.PdfDocumentItem
import com.cse489.studymononai.model.PdfPageText
import com.cse489.studymononai.model.QuizQuestion
import com.cse489.studymononai.model.QuizResult
import com.cse489.studymononai.utils.GeminiAiService
import com.cse489.studymononai.utils.PdfTextExtractor
import com.cse489.studymononai.utils.UiUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Locale

class AiQuizActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAiQuizBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private var activeTitle: String = ""
    private var activeSourceId: String = "local_device"
    private var extractedPages: List<PdfPageText> = emptyList()

    private var questions: List<QuizQuestion> = emptyList()
    private val selectedAnswers = mutableMapOf<Int, Int>()
    private var submitted = false

    private val pickDevicePdfLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) loadFromDeviceUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAiQuizBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiUtils.applyFullSystemBarInsets(binding.rootAiQuiz)

        binding.btnBackQuiz.setOnClickListener { finish() }

        binding.cardPickDevicePdfQuiz.setOnClickListener {
            pickDevicePdfLauncher.launch(arrayOf("application/pdf"))
        }

        binding.cardPickUploadedPdfQuiz.setOnClickListener {
            openUploadedPdfSheet()
        }

        binding.btnGeneratePdfQuiz.setOnClickListener {
            generateQuiz()
        }

        binding.btnSubmitPdfQuiz.setOnClickListener {
            submitQuiz()
        }
    }

    private fun loadFromDeviceUri(uri: Uri) {
        val title = PdfTextExtractor.getFileNameFromUri(this, uri)
        activeTitle = title
        activeSourceId = "device_${System.currentTimeMillis()}"
        extractedPages = emptyList()

        binding.cardSelectedPdfQuiz.visibility = View.VISIBLE
        binding.tvQuizPdfTitle.text = title
        binding.tvQuizPdfMeta.text = "Reading pages from device..."
        binding.tvQuizSourceBadge.text = "DEVICE"
        binding.tvQuizSourceBadge.setTextColor(ContextCompat.getColor(this, R.color.tile_emerald_fg))
        binding.tvQuizSourceBadge.backgroundTintList =
            ContextCompat.getColorStateList(this, R.color.tile_emerald_bg)

        lifecycleScope.launch {
            try {
                extractedPages = PdfTextExtractor.extractPagesFromUri(this@AiQuizActivity, uri)
                binding.tvQuizPdfMeta.text = "${extractedPages.size} page(s) indexed for quiz"
            } catch (e: Exception) {
                binding.tvQuizPdfMeta.text = "Error reading PDF: ${e.localizedMessage}"
            }
        }
    }

    private fun openUploadedPdfSheet() {
        val user = auth.currentUser ?: return
        val uid = user.uid
        val myEmail = user.email.orEmpty().trim().lowercase(Locale.US)

        lifecycleScope.launch {
            try {
                val snap = db.collection("documents").get().await()
                val pdfs = snap.documents.mapNotNull { it.toObject(PdfDocumentItem::class.java) }
                    .filter { doc ->
                        doc.uploaderUid == uid ||
                                doc.visibility == "PUBLIC" ||
                                (doc.visibility == "SHARED" && doc.allowedEmails.any {
                                    it.trim().lowercase(Locale.US) == myEmail
                                })
                    }
                    .sortedByDescending { it.createdAt }

                if (pdfs.isEmpty()) {
                    Toast.makeText(this@AiQuizActivity, "No uploaded PDFs found.", Toast.LENGTH_SHORT).show()
                    return@launch
                }

                val sheet = BottomSheetDialog(this@AiQuizActivity)
                val sb = BottomSheetSelectSourceBinding.inflate(layoutInflater)
                sheet.setContentView(sb.root)
                sb.chipGroupSourceFilter.visibility = View.GONE

                val filtered = pdfs.toMutableList()
                val adapter = object : androidx.recyclerview.widget.RecyclerView.Adapter<androidx.recyclerview.widget.RecyclerView.ViewHolder>() {
                    override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int) =
                        object : androidx.recyclerview.widget.RecyclerView.ViewHolder(
                            ItemAiSourcePickerBinding.inflate(layoutInflater, parent, false).root
                        ) {}

                    override fun onBindViewHolder(holder: androidx.recyclerview.widget.RecyclerView.ViewHolder, pos: Int) {
                        val b = ItemAiSourcePickerBinding.bind(holder.itemView)
                        val pdf = filtered[pos]
                        b.tvSourceItemTitle.text = pdf.title
                        b.tvSourceItemMeta.text = pdf.subjectTitle.ifBlank { "Uploaded PDF" }
                        b.tvSourceTypeBadge.text = "PDF"
                        b.root.setOnClickListener {
                            sheet.dismiss()
                            loadFromUploadedPdf(pdf)
                        }
                    }

                    override fun getItemCount() = filtered.size
                }

                sb.rvSourcePicker.layoutManager = LinearLayoutManager(this@AiQuizActivity)
                sb.rvSourcePicker.adapter = adapter
                sb.tvSourceTotalCount.text = "${filtered.size} PDFs"

                sb.etSearchSource.doAfterTextChanged { q ->
                    val query = q?.toString()?.trim().orEmpty()
                    filtered.clear()
                    filtered.addAll(pdfs.filter { it.title.contains(query, ignoreCase = true) })
                    adapter.notifyDataSetChanged()
                    sb.tvSourceTotalCount.text = "${filtered.size} PDFs"
                }

                sheet.show()
            } catch (e: Exception) {
                Toast.makeText(this@AiQuizActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadFromUploadedPdf(pdf: PdfDocumentItem) {
        activeTitle = pdf.title
        activeSourceId = pdf.id
        extractedPages = emptyList()

        binding.cardSelectedPdfQuiz.visibility = View.VISIBLE
        binding.tvQuizPdfTitle.text = pdf.title
        binding.tvQuizPdfMeta.text = "Downloading & indexing pages..."
        binding.tvQuizSourceBadge.text = "LIBRARY"
        binding.tvQuizSourceBadge.setTextColor(ContextCompat.getColor(this, R.color.tile_indigo_fg))
        binding.tvQuizSourceBadge.backgroundTintList =
            ContextCompat.getColorStateList(this, R.color.tile_indigo_bg)

        lifecycleScope.launch {
            try {
                extractedPages = PdfTextExtractor.extractPagesFromUrl(this@AiQuizActivity, pdf.fileUrl)
                binding.tvQuizPdfMeta.text = "${extractedPages.size} page(s) indexed for quiz"
            } catch (e: Exception) {
                binding.tvQuizPdfMeta.text = "Error loading PDF: ${e.localizedMessage}"
            }
        }
    }

    private fun generateQuiz() {
        if (activeTitle.isEmpty()) {
            Toast.makeText(this, "Pick a device PDF or uploaded PDF first.", Toast.LENGTH_SHORT).show()
            return
        }
        val pages = extractedPages.ifEmpty { listOf(PdfPageText(1, "Document: $activeTitle")) }
        val uid = auth.currentUser?.uid ?: return

        val qCount = when (binding.chipGroupQuizCount.checkedChipId) {
            R.id.chipQuiz8 -> 8
            R.id.chipQuiz10 -> 10
            else -> 5
        }

        binding.layoutQuizLoading.visibility = View.VISIBLE
        binding.btnGeneratePdfQuiz.isEnabled = false

        lifecycleScope.launch {
            try {
                val list = GeminiAiService.generateQuiz(this@AiQuizActivity, activeTitle, pages, qCount)
                questions = list
                selectedAnswers.clear()
                submitted = false

                binding.cardQuizScoreResult.visibility = View.GONE
                binding.btnSubmitPdfQuiz.visibility = View.VISIBLE
                renderQuestions()

                val docRef = db.collection("generated_quizzes").document()
                docRef.set(
                    GeneratedQuiz(
                        id = docRef.id,
                        userId = uid,
                        sourceId = activeSourceId,
                        sourceTitle = activeTitle,
                        quizTitle = "$activeTitle Quiz",
                        questions = list
                    )
                ).await()
            } catch (e: Exception) {
                Toast.makeText(this@AiQuizActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            } finally {
                binding.layoutQuizLoading.visibility = View.GONE
                binding.btnGeneratePdfQuiz.isEnabled = true
            }
        }
    }

    private fun renderQuestions() {
        binding.containerPdfQuizQuestions.removeAllViews()
        val d = resources.displayMetrics.density

        questions.forEachIndexed { idx, q ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_glass_card)
                elevation = 2 * d
                val p = (16 * d).toInt()
                setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (12 * d).toInt() }
            }

            val tvQuestion = TextView(this).apply {
                text = "Q${idx + 1}. ${q.question}"
                setTextColor(ContextCompat.getColor(this@AiQuizActivity, R.color.text_primary))
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            card.addView(tvQuestion)

            val rg = RadioGroup(this).apply {
                orientation = RadioGroup.VERTICAL
                setPadding(0, (8 * d).toInt(), 0, 0)
            }

            q.options.forEachIndexed { optIdx, optText ->
                val rb = RadioButton(this).apply {
                    id = View.generateViewId()
                    text = optText
                    textSize = 14f
                    setTextColor(ContextCompat.getColor(this@AiQuizActivity, R.color.text_primary))
                    isEnabled = !submitted
                    isChecked = selectedAnswers[idx] == optIdx

                    if (submitted) {
                        when {
                            optIdx == q.correctIndex -> {
                                setTextColor(ContextCompat.getColor(this@AiQuizActivity, R.color.status_success))
                                setTypeface(null, android.graphics.Typeface.BOLD)
                            }
                            selectedAnswers[idx] == optIdx -> {
                                setTextColor(ContextCompat.getColor(this@AiQuizActivity, R.color.status_danger))
                            }
                        }
                    }
                }
                rb.setOnClickListener {
                    if (!submitted) selectedAnswers[idx] = optIdx
                }
                rg.addView(rb)
            }
            card.addView(rg)

            if (submitted) {
                val ok = selectedAnswers[idx] == q.correctIndex
                val tvExp = TextView(this).apply {
                    text = "${if (ok) "Correct" else "Incorrect"} (${q.pageReference}): ${q.explanation}"
                    textSize = 13f
                    setPadding(0, (8 * d).toInt(), 0, 0)
                    setTextColor(
                        ContextCompat.getColor(
                            this@AiQuizActivity,
                            if (ok) R.color.status_success else R.color.status_danger
                        )
                    )
                }
                card.addView(tvExp)
            }

            binding.containerPdfQuizQuestions.addView(card)
        }
    }

    private fun submitQuiz() {
        if (questions.isEmpty()) return
        if (selectedAnswers.size < questions.size) {
            Toast.makeText(this, "Answer all ${questions.size} questions first.", Toast.LENGTH_SHORT).show()
            return
        }

        submitted = true
        binding.btnSubmitPdfQuiz.visibility = View.GONE

        var score = 0
        questions.forEachIndexed { idx, q ->
            if (selectedAnswers[idx] == q.correctIndex) score++
        }
        val total = questions.size
        val pct = (score * 100) / total

        binding.cardQuizScoreResult.visibility = View.VISIBLE
        binding.tvQuizResultHeadline.text = "Score: $score / $total ($pct%)"
        renderQuestions()

        val user = auth.currentUser ?: return
        lifecycleScope.launch {
            try {
                val docRef = db.collection("quiz_results").document()
                docRef.set(
                    QuizResult(
                        id = docRef.id,
                        userId = user.uid,
                        studentName = user.displayName ?: user.email?.substringBefore("@") ?: "Student",
                        studentEmail = user.email.orEmpty(),
                        quizTitle = "$activeTitle Quiz",
                        score = score,
                        totalQuestions = total
                    )
                ).await()
            } catch (_: Exception) {
            }
        }
    }
}