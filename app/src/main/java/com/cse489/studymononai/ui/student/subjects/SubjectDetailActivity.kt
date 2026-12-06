package com.cse489.studymononai.ui.student.subjects

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cse489.studymononai.databinding.ActivitySubjectDetailBinding
import com.cse489.studymononai.databinding.BottomSheetAddTopicBinding
import com.cse489.studymononai.databinding.ItemTopicOrNoteBinding
import com.cse489.studymononai.model.StudyNote
import com.cse489.studymononai.model.TopicItem
import com.cse489.studymononai.ui.student.notes.NoteEditorActivity
import com.cse489.studymononai.utils.SecurityUtils
import com.cse489.studymononai.utils.UiUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class SubjectDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySubjectDetailBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private var subjectId = ""
    private var subjectTitle = ""

    private val topics = mutableListOf<TopicItem>()
    private val notes = mutableListOf<StudyNote>()
    private lateinit var topicAdapter: TopicAdapter
    private lateinit var noteAdapter: NoteAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySubjectDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiUtils.applyFullSystemBarInsets(binding.root)

        subjectId = intent.getStringExtra("SUBJECT_ID").orEmpty()
        subjectTitle = intent.getStringExtra("SUBJECT_TITLE").orEmpty()
        binding.tvHeaderSubjectTitle.text = subjectTitle

        topicAdapter = TopicAdapter(
            items = topics,
            onToggle = { topic, checked ->
                lifecycleScope.launch {
                    db.collection("topics").document(topic.id)
                        .update("isCompleted", checked).await()
                }
            },
            onDelete = { topic ->
                lifecycleScope.launch {
                    db.collection("topics").document(topic.id).delete().await()
                    loadAll()
                }
            }
        )

        noteAdapter = NoteAdapter(
            items = notes,
            onClick = { note ->
                val intent = Intent(this, NoteEditorActivity::class.java).apply {
                    putExtra("NOTE_ID", note.id)
                    putExtra("SUBJECT_ID", subjectId)
                    putExtra("SUBJECT_TITLE", subjectTitle)
                }
                startActivity(intent)
            },
            onDelete = { note ->
                lifecycleScope.launch {
                    db.collection("notes").document(note.id).delete().await()
                    loadAll()
                }
            }
        )

        binding.rvTopics.layoutManager = LinearLayoutManager(this)
        binding.rvTopics.adapter = topicAdapter

        binding.rvNotes.layoutManager = LinearLayoutManager(this)
        binding.rvNotes.adapter = noteAdapter

        binding.btnAddTopic.setOnClickListener { showAddTopicSheet() }
        binding.btnAddNote.setOnClickListener {
            val intent = Intent(this, NoteEditorActivity::class.java).apply {
                putExtra("SUBJECT_ID", subjectId)
                putExtra("SUBJECT_TITLE", subjectTitle)
            }
            startActivity(intent)
        }
    }

    override fun onResume() {
        super.onResume()
        loadAll()
    }

    private fun loadAll() {
        val uid = auth.currentUser?.uid ?: return
        lifecycleScope.launch {
            try {
                val topicSnap = db.collection("topics")
                    .whereEqualTo("userId", uid)
                    .whereEqualTo("subjectId", subjectId)
                    .get().await()
                topics.clear()
                topics.addAll(
                    topicSnap.documents.mapNotNull { it.toObject(TopicItem::class.java) }
                        .sortedBy { it.createdAt }
                )
                topicAdapter.notifyDataSetChanged()

                val noteSnap = db.collection("notes")
                    .whereEqualTo("userId", uid)
                    .whereEqualTo("subjectId", subjectId)
                    .get().await()
                notes.clear()
                notes.addAll(
                    noteSnap.documents.mapNotNull { it.toObject(StudyNote::class.java) }
                        .sortedByDescending { it.updatedAt }
                )
                noteAdapter.notifyDataSetChanged()
            } catch (e: Exception) {
                Toast.makeText(this@SubjectDetailActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showAddTopicSheet() {
        val uid = auth.currentUser?.uid ?: return
        val sheet = BottomSheetDialog(this)
        val sheetBinding = BottomSheetAddTopicBinding.inflate(layoutInflater)
        sheet.setContentView(sheetBinding.root)
        sheetBinding.tvTopicSheetHeading.text = "Add Topic to $subjectTitle"

        sheetBinding.btnSheetSaveTopic.setOnClickListener {
            val title = sheetBinding.etSheetTopicTitle.text.toString().trim()
            if (title.isEmpty()) {
                sheetBinding.etSheetTopicTitle.error = "Topic name is required"
                return@setOnClickListener
            }
            val docRef = db.collection("topics").document()
            val topic = TopicItem(
                id = docRef.id,
                subjectId = subjectId,
                userId = uid,
                title = title,
                description = sheetBinding.etSheetTopicDesc.text.toString().trim()
            )
            sheet.dismiss()
            lifecycleScope.launch {
                docRef.set(topic).await()
                loadAll()
            }
        }

        sheet.show()
    }

    private class TopicAdapter(
        private val items: List<TopicItem>,
        private val onToggle: (TopicItem, Boolean) -> Unit,
        private val onDelete: (TopicItem) -> Unit
    ) : RecyclerView.Adapter<TopicAdapter.VH>() {

        class VH(val binding: ItemTopicOrNoteBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemTopicOrNoteBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.binding.cbTopicDone.visibility = View.VISIBLE
            holder.binding.cbTopicDone.setOnCheckedChangeListener(null)
            holder.binding.cbTopicDone.isChecked = item.isCompleted
            holder.binding.tvItemTitle.text = item.title
            holder.binding.tvItemSubtitle.text = item.description.ifEmpty { "Tap checkbox when revised" }
            holder.binding.cbTopicDone.setOnCheckedChangeListener { _, isChecked -> onToggle(item, isChecked) }
            holder.binding.btnDeleteItem.setOnClickListener { onDelete(item) }
        }

        override fun getItemCount(): Int = items.size
    }

    private class NoteAdapter(
        private val items: List<StudyNote>,
        private val onClick: (StudyNote) -> Unit,
        private val onDelete: (StudyNote) -> Unit
    ) : RecyclerView.Adapter<NoteAdapter.VH>() {

        class VH(val binding: ItemTopicOrNoteBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemTopicOrNoteBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val note = items[position]
            holder.binding.cbTopicDone.visibility = View.GONE
            holder.binding.tvItemTitle.text = note.title
            holder.binding.tvItemSubtitle.text = "Updated ${SecurityUtils.formatTimestamp(note.updatedAt)}"
            holder.binding.root.setOnClickListener { onClick(note) }
            holder.binding.btnDeleteItem.setOnClickListener { onDelete(note) }
        }

        override fun getItemCount(): Int = items.size
    }
}