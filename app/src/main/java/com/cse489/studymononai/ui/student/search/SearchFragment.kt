package com.cse489.studymononai.ui.student.search

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cse489.studymononai.databinding.FragmentSearchBinding
import com.cse489.studymononai.databinding.ItemTopicOrNoteBinding
import com.cse489.studymononai.model.AiSummaryItem
import com.cse489.studymononai.model.FlashcardDeck
import com.cse489.studymononai.model.GeneratedQuiz
import com.cse489.studymononai.model.PdfDocumentItem
import com.cse489.studymononai.model.StudyNote
import com.cse489.studymononai.model.SubjectItem
import com.cse489.studymononai.ui.student.ai.AiStudioActivity
import com.cse489.studymononai.ui.student.notes.NoteEditorActivity
import com.cse489.studymononai.ui.student.subjects.SubjectDetailActivity
import com.cse489.studymononai.utils.SecurityUtils
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Locale

data class SearchHistoryRecord(
    val id: String,
    val type: String, // "NOTE", "PDF", "SUBJECT", "SUMMARY", "QUIZ", "FLASHCARD"
    val title: String,
    val subtitle: String,
    val timestamp: Long,
    val targetUrl: String = "",
    val subjectId: String = "",
    val subjectTitle: String = "",
    val extraBody: String = ""
)

class SearchFragment : Fragment() {

    private var _binding: FragmentSearchBinding? = null
    private val binding get() = _binding!!

    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private val allRecords = mutableListOf<SearchHistoryRecord>()
    private val filteredRecords = mutableListOf<SearchHistoryRecord>()
    private lateinit var adapter: SearchAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSearchBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        adapter = SearchAdapter(filteredRecords) { record ->
            when (record.type) {
                "PDF" -> {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(record.targetUrl)))
                    } catch (_: Exception) {
                        Toast.makeText(requireContext(), "No PDF viewer installed", Toast.LENGTH_SHORT).show()
                    }
                }
                "NOTE" -> {
                    startActivity(Intent(requireContext(), NoteEditorActivity::class.java).apply {
                        putExtra("NOTE_ID", record.id)
                        putExtra("SUBJECT_ID", record.subjectId)
                        putExtra("SUBJECT_TITLE", record.subjectTitle)
                    })
                }
                "SUBJECT" -> {
                    startActivity(Intent(requireContext(), SubjectDetailActivity::class.java).apply {
                        putExtra("SUBJECT_ID", record.id)
                        putExtra("SUBJECT_TITLE", record.title)
                    })
                }
                "SUMMARY" -> {
                    AlertDialog.Builder(requireContext())
                        .setTitle("AI Summary: ${record.title}")
                        .setMessage(record.extraBody)
                        .setPositiveButton("Close", null)
                        .show()
                }
                "QUIZ" -> {
                    startActivity(Intent(requireContext(), AiStudioActivity::class.java).apply {
                        putExtra("SOURCE_ID", record.subjectId)
                        putExtra("INITIAL_MODE", "QUIZ")
                    })
                }
                "FLASHCARD" -> {
                    startActivity(Intent(requireContext(), AiStudioActivity::class.java).apply {
                        putExtra("SOURCE_ID", record.subjectId)
                        putExtra("INITIAL_MODE", "FLASHCARDS")
                    })
                }
            }
        }

        binding.rvSearchResults.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSearchResults.adapter = adapter

        binding.etSearchQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterRecords(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    override fun onResume() {
        super.onResume()
        loadAllHistory()
    }

    private fun loadAllHistory() {
        val user = auth.currentUser ?: return
        val uid = user.uid
        val myEmail = user.email.orEmpty().trim().lowercase(Locale.US)

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val combined = mutableListOf<SearchHistoryRecord>()

                val noteSnap = db.collection("notes").whereEqualTo("userId", uid).get().await()
                noteSnap.documents.mapNotNull { it.toObject(StudyNote::class.java) }.forEach { note ->
                    combined.add(
                        SearchHistoryRecord(
                            id = note.id,
                            type = "NOTE",
                            title = note.title,
                            subtitle = "Note • ${note.subjectTitle} • ${SecurityUtils.formatTimestamp(note.updatedAt)}",
                            timestamp = note.updatedAt,
                            subjectId = note.subjectId,
                            subjectTitle = note.subjectTitle
                        )
                    )
                }

                val pdfSnap = db.collection("documents").get().await()
                pdfSnap.documents.mapNotNull { it.toObject(PdfDocumentItem::class.java) }
                    .filter { doc ->
                        doc.uploaderUid == uid ||
                                doc.visibility == "PUBLIC" ||
                                (doc.visibility == "SHARED" && doc.allowedEmails.any {
                                    it.trim().lowercase(Locale.US) == myEmail
                                })
                    }
                    .forEach { pdf ->
                        combined.add(
                            SearchHistoryRecord(
                                id = pdf.id,
                                type = "PDF",
                                title = pdf.title,
                                subtitle = "PDF (${pdf.visibility}) • ${pdf.subjectTitle} • ${SecurityUtils.formatTimestamp(pdf.createdAt)}",
                                timestamp = pdf.createdAt,
                                targetUrl = pdf.fileUrl
                            )
                        )
                    }

                val subSnap = db.collection("subjects").whereEqualTo("userId", uid).get().await()
                subSnap.documents.mapNotNull { it.toObject(SubjectItem::class.java) }.forEach { sub ->
                    combined.add(
                        SearchHistoryRecord(
                            id = sub.id,
                            type = "SUBJECT",
                            title = sub.title,
                            subtitle = "Subject • ${sub.description}",
                            timestamp = sub.createdAt
                        )
                    )
                }

                val summarySnap = db.collection("ai_summaries").whereEqualTo("userId", uid).get().await()
                summarySnap.documents.mapNotNull { it.toObject(AiSummaryItem::class.java) }.forEach { sum ->
                    val fullBody = buildString {
                        append(sum.summaryText)
                        if (sum.keyPoints.isNotEmpty()) {
                            append("\n\nKey Takeaways:\n")
                            append(sum.keyPoints.joinToString("\n") { "• $it" })
                        }
                    }
                    combined.add(
                        SearchHistoryRecord(
                            id = sum.id,
                            type = "SUMMARY",
                            title = "${sum.sourceTitle} (AI Summary)",
                            subtitle = "AI Summary • ${SecurityUtils.formatTimestamp(sum.createdAt)}",
                            timestamp = sum.createdAt,
                            extraBody = fullBody
                        )
                    )
                }

                val quizSnap = db.collection("generated_quizzes").whereEqualTo("userId", uid).get().await()
                quizSnap.documents.mapNotNull { it.toObject(GeneratedQuiz::class.java) }.forEach { qz ->
                    combined.add(
                        SearchHistoryRecord(
                            id = qz.id,
                            type = "QUIZ",
                            title = qz.quizTitle,
                            subtitle = "AI Quiz (${qz.questions.size} MCQs) • ${SecurityUtils.formatTimestamp(qz.createdAt)}",
                            timestamp = qz.createdAt,
                            subjectId = qz.sourceId
                        )
                    )
                }

                val deckSnap = db.collection("flashcard_decks").whereEqualTo("userId", uid).get().await()
                deckSnap.documents.mapNotNull { it.toObject(FlashcardDeck::class.java) }.forEach { dk ->
                    combined.add(
                        SearchHistoryRecord(
                            id = dk.id,
                            type = "FLASHCARD",
                            title = dk.deckTitle,
                            subtitle = "AI Flashcards (${dk.cards.size} cards) • ${SecurityUtils.formatTimestamp(dk.createdAt)}",
                            timestamp = dk.createdAt,
                            subjectId = dk.sourceId
                        )
                    )
                }

                allRecords.clear()
                allRecords.addAll(combined.sortedByDescending { it.timestamp })
                filterRecords(binding.etSearchQuery.text?.toString().orEmpty())
            } catch (_: Exception) {
            }
        }
    }

    private fun filterRecords(query: String) {
        val q = query.trim().lowercase(Locale.US)
        filteredRecords.clear()
        if (q.isEmpty()) {
            binding.tvResultsHeader.text = "Recent & Saved Materials (${allRecords.size})"
            filteredRecords.addAll(allRecords)
        } else {
            val matches = allRecords.filter {
                it.title.lowercase(Locale.US).contains(q) ||
                        it.subtitle.lowercase(Locale.US).contains(q) ||
                        it.extraBody.lowercase(Locale.US).contains(q)
            }
            binding.tvResultsHeader.text = "Search Results (${matches.size})"
            filteredRecords.addAll(matches)
        }
        adapter.notifyDataSetChanged()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private class SearchAdapter(
        private val items: List<SearchHistoryRecord>,
        private val onClick: (SearchHistoryRecord) -> Unit
    ) : RecyclerView.Adapter<SearchAdapter.VH>() {

        class VH(val binding: ItemTopicOrNoteBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemTopicOrNoteBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.binding.cbTopicDone.visibility = View.GONE
            holder.binding.btnDeleteItem.visibility = View.GONE
            holder.binding.tvItemTitle.text = item.title
            holder.binding.tvItemSubtitle.text = item.subtitle
            holder.binding.root.setOnClickListener { onClick(item) }
        }

        override fun getItemCount(): Int = items.size
    }
}