package com.cse489.studymononai.ui.student.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.ActivityAiStudioBinding
import com.cse489.studymononai.databinding.BottomSheetGeminiKeyBinding
import com.cse489.studymononai.databinding.BottomSheetSelectSourceBinding
import com.cse489.studymononai.databinding.ItemAiSourcePickerBinding
import com.cse489.studymononai.model.AiSummaryItem
import com.cse489.studymononai.model.FlashcardDeck
import com.cse489.studymononai.model.FlashcardItem
import com.cse489.studymononai.model.GeneratedQuiz
import com.cse489.studymononai.model.PdfDocumentItem
import com.cse489.studymononai.model.PdfPageText
import com.cse489.studymononai.model.QuizQuestion
import com.cse489.studymononai.model.QuizResult
import com.cse489.studymononai.model.StudyNote
import com.cse489.studymononai.utils.GeminiAiService
import com.cse489.studymononai.utils.PdfTextExtractor
import com.cse489.studymononai.utils.UiUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Locale

class AiStudioActivity : AppCompatActivity() {

    private enum class StudioMode { SUMMARY, ASK, QUIZ, CARDS }

    private lateinit var binding: ActivityAiStudioBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private var activeSourceId: String = ""
    private var activeSourceTitle: String = ""
    private var activeSourceType: String = "PDF"
    private var extractedPages: List<PdfPageText> = emptyList()

    private var latestSummary: GeminiAiService.SummaryResponse? = null
    private var quizQuestions: List<QuizQuestion> = emptyList()
    private val quizSelections = mutableMapOf<Int, Int>()
    private var quizSubmitted = false

    private var flashcards: List<FlashcardItem> = emptyList()
    private var cardIndex = 0
    private var showingBack = false

    private val pickDevicePdfLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) loadFromDeviceUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAiStudioBinding.inflate(layoutInflater)
        setContentView(binding.root)

        UiUtils.applyFullSystemBarInsets(binding.rootAiStudio)
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootAiStudio) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val d = resources.displayMetrics.density
            view.updatePadding(
                left = systemBars.left,
                top = systemBars.top,
                right = systemBars.right,
                bottom = 0
            )
            binding.scrollViewStudio.updatePadding(
                bottom = systemBars.bottom + (28 * d).toInt()
            )
            insets
        }

        binding.btnBackStudio.setOnClickListener { finish() }
        binding.btnStudioApiKey.setOnClickListener { openApiKeyBottomSheet() }

        binding.btnStudioPickDevicePdf.setOnClickListener {
            pickDevicePdfLauncher.launch(arrayOf("application/pdf"))
        }
        binding.btnStudioPickLibraryDoc.setOnClickListener {
            openLibrarySourceSheet()
        }

        binding.cardToolSummary.setOnClickListener { selectMode(StudioMode.SUMMARY) }
        binding.cardToolAsk.setOnClickListener { selectMode(StudioMode.ASK) }
        binding.cardToolQuiz.setOnClickListener { selectMode(StudioMode.QUIZ) }
        binding.cardToolCards.setOnClickListener { selectMode(StudioMode.CARDS) }

        binding.btnGenerateSummaryStudio.setOnClickListener { runSummary() }
        binding.btnCopyStudioSummary.setOnClickListener { copySummary() }
        binding.btnSaveStudioSummaryNote.setOnClickListener { saveSummaryToNotes() }
        binding.btnAskDocumentStudio.setOnClickListener { runAskDocument() }
        binding.btnGenerateQuizStudio.setOnClickListener { runQuizGeneration() }
        binding.btnSubmitStudioQuiz.setOnClickListener { submitQuiz() }
        binding.btnGenerateCardsStudio.setOnClickListener { runFlashcardGeneration() }

        binding.cardStudioFlipSurface.setOnClickListener { flipCard() }
        binding.btnStudioCardFlip.setOnClickListener { flipCard() }
        binding.btnStudioCardPrev.setOnClickListener {
            if (flashcards.isNotEmpty()) {
                cardIndex = (cardIndex - 1 + flashcards.size) % flashcards.size
                showingBack = false
                renderFlashcard()
            }
        }
        binding.btnStudioCardNext.setOnClickListener {
            if (flashcards.isNotEmpty()) {
                cardIndex = (cardIndex + 1) % flashcards.size
                showingBack = false
                renderFlashcard()
            }
        }

        refreshApiKeyBadge()
        selectMode(StudioMode.SUMMARY)
        loadInitialDocument()
        loadRecentSummaries()
    }

    private fun refreshApiKeyBadge() {
        val hasKey = GeminiAiService.getApiKey(this).isNotEmpty()
        if (hasKey) {
            binding.tvStudioKeyLabel.text = "Key Active"
            binding.tvStudioKeyLabel.setTextColor(ContextCompat.getColor(this, R.color.status_success))
            binding.ivStudioKeyIcon.imageTintList =
                ContextCompat.getColorStateList(this, R.color.status_success)
            binding.tvStudioModelBadge.text = "Gemini 3.5 Flash • Connected"
        } else {
            binding.tvStudioKeyLabel.text = "Set API Key"
            binding.tvStudioKeyLabel.setTextColor(ContextCompat.getColor(this, R.color.primary_indigo))
            binding.ivStudioKeyIcon.imageTintList =
                ContextCompat.getColorStateList(this, R.color.primary_indigo)
            binding.tvStudioModelBadge.text = "Configure Gemini Key for full AI"
        }
    }

    private fun openApiKeyBottomSheet() {
        val sheet = BottomSheetDialog(this)
        val sb = BottomSheetGeminiKeyBinding.inflate(layoutInflater)
        sheet.setContentView(sb.root)

        val currentKey = GeminiAiService.getApiKey(this)
        sb.etSheetGeminiApiKey.setText(currentKey)
        sb.tvKeyStatusSubtitle.text = if (currentKey.isNotEmpty()) {
            "Status: Connected (Free Tier 1M Context)"
        } else {
            "Status: Key not set yet"
        }

        sb.btnSheetCancelKey.setOnClickListener { sheet.dismiss() }
        sb.btnSheetSaveKey.setOnClickListener {
            val entered = sb.etSheetGeminiApiKey.text?.toString().orEmpty().trim()
            GeminiAiService.saveCustomApiKey(this, entered)
            refreshApiKeyBadge()
            sheet.dismiss()
            Toast.makeText(
                this,
                if (entered.isNotEmpty()) "Gemini API Key saved!" else "Custom API Key cleared",
                Toast.LENGTH_SHORT
            ).show()
        }
        sheet.show()
    }

    private fun selectMode(mode: StudioMode) {
        binding.badgeActiveSummary.visibility = if (mode == StudioMode.SUMMARY) View.VISIBLE else View.GONE
        binding.badgeActiveAsk.visibility = if (mode == StudioMode.ASK) View.VISIBLE else View.GONE
        binding.badgeActiveQuiz.visibility = if (mode == StudioMode.QUIZ) View.VISIBLE else View.GONE
        binding.badgeActiveCards.visibility = if (mode == StudioMode.CARDS) View.VISIBLE else View.GONE

        val d = resources.displayMetrics.density
        binding.cardToolSummary.elevation = if (mode == StudioMode.SUMMARY) 6 * d else 2 * d
        binding.cardToolAsk.elevation = if (mode == StudioMode.ASK) 6 * d else 2 * d
        binding.cardToolQuiz.elevation = if (mode == StudioMode.QUIZ) 6 * d else 2 * d
        binding.cardToolCards.elevation = if (mode == StudioMode.CARDS) 6 * d else 2 * d

        binding.panelStudioSummary.visibility = if (mode == StudioMode.SUMMARY) View.VISIBLE else View.GONE
        binding.panelStudioAsk.visibility = if (mode == StudioMode.ASK) View.VISIBLE else View.GONE
        binding.panelStudioQuiz.visibility = if (mode == StudioMode.QUIZ) View.VISIBLE else View.GONE
        binding.panelStudioCards.visibility = if (mode == StudioMode.CARDS) View.VISIBLE else View.GONE
    }

    private fun loadInitialDocument() {
        val passedTitle = intent.getStringExtra("DOC_TITLE")
            ?: intent.getStringExtra("SOURCE_TITLE")
            ?: intent.getStringExtra("TITLE")
        val passedUrl = intent.getStringExtra("DOC_URL")
            ?: intent.getStringExtra("PDF_URL")
            ?: intent.getStringExtra("FILE_URL")
        val passedId = intent.getStringExtra("DOC_ID")
            ?: intent.getStringExtra("SOURCE_ID")
            ?: ""
        val passedNoteContent = intent.getStringExtra("NOTE_CONTENT")

        if (!passedTitle.isNullOrBlank() && !passedNoteContent.isNullOrBlank()) {
            activeSourceId = passedId.ifEmpty { "note_${System.currentTimeMillis()}" }
            activeSourceTitle = passedTitle
            activeSourceType = "NOTE"
            extractedPages = listOf(PdfPageText(1, passedNoteContent))
            binding.tvStudioDocTitle.text = passedTitle
            binding.tvStudioDocMeta.text = "Study Note • Ready for AI"
            return
        }

        if (!passedTitle.isNullOrBlank() && !passedUrl.isNullOrBlank()) {
            loadPdfFromUrl(passedId.ifEmpty { "pdf_intent" }, passedTitle, passedUrl)
            return
        }

        val user = auth.currentUser ?: return
        val uid = user.uid
        val myEmail = user.email.orEmpty().trim().lowercase(Locale.US)

        lifecycleScope.launch {
            try {
                val snap = db.collection("documents").get().await()
                val latestPdf = snap.documents.mapNotNull { it.toObject(PdfDocumentItem::class.java) }
                    .filter { doc ->
                        doc.uploaderUid == uid ||
                                doc.visibility == "PUBLIC" ||
                                (doc.visibility == "SHARED" && doc.allowedEmails.any {
                                    it.trim().lowercase(Locale.US) == myEmail
                                })
                    }
                    .maxByOrNull { it.createdAt }

                if (latestPdf != null) {
                    loadPdfFromUrl(latestPdf.id, latestPdf.title, latestPdf.fileUrl)
                } else {
                    binding.tvStudioDocTitle.text = "No PDF selected yet"
                    binding.tvStudioDocMeta.text = "Tap Device PDF or Switch Library above"
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun loadFromDeviceUri(uri: Uri) {
        val title = PdfTextExtractor.getFileNameFromUri(this, uri)
        activeSourceId = "device_${System.currentTimeMillis()}"
        activeSourceTitle = title
        activeSourceType = "PDF"
        extractedPages = emptyList()

        binding.tvStudioDocTitle.text = title
        binding.tvStudioDocMeta.text = "Device PDF • Indexing pages..."

        lifecycleScope.launch {
            try {
                extractedPages = PdfTextExtractor.extractPagesFromUri(this@AiStudioActivity, uri)
                binding.tvStudioDocMeta.text = "Device PDF • ${extractedPages.size} page(s) indexed for AI"
            } catch (e: Exception) {
                binding.tvStudioDocMeta.text = "Error reading PDF: ${e.localizedMessage}"
            }
        }
    }

    private fun loadPdfFromUrl(id: String, title: String, url: String) {
        activeSourceId = id
        activeSourceTitle = title
        activeSourceType = "PDF"
        extractedPages = emptyList()

        binding.tvStudioDocTitle.text = title
        binding.tvStudioDocMeta.text = "PDF • Downloading & indexing pages..."

        lifecycleScope.launch {
            try {
                extractedPages = PdfTextExtractor.extractPagesFromUrl(this@AiStudioActivity, url)
                binding.tvStudioDocMeta.text = "PDF • ${extractedPages.size} page(s) indexed for AI"
            } catch (e: Exception) {
                binding.tvStudioDocMeta.text = "PDF • Could not extract text"
            }
        }
    }

    private fun openLibrarySourceSheet() {
        val user = auth.currentUser ?: return
        val uid = user.uid
        val myEmail = user.email.orEmpty().trim().lowercase(Locale.US)

        lifecycleScope.launch {
            try {
                val pdfSnap = db.collection("documents").get().await()
                val noteSnap = db.collection("notes").whereEqualTo("userId", uid).get().await()

                data class SourceEntry(
                    val id: String,
                    val title: String,
                    val meta: String,
                    val type: String,
                    val urlOrBody: String
                )

                val allItems = mutableListOf<SourceEntry>()
                pdfSnap.documents.mapNotNull { it.toObject(PdfDocumentItem::class.java) }
                    .filter { doc ->
                        doc.uploaderUid == uid ||
                                doc.visibility == "PUBLIC" ||
                                (doc.visibility == "SHARED" && doc.allowedEmails.any {
                                    it.trim().lowercase(Locale.US) == myEmail
                                })
                    }
                    .sortedByDescending { it.createdAt }
                    .forEach {
                        allItems.add(
                            SourceEntry(
                                id = it.id,
                                title = it.title,
                                meta = it.subjectTitle.ifBlank { "Uploaded PDF" },
                                type = "PDF",
                                urlOrBody = it.fileUrl
                            )
                        )
                    }

                noteSnap.documents.mapNotNull { it.toObject(StudyNote::class.java) }
                    .sortedByDescending { it.updatedAt }
                    .forEach {
                        allItems.add(
                            SourceEntry(
                                id = it.id,
                                title = it.title,
                                meta = it.subjectTitle.ifBlank { "Study Note" },
                                type = "NOTE",
                                urlOrBody = it.content
                            )
                        )
                    }

                if (allItems.isEmpty()) {
                    Toast.makeText(this@AiStudioActivity, "No library PDFs or notes found.", Toast.LENGTH_SHORT).show()
                    return@launch
                }

                val sheet = BottomSheetDialog(this@AiStudioActivity)
                val sb = BottomSheetSelectSourceBinding.inflate(layoutInflater)
                sheet.setContentView(sb.root)

                val filtered = allItems.toMutableList()
                val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                        object : RecyclerView.ViewHolder(
                            ItemAiSourcePickerBinding.inflate(layoutInflater, parent, false).root
                        ) {}

                    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                        val b = ItemAiSourcePickerBinding.bind(holder.itemView)
                        val item = filtered[position]
                        b.tvSourceItemTitle.text = item.title
                        b.tvSourceItemMeta.text = item.meta
                        b.tvSourceTypeBadge.text = item.type
                        b.root.setOnClickListener {
                            sheet.dismiss()
                            if (item.type == "PDF") {
                                loadPdfFromUrl(item.id, item.title, item.urlOrBody)
                            } else {
                                activeSourceId = item.id
                                activeSourceTitle = item.title
                                activeSourceType = "NOTE"
                                extractedPages = listOf(PdfPageText(1, item.urlOrBody))
                                binding.tvStudioDocTitle.text = item.title
                                binding.tvStudioDocMeta.text = "Study Note • Ready for AI"
                            }
                        }
                    }

                    override fun getItemCount() = filtered.size
                }

                sb.rvSourcePicker.layoutManager = LinearLayoutManager(this@AiStudioActivity)
                sb.rvSourcePicker.adapter = adapter
                sb.tvSourceTotalCount.text = "${filtered.size} items"

                fun applyFilter() {
                    val q = sb.etSearchSource.text?.toString()?.trim().orEmpty()
                    val checked = sb.chipGroupSourceFilter.checkedChipId
                    filtered.clear()
                    filtered.addAll(allItems.filter { entry ->
                        val matchesQuery = entry.title.contains(q, ignoreCase = true)
                        val matchesType = when (checked) {
                            R.id.chipFilterPdfSources -> entry.type == "PDF"
                            R.id.chipFilterNoteSources -> entry.type == "NOTE"
                            else -> true
                        }
                        matchesQuery && matchesType
                    })
                    adapter.notifyDataSetChanged()
                    sb.tvSourceTotalCount.text = "${filtered.size} items"
                }

                sb.etSearchSource.doAfterTextChanged { applyFilter() }
                sb.chipGroupSourceFilter.setOnCheckedStateChangeListener { _, _ -> applyFilter() }
                sheet.show()
            } catch (e: Exception) {
                Toast.makeText(this@AiStudioActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun runSummary() {
        if (activeSourceTitle.isEmpty()) {
            Toast.makeText(this, "Select a PDF or Note first.", Toast.LENGTH_SHORT).show()
            return
        }
        val uid = auth.currentUser?.uid ?: return
        val pages = extractedPages.ifEmpty { listOf(PdfPageText(1, "Document: $activeSourceTitle")) }

        binding.layoutStudioLoading.visibility = View.VISIBLE
        binding.tvStudioLoadingLabel.text = "Generating executive summary..."
        binding.btnGenerateSummaryStudio.isEnabled = false

        lifecycleScope.launch {
            try {
                val res = GeminiAiService.summarizeMaterial(this@AiStudioActivity, activeSourceTitle, pages)
                latestSummary = res
                binding.cardSummaryResultStudio.visibility = View.VISIBLE
                binding.tvStudioSummaryBody.text = res.summary
                binding.tvStudioKeyPoints.text = res.keyPoints.joinToString("\n\n") { "• $it" }

                val docRef = db.collection("ai_summaries").document()
                docRef.set(
                    AiSummaryItem(
                        id = docRef.id,
                        userId = uid,
                        sourceId = activeSourceId,
                        sourceTitle = activeSourceTitle,
                        sourceType = activeSourceType,
                        summaryText = res.summary,
                        keyPoints = res.keyPoints
                    )
                ).await()
                loadRecentSummaries()
            } catch (e: Exception) {
                Toast.makeText(this@AiStudioActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            } finally {
                binding.layoutStudioLoading.visibility = View.GONE
                binding.btnGenerateSummaryStudio.isEnabled = true
            }
        }
    }

    private fun copySummary() {
        val res = latestSummary ?: return
        val text = "${res.summary}\n\nKey Takeaways:\n" + res.keyPoints.joinToString("\n") { "• $it" }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AI Summary", text))
        Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    private fun saveSummaryToNotes() {
        val res = latestSummary ?: return
        val uid = auth.currentUser?.uid ?: return
        lifecycleScope.launch {
            try {
                val docRef = db.collection("notes").document()
                val content = "${res.summary}\n\nKey Takeaways:\n" + res.keyPoints.joinToString("\n") { "• $it" }
                docRef.set(
                    StudyNote(
                        id = docRef.id,
                        userId = uid,
                        subjectTitle = "AI Study Studio",
                        title = "$activeSourceTitle — Summary",
                        content = content,
                        updatedAt = System.currentTimeMillis()
                    )
                ).await()
                Toast.makeText(this@AiStudioActivity, "Saved to Study Notes!", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@AiStudioActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadRecentSummaries() {
        val uid = auth.currentUser?.uid ?: return
        lifecycleScope.launch {
            try {
                val snap = db.collection("ai_summaries")
                    .whereEqualTo("userId", uid)
                    .get()
                    .await()
                val items = snap.documents.mapNotNull { it.toObject(AiSummaryItem::class.java) }
                    .sortedByDescending { it.createdAt }
                    .take(3)

                binding.containerRecentSummaries.removeAllViews()
                if (items.isEmpty()) {
                    binding.cardEmptySummaryHint.visibility = View.VISIBLE
                    return@launch
                }

                binding.cardEmptySummaryHint.visibility = View.GONE
                val d = resources.displayMetrics.density
                items.forEach { item ->
                    val card = LinearLayout(this@AiStudioActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setBackgroundResource(R.drawable.bg_glass_card)
                        elevation = 2 * d
                        val p = (14 * d).toInt()
                        setPadding(p, p, p, p)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = (10 * d).toInt() }
                    }

                    val tvTitle = TextView(this@AiStudioActivity).apply {
                        text = item.sourceTitle
                        setTextColor(ContextCompat.getColor(this@AiStudioActivity, R.color.text_primary))
                        textSize = 14f
                        setTypeface(null, android.graphics.Typeface.BOLD)
                    }

                    val tvPreview = TextView(this@AiStudioActivity).apply {
                        text = item.summaryText
                        maxLines = 3
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setTextColor(ContextCompat.getColor(this@AiStudioActivity, R.color.text_secondary))
                        textSize = 12f
                        setPadding(0, (4 * d).toInt(), 0, 0)
                    }

                    card.addView(tvTitle)
                    card.addView(tvPreview)
                    card.setOnClickListener {
                        latestSummary = GeminiAiService.SummaryResponse(item.summaryText, item.keyPoints)
                        binding.cardSummaryResultStudio.visibility = View.VISIBLE
                        binding.tvStudioSummaryBody.text = item.summaryText
                        binding.tvStudioKeyPoints.text = item.keyPoints.joinToString("\n\n") { "• $it" }
                    }
                    binding.containerRecentSummaries.addView(card)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun runAskDocument() {
        val question = binding.etStudioQuestion.text.toString().trim()
        if (question.isEmpty()) {
            binding.etStudioQuestion.error = "Type a question first"
            return
        }
        val pages = extractedPages.ifEmpty { listOf(PdfPageText(1, "Document: $activeSourceTitle")) }
        binding.layoutStudioLoading.visibility = View.VISIBLE
        binding.tvStudioLoadingLabel.text = "Searching document pages..."
        binding.btnAskDocumentStudio.isEnabled = false

        lifecycleScope.launch {
            try {
                val res = GeminiAiService.askStudyAssistant(
                    this@AiStudioActivity,
                    activeSourceTitle.ifEmpty { "Study Material" },
                    question,
                    pages
                )
                binding.cardAskAnswerStudio.visibility = View.VISIBLE
                binding.tvAskCitationsBadge.text = if (res.citedPages.isNotEmpty()) {
                    "CITED: Page ${res.citedPages.joinToString(", ")}"
                } else {
                    "GROUNDED ANSWER"
                }
                binding.tvAskAnswerBody.text = res.answer
            } catch (e: Exception) {
                Toast.makeText(this@AiStudioActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            } finally {
                binding.layoutStudioLoading.visibility = View.GONE
                binding.btnAskDocumentStudio.isEnabled = true
            }
        }
    }

    private fun runQuizGeneration() {
        val uid = auth.currentUser?.uid ?: return
        val pages = extractedPages.ifEmpty { listOf(PdfPageText(1, "Document: $activeSourceTitle")) }
        binding.layoutStudioLoading.visibility = View.VISIBLE
        binding.tvStudioLoadingLabel.text = "Building 5 practice questions..."
        binding.btnGenerateQuizStudio.isEnabled = false

        lifecycleScope.launch {
            try {
                val list = GeminiAiService.generateQuiz(
                    this@AiStudioActivity,
                    activeSourceTitle.ifEmpty { "Study Material" },
                    pages,
                    5
                )
                quizQuestions = list
                quizSelections.clear()
                quizSubmitted = false
                binding.cardStudioQuizScore.visibility = View.GONE
                binding.btnSubmitStudioQuiz.visibility = View.VISIBLE
                renderQuizQuestions()

                val docRef = db.collection("generated_quizzes").document()
                docRef.set(
                    GeneratedQuiz(
                        id = docRef.id,
                        userId = uid,
                        sourceId = activeSourceId,
                        sourceTitle = activeSourceTitle,
                        quizTitle = "$activeSourceTitle Quiz",
                        questions = list
                    )
                ).await()
            } catch (e: Exception) {
                Toast.makeText(this@AiStudioActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            } finally {
                binding.layoutStudioLoading.visibility = View.GONE
                binding.btnGenerateQuizStudio.isEnabled = true
            }
        }
    }

    private fun renderQuizQuestions() {
        binding.containerStudioQuizQuestions.removeAllViews()
        val d = resources.displayMetrics.density

        quizQuestions.forEachIndexed { idx, q ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_glass_card)
                elevation = 2 * d
                val p = (14 * d).toInt()
                setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * d).toInt() }
            }

            val tvQ = TextView(this).apply {
                text = "Q${idx + 1}. ${q.question}"
                setTextColor(ContextCompat.getColor(this@AiStudioActivity, R.color.text_primary))
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            card.addView(tvQ)

            val rg = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
            q.options.forEachIndexed { optIdx, opt ->
                val rb = RadioButton(this).apply {
                    id = View.generateViewId()
                    text = opt
                    textSize = 13f
                    isEnabled = !quizSubmitted
                    isChecked = quizSelections[idx] == optIdx
                    if (quizSubmitted) {
                        when {
                            optIdx == q.correctIndex -> {
                                setTextColor(ContextCompat.getColor(this@AiStudioActivity, R.color.status_success))
                                setTypeface(null, android.graphics.Typeface.BOLD)
                            }
                            quizSelections[idx] == optIdx -> {
                                setTextColor(ContextCompat.getColor(this@AiStudioActivity, R.color.status_danger))
                            }
                        }
                    }
                }
                rb.setOnClickListener { if (!quizSubmitted) quizSelections[idx] = optIdx }
                rg.addView(rb)
            }
            card.addView(rg)
            binding.containerStudioQuizQuestions.addView(card)
        }
    }

    private fun submitQuiz() {
        if (quizQuestions.isEmpty()) return
        if (quizSelections.size < quizQuestions.size) {
            Toast.makeText(this, "Answer all ${quizQuestions.size} questions first.", Toast.LENGTH_SHORT).show()
            return
        }
        quizSubmitted = true
        binding.btnSubmitStudioQuiz.visibility = View.GONE
        var score = 0
        quizQuestions.forEachIndexed { idx, q -> if (quizSelections[idx] == q.correctIndex) score++ }
        val pct = (score * 100) / quizQuestions.size
        binding.cardStudioQuizScore.visibility = View.VISIBLE
        binding.tvStudioQuizScoreText.text = "Score: $score / ${quizQuestions.size} ($pct%)"
        renderQuizQuestions()

        val user = auth.currentUser ?: return
        lifecycleScope.launch {
            try {
                val docRef = db.collection("quiz_results").document()
                docRef.set(
                    QuizResult(
                        id = docRef.id,
                        userId = user.uid,
                        studentName = user.displayName ?: "Student",
                        studentEmail = user.email.orEmpty(),
                        quizTitle = "$activeSourceTitle Quiz",
                        score = score,
                        totalQuestions = quizQuestions.size
                    )
                ).await()
            } catch (_: Exception) {
            }
        }
    }

    private fun runFlashcardGeneration() {
        val uid = auth.currentUser?.uid ?: return
        val pages = extractedPages.ifEmpty { listOf(PdfPageText(1, "Document: $activeSourceTitle")) }
        binding.layoutStudioLoading.visibility = View.VISIBLE
        binding.tvStudioLoadingLabel.text = "Creating active-recall flashcards..."
        binding.btnGenerateCardsStudio.isEnabled = false

        lifecycleScope.launch {
            try {
                val list = GeminiAiService.generateFlashcards(
                    this@AiStudioActivity,
                    activeSourceTitle.ifEmpty { "Study Material" },
                    pages,
                    6
                )
                flashcards = list
                cardIndex = 0
                showingBack = false
                binding.layoutStudioDeck.visibility = View.VISIBLE
                renderFlashcard()

                val docRef = db.collection("flashcard_decks").document()
                docRef.set(
                    FlashcardDeck(
                        id = docRef.id,
                        userId = uid,
                        sourceId = activeSourceId,
                        sourceTitle = activeSourceTitle,
                        deckTitle = "$activeSourceTitle Deck",
                        cards = list
                    )
                ).await()
            } catch (e: Exception) {
                Toast.makeText(this@AiStudioActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            } finally {
                binding.layoutStudioLoading.visibility = View.GONE
                binding.btnGenerateCardsStudio.isEnabled = true
            }
        }
    }

    private fun flipCard() {
        if (flashcards.isEmpty()) return
        val surface = binding.cardStudioFlipSurface
        surface.animate().rotationY(90f).setDuration(130).withEndAction {
            showingBack = !showingBack
            renderFlashcard()
            surface.rotationY = -90f
            surface.animate().rotationY(0f).setDuration(130).start()
        }.start()
    }

    private fun renderFlashcard() {
        if (flashcards.isEmpty()) return
        val c = flashcards[cardIndex]
        binding.tvStudioDeckCounter.text = "Card ${cardIndex + 1} of ${flashcards.size} • Tap card to flip"
        if (showingBack) {
            binding.tvStudioCardSide.text = "ANSWER • ${c.pageReference}"
            binding.tvStudioCardSide.setTextColor(ContextCompat.getColor(this, R.color.tile_emerald_fg))
            binding.tvStudioCardSide.backgroundTintList =
                ContextCompat.getColorStateList(this, R.color.tile_emerald_bg)
            binding.tvStudioCardText.text = c.back
        } else {
            binding.tvStudioCardSide.text = "QUESTION • ${c.pageReference}"
            binding.tvStudioCardSide.setTextColor(ContextCompat.getColor(this, R.color.tile_purple_fg))
            binding.tvStudioCardSide.backgroundTintList =
                ContextCompat.getColorStateList(this, R.color.tile_purple_bg)
            binding.tvStudioCardText.text = c.front
        }
    }
}