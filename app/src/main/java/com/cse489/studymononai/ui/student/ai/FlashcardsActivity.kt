package com.cse489.studymononai.ui.student.ai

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
import com.cse489.studymononai.databinding.ActivityFlashcardsBinding
import com.cse489.studymononai.databinding.BottomSheetSelectSourceBinding
import com.cse489.studymononai.databinding.ItemAiSourcePickerBinding
import com.cse489.studymononai.model.FlashcardDeck
import com.cse489.studymononai.model.FlashcardItem
import com.cse489.studymononai.model.PdfDocumentItem
import com.cse489.studymononai.model.PdfPageText
import com.cse489.studymononai.utils.GeminiAiService
import com.cse489.studymononai.utils.PdfTextExtractor
import com.cse489.studymononai.utils.UiUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Locale

class FlashcardsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFlashcardsBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private var activeTitle: String = ""
    private var activeSourceId: String = "local_device"
    private var extractedPages: List<PdfPageText> = emptyList()

    private var cards: List<FlashcardItem> = emptyList()
    private var currentIndex = 0
    private var showingBack = false

    private val pickDevicePdfLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) loadFromDeviceUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFlashcardsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiUtils.applyFullSystemBarInsets(binding.rootFlashcards)

        binding.btnBackCards.setOnClickListener { finish() }

        binding.cardPickDevicePdfCards.setOnClickListener {
            pickDevicePdfLauncher.launch(arrayOf("application/pdf"))
        }

        binding.cardPickUploadedPdfCards.setOnClickListener {
            openUploadedPdfSheet()
        }

        binding.btnGeneratePdfCards.setOnClickListener {
            generateDeck()
        }

        binding.cardGlassFlipSurface.setOnClickListener { flipWithAnimation() }
        binding.btnCardFlipAction.setOnClickListener { flipWithAnimation() }

        binding.btnCardPrev.setOnClickListener {
            if (cards.isNotEmpty()) {
                currentIndex = (currentIndex - 1 + cards.size) % cards.size
                showingBack = false
                renderCard()
            }
        }

        binding.btnCardNext.setOnClickListener {
            if (cards.isNotEmpty()) {
                currentIndex = (currentIndex + 1) % cards.size
                showingBack = false
                renderCard()
            }
        }
    }

    private fun loadFromDeviceUri(uri: Uri) {
        val title = PdfTextExtractor.getFileNameFromUri(this, uri)
        activeTitle = title
        activeSourceId = "device_${System.currentTimeMillis()}"
        extractedPages = emptyList()

        binding.cardSelectedPdfCards.visibility = View.VISIBLE
        binding.tvCardsPdfTitle.text = title
        binding.tvCardsPdfMeta.text = "Reading pages from device..."
        binding.tvCardsSourceBadge.text = "DEVICE"
        binding.tvCardsSourceBadge.setTextColor(ContextCompat.getColor(this, R.color.tile_purple_fg))
        binding.tvCardsSourceBadge.backgroundTintList =
            ContextCompat.getColorStateList(this, R.color.tile_purple_bg)

        lifecycleScope.launch {
            try {
                extractedPages = PdfTextExtractor.extractPagesFromUri(this@FlashcardsActivity, uri)
                binding.tvCardsPdfMeta.text = "${extractedPages.size} page(s) ready for flashcards"
            } catch (e: Exception) {
                binding.tvCardsPdfMeta.text = "Error reading PDF: ${e.localizedMessage}"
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
                    Toast.makeText(this@FlashcardsActivity, "No uploaded PDFs found.", Toast.LENGTH_SHORT).show()
                    return@launch
                }

                val sheet = BottomSheetDialog(this@FlashcardsActivity)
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

                sb.rvSourcePicker.layoutManager = LinearLayoutManager(this@FlashcardsActivity)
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
                Toast.makeText(this@FlashcardsActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadFromUploadedPdf(pdf: PdfDocumentItem) {
        activeTitle = pdf.title
        activeSourceId = pdf.id
        extractedPages = emptyList()

        binding.cardSelectedPdfCards.visibility = View.VISIBLE
        binding.tvCardsPdfTitle.text = pdf.title
        binding.tvCardsPdfMeta.text = "Downloading & indexing pages..."
        binding.tvCardsSourceBadge.text = "LIBRARY"
        binding.tvCardsSourceBadge.setTextColor(ContextCompat.getColor(this, R.color.tile_indigo_fg))
        binding.tvCardsSourceBadge.backgroundTintList =
            ContextCompat.getColorStateList(this, R.color.tile_indigo_bg)

        lifecycleScope.launch {
            try {
                extractedPages = PdfTextExtractor.extractPagesFromUrl(this@FlashcardsActivity, pdf.fileUrl)
                binding.tvCardsPdfMeta.text = "${extractedPages.size} page(s) ready for flashcards"
            } catch (e: Exception) {
                binding.tvCardsPdfMeta.text = "Error loading PDF: ${e.localizedMessage}"
            }
        }
    }

    private fun generateDeck() {
        if (activeTitle.isEmpty()) {
            Toast.makeText(this, "Pick a device PDF or uploaded PDF first.", Toast.LENGTH_SHORT).show()
            return
        }
        val pages = extractedPages.ifEmpty { listOf(PdfPageText(1, "Document: $activeTitle")) }
        val uid = auth.currentUser?.uid ?: return

        binding.layoutCardsLoading.visibility = View.VISIBLE
        binding.btnGeneratePdfCards.isEnabled = false

        lifecycleScope.launch {
            try {
                val list = GeminiAiService.generateFlashcards(this@FlashcardsActivity, activeTitle, pages, 8)
                cards = list
                currentIndex = 0
                showingBack = false

                binding.layoutInteractiveDeck.visibility = View.VISIBLE
                renderCard()

                val docRef = db.collection("flashcard_decks").document()
                docRef.set(
                    FlashcardDeck(
                        id = docRef.id,
                        userId = uid,
                        sourceId = activeSourceId,
                        sourceTitle = activeTitle,
                        deckTitle = "$activeTitle Flashcards",
                        cards = list
                    )
                ).await()
            } catch (e: Exception) {
                Toast.makeText(this@FlashcardsActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            } finally {
                binding.layoutCardsLoading.visibility = View.GONE
                binding.btnGeneratePdfCards.isEnabled = true
            }
        }
    }

    private fun flipWithAnimation() {
        if (cards.isEmpty()) return
        val cardView = binding.cardGlassFlipSurface
        cardView.animate()
            .rotationY(90f)
            .setDuration(140)
            .withEndAction {
                showingBack = !showingBack
                renderCard()
                cardView.rotationY = -90f
                cardView.animate()
                    .rotationY(0f)
                    .setDuration(140)
                    .start()
            }
            .start()
    }

    private fun renderCard() {
        if (cards.isEmpty()) return
        val card = cards[currentIndex]
        binding.tvCardDeckCounter.text = "Card ${currentIndex + 1} of ${cards.size} • Tap card to flip"

        if (showingBack) {
            binding.tvCardSidePill.text = "ANSWER • ${card.pageReference}"
            binding.tvCardSidePill.setTextColor(ContextCompat.getColor(this, R.color.tile_emerald_fg))
            binding.tvCardSidePill.backgroundTintList =
                ContextCompat.getColorStateList(this, R.color.tile_emerald_bg)
            binding.tvCardFaceContent.text = card.back
        } else {
            binding.tvCardSidePill.text = "QUESTION • ${card.pageReference}"
            binding.tvCardSidePill.setTextColor(ContextCompat.getColor(this, R.color.tile_purple_fg))
            binding.tvCardSidePill.backgroundTintList =
                ContextCompat.getColorStateList(this, R.color.tile_purple_bg)
            binding.tvCardFaceContent.text = card.front
        }
    }
}