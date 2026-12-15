package com.cse489.studymononai.ui.student.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.ActivityPdfSummarizeBinding
import com.cse489.studymononai.databinding.BottomSheetSelectSourceBinding
import com.cse489.studymononai.databinding.ItemAiSourcePickerBinding
import com.cse489.studymononai.model.AiSummaryItem
import com.cse489.studymononai.model.PdfDocumentItem
import com.cse489.studymononai.model.PdfPageText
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

class PdfSummarizeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPdfSummarizeBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private var activeTitle: String = ""
    private var activeSourceId: String = "local_device"
    private var extractedPages: List<PdfPageText> = emptyList()
    private var latestSummary: GeminiAiService.SummaryResponse? = null

    private val pickDevicePdfLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            loadFromDeviceUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPdfSummarizeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiUtils.applyFullSystemBarInsets(binding.rootPdfSummarize)

        binding.btnBackSummarize.setOnClickListener { finish() }

        binding.cardPickDevicePdfSummary.setOnClickListener {
            pickDevicePdfLauncher.launch(arrayOf("application/pdf"))
        }

        binding.cardPickUploadedPdfSummary.setOnClickListener {
            openUploadedPdfSheet()
        }

        binding.btnGeneratePdfSummary.setOnClickListener {
            runSummarizer()
        }

        binding.btnCopySummaryText.setOnClickListener {
            val res = latestSummary ?: return@setOnClickListener
            val text = "${res.summary}\n\nKey Takeaways:\n" + res.keyPoints.joinToString("\n") { "• $it" }
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("PDF Summary", text))
            Toast.makeText(this, "Summary copied!", Toast.LENGTH_SHORT).show()
        }

        binding.btnSaveSummaryAsNote.setOnClickListener {
            val res = latestSummary ?: return@setOnClickListener
            val uid = auth.currentUser?.uid ?: return@setOnClickListener
            lifecycleScope.launch {
                try {
                    val docRef = db.collection("notes").document()
                    val body = "${res.summary}\n\nKey Takeaways:\n" + res.keyPoints.joinToString("\n") { "• $it" }
                    docRef.set(
                        StudyNote(
                            id = docRef.id,
                            userId = uid,
                            subjectTitle = "PDF Summary",
                            title = "$activeTitle — Summary",
                            content = body,
                            updatedAt = System.currentTimeMillis()
                        )
                    ).await()
                    Toast.makeText(this@PdfSummarizeActivity, "Saved to Study Notes!", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this@PdfSummarizeActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun loadFromDeviceUri(uri: Uri) {
        val title = PdfTextExtractor.getFileNameFromUri(this, uri)
        activeTitle = title
        activeSourceId = "device_${System.currentTimeMillis()}"
        extractedPages = emptyList()

        binding.cardSelectedPdfSummary.visibility = View.VISIBLE
        binding.tvSummaryPdfTitle.text = title
        binding.tvSummaryPdfMeta.text = "Reading pages from device..."
        binding.tvSummarySourceOriginBadge.text = "DEVICE"
        binding.tvSummarySourceOriginBadge.setTextColor(ContextCompat.getColor(this, R.color.tile_amber_fg))
        binding.tvSummarySourceOriginBadge.backgroundTintList =
            ContextCompat.getColorStateList(this, R.color.tile_amber_bg)

        lifecycleScope.launch {
            try {
                extractedPages = PdfTextExtractor.extractPagesFromUri(this@PdfSummarizeActivity, uri)
                binding.tvSummaryPdfMeta.text = "${extractedPages.size} page(s) ready to summarize"
            } catch (e: Exception) {
                binding.tvSummaryPdfMeta.text = "Could not read PDF: ${e.localizedMessage}"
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
                    Toast.makeText(this@PdfSummarizeActivity, "No uploaded PDFs found in your library.", Toast.LENGTH_SHORT).show()
                    return@launch
                }

                val sheet = BottomSheetDialog(this@PdfSummarizeActivity)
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

                sb.rvSourcePicker.layoutManager = LinearLayoutManager(this@PdfSummarizeActivity)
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
                Toast.makeText(this@PdfSummarizeActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadFromUploadedPdf(pdf: PdfDocumentItem) {
        activeTitle = pdf.title
        activeSourceId = pdf.id
        extractedPages = emptyList()

        binding.cardSelectedPdfSummary.visibility = View.VISIBLE
        binding.tvSummaryPdfTitle.text = pdf.title
        binding.tvSummaryPdfMeta.text = "Downloading & indexing pages..."
        binding.tvSummarySourceOriginBadge.text = "LIBRARY"
        binding.tvSummarySourceOriginBadge.setTextColor(ContextCompat.getColor(this, R.color.tile_indigo_fg))
        binding.tvSummarySourceOriginBadge.backgroundTintList =
            ContextCompat.getColorStateList(this, R.color.tile_indigo_bg)

        lifecycleScope.launch {
            try {
                extractedPages = PdfTextExtractor.extractPagesFromUrl(this@PdfSummarizeActivity, pdf.fileUrl)
                binding.tvSummaryPdfMeta.text = "${extractedPages.size} page(s) ready to summarize"
            } catch (e: Exception) {
                binding.tvSummaryPdfMeta.text = "Could not load PDF: ${e.localizedMessage}"
            }
        }
    }

    private fun runSummarizer() {
        if (activeTitle.isEmpty()) {
            Toast.makeText(this, "Pick a PDF from your device or uploaded library first.", Toast.LENGTH_SHORT).show()
            return
        }
        val pages = extractedPages.ifEmpty { listOf(PdfPageText(1, "Document: $activeTitle")) }
        val uid = auth.currentUser?.uid ?: return

        binding.layoutSummarizeLoading.visibility = View.VISIBLE
        binding.btnGeneratePdfSummary.isEnabled = false

        lifecycleScope.launch {
            try {
                val res = GeminiAiService.summarizeMaterial(this@PdfSummarizeActivity, activeTitle, pages)
                latestSummary = res
                binding.cardSummaryOutput.visibility = View.VISIBLE
                binding.tvPdfSummaryParagraph.text = res.summary
                binding.tvPdfSummaryBullets.text = res.keyPoints.joinToString("\n\n") { "• $it" }

                val docRef = db.collection("ai_summaries").document()
                docRef.set(
                    AiSummaryItem(
                        id = docRef.id,
                        userId = uid,
                        sourceId = activeSourceId,
                        sourceTitle = activeTitle,
                        sourceType = "PDF",
                        summaryText = res.summary,
                        keyPoints = res.keyPoints
                    )
                ).await()
            } catch (e: Exception) {
                Toast.makeText(this@PdfSummarizeActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            } finally {
                binding.layoutSummarizeLoading.visibility = View.GONE
                binding.btnGeneratePdfSummary.isEnabled = true
            }
        }
    }
}