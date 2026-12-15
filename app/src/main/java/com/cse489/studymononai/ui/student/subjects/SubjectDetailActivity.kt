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
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.ActivitySubjectDetailBinding
import com.cse489.studymononai.databinding.BottomSheetAddTopicBinding
import com.cse489.studymononai.databinding.BottomSheetShareSubjectBinding
import com.cse489.studymononai.databinding.ItemTopicOrNoteBinding
import com.cse489.studymononai.model.StudyNote
import com.cse489.studymononai.model.SubjectItem
import com.cse489.studymononai.model.TopicItem
import com.cse489.studymononai.ui.student.notes.NoteEditorActivity
import com.cse489.studymononai.utils.SecurityUtils
import com.cse489.studymononai.utils.UiUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Locale

class SubjectDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySubjectDetailBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private var subjectId = ""
    private var subjectTitle = ""
    private var currentSubject: SubjectItem? = null
    private var isOwner = true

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

        binding.btnBackSubjectDetail.setOnClickListener { finish() }

        topicAdapter = TopicAdapter(
            items = topics,
            canEdit = { isOwner },
            onToggle = { topic, checked ->
                if (!isOwner) return@TopicAdapter
                lifecycleScope.launch {
                    db.collection("topics").document(topic.id)
                        .update("isCompleted", checked).await()
                }
            },
            onDelete = { topic ->
                if (!isOwner) return@TopicAdapter
                lifecycleScope.launch {
                    db.collection("topics").document(topic.id).delete().await()
                    loadAll()
                }
            }
        )

        noteAdapter = NoteAdapter(
            items = notes,
            canEdit = { isOwner },
            onClick = { note ->
                val intent = Intent(this, NoteEditorActivity::class.java).apply {
                    putExtra("NOTE_ID", note.id)
                    putExtra("SUBJECT_ID", subjectId)
                    putExtra("SUBJECT_TITLE", subjectTitle)
                    putExtra("READ_ONLY", !isOwner)
                }
                startActivity(intent)
            },
            onDelete = { note ->
                if (!isOwner) return@NoteAdapter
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

        binding.btnShareSubjectDetail.setOnClickListener {
            currentSubject?.let { showShareSubjectSheet(it) }
        }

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
        val currentUser = auth.currentUser ?: return
        val uid = currentUser.uid
        val myEmail = currentUser.email.orEmpty().trim().lowercase(Locale.US)

        lifecycleScope.launch {
            try {
                // 1. Load subject metadata & verify package access
                val subSnap = db.collection("subjects").document(subjectId).get().await()
                val subject = subSnap.toObject(SubjectItem::class.java)
                currentSubject = subject

                if (subject != null) {
                    subjectTitle = subject.title
                    binding.tvHeaderSubjectTitle.text = subject.title
                    isOwner = subject.userId == uid

                    val hasAccess = isOwner ||
                            subject.visibility == "PUBLIC" ||
                            (subject.visibility == "SHARED" && subject.allowedEmails.any {
                                it.trim().lowercase(Locale.US) == myEmail
                            })

                    if (!hasAccess) {
                        Toast.makeText(
                            this@SubjectDetailActivity,
                            "You do not have access to this subject package.",
                            Toast.LENGTH_SHORT
                        ).show()
                        finish()
                        return@launch
                    }

                    binding.tvDetailVisibilityBadge.text = "${subject.visibility} PACKAGE"
                    binding.btnShareSubjectDetail.visibility = if (isOwner) View.VISIBLE else View.GONE
                    binding.btnAddTopic.visibility = if (isOwner) View.VISIBLE else View.GONE
                    binding.btnAddNote.visibility = if (isOwner) View.VISIBLE else View.GONE

                    if (!isOwner) {
                        val sharer = subject.ownerName.ifEmpty {
                            subject.ownerEmail.ifEmpty { "another student" }
                        }
                        binding.bannerSharedPackage.visibility = View.VISIBLE
                        binding.tvSharedPackageInfo.text =
                            "Shared package by $sharer • Viewing bundled topics & notes"
                    } else {
                        binding.bannerSharedPackage.visibility = View.GONE
                    }
                }

                // 2. Load ALL topics & notes belonging to this subject package
                val topicSnap = db.collection("topics")
                    .whereEqualTo("subjectId", subjectId)
                    .get().await()
                topics.clear()
                topics.addAll(
                    topicSnap.documents.mapNotNull { it.toObject(TopicItem::class.java) }
                        .sortedBy { it.createdAt }
                )
                topicAdapter.notifyDataSetChanged()
                binding.tvTopicsSectionCount.text = "${topics.size} topic(s) in package"
                binding.tvEmptyTopics.visibility = if (topics.isEmpty()) View.VISIBLE else View.GONE

                val noteSnap = db.collection("notes")
                    .whereEqualTo("subjectId", subjectId)
                    .get().await()
                notes.clear()
                notes.addAll(
                    noteSnap.documents.mapNotNull { it.toObject(StudyNote::class.java) }
                        .sortedByDescending { it.updatedAt }
                )
                noteAdapter.notifyDataSetChanged()
                binding.tvNotesSectionCount.text = "${notes.size} note(s) in package"
                binding.tvEmptyNotes.visibility = if (notes.isEmpty()) View.VISIBLE else View.GONE

                // 3. Keep package counts synced on the subject document when owner views
                if (isOwner && subject != null &&
                    (subject.topicCount != topics.size || subject.noteCount != notes.size)
                ) {
                    db.collection("subjects").document(subjectId)
                        .update(
                            mapOf(
                                "topicCount" to topics.size,
                                "noteCount" to notes.size
                            )
                        )
                        .await()
                }
            } catch (e: Exception) {
                Toast.makeText(this@SubjectDetailActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showShareSubjectSheet(subject: SubjectItem) {
        val sheet = BottomSheetDialog(this)
        val sheetBinding = BottomSheetShareSubjectBinding.inflate(layoutInflater)
        sheet.setContentView(sheetBinding.root)

        sheetBinding.tvShareSubjectHeading.text = "Share: ${subject.title}"
        sheetBinding.tvSharePackageSummary.text =
            "Bundles ${topics.size} topic(s) & ${notes.size} note(s) inside this subject."

        when (subject.visibility) {
            "PUBLIC" -> sheetBinding.chipShareVisPublic.isChecked = true
            "SHARED" -> {
                sheetBinding.chipShareVisShared.isChecked = true
                sheetBinding.tilShareAllowedEmails.visibility = View.VISIBLE
            }
            else -> sheetBinding.chipShareVisPrivate.isChecked = true
        }
        sheetBinding.etShareAllowedEmails.setText(subject.allowedEmails.joinToString(", "))

        sheetBinding.chipGroupShareVisibility.setOnCheckedStateChangeListener { _, checkedIds ->
            sheetBinding.tilShareAllowedEmails.visibility =
                if (checkedIds.firstOrNull() == R.id.chipShareVisShared) View.VISIBLE else View.GONE
        }

        sheetBinding.btnConfirmShareSubject.setOnClickListener {
            val newVis = when (sheetBinding.chipGroupShareVisibility.checkedChipId) {
                R.id.chipShareVisPublic -> "PUBLIC"
                R.id.chipShareVisShared -> "SHARED"
                else -> "PRIVATE"
            }
            val newEmails = if (newVis == "SHARED") {
                sheetBinding.etShareAllowedEmails.text.toString()
                    .split(",")
                    .map { it.trim().lowercase(Locale.US) }
                    .filter { it.isNotEmpty() }
            } else {
                emptyList()
            }

            sheet.dismiss()
            lifecycleScope.launch {
                db.collection("subjects").document(subject.id)
                    .update(
                        mapOf(
                            "visibility" to newVis,
                            "allowedEmails" to newEmails
                        )
                    )
                    .await()
                Toast.makeText(
                    this@SubjectDetailActivity,
                    "Subject package sharing updated ($newVis)",
                    Toast.LENGTH_SHORT
                ).show()
                loadAll()
            }
        }

        sheet.show()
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
        private val canEdit: () -> Boolean,
        private val onToggle: (TopicItem, Boolean) -> Unit,
        private val onDelete: (TopicItem) -> Unit
    ) : RecyclerView.Adapter<TopicAdapter.VH>() {

        class VH(val binding: ItemTopicOrNoteBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemTopicOrNoteBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            val editable = canEdit()

            holder.binding.cbTopicDone.visibility = View.VISIBLE
            holder.binding.cbTopicDone.setOnCheckedChangeListener(null)
            holder.binding.cbTopicDone.isChecked = item.isCompleted
            holder.binding.cbTopicDone.isEnabled = editable

            holder.binding.tvItemTitle.text = item.title
            holder.binding.tvItemSubtitle.text = item.description.ifEmpty {
                if (editable) "Tap checkbox when revised" else "Included syllabus topic"
            }

            holder.binding.btnDeleteItem.visibility = if (editable) View.VISIBLE else View.GONE
            holder.binding.cbTopicDone.setOnCheckedChangeListener { _, isChecked ->
                if (editable) onToggle(item, isChecked)
            }
            holder.binding.btnDeleteItem.setOnClickListener {
                if (editable) onDelete(item)
            }
        }

        override fun getItemCount(): Int = items.size
    }

    private class NoteAdapter(
        private val items: List<StudyNote>,
        private val canEdit: () -> Boolean,
        private val onClick: (StudyNote) -> Unit,
        private val onDelete: (StudyNote) -> Unit
    ) : RecyclerView.Adapter<NoteAdapter.VH>() {

        class VH(val binding: ItemTopicOrNoteBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemTopicOrNoteBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val note = items[position]
            val editable = canEdit()
            val hasInk = if (note.handwritingUrl.isNotEmpty()) " • Includes Handwriting" else ""

            holder.binding.cbTopicDone.visibility = View.GONE
            holder.binding.tvItemTitle.text = note.title
            holder.binding.tvItemSubtitle.text =
                "Updated ${SecurityUtils.formatTimestamp(note.updatedAt)}$hasInk"
            holder.binding.btnDeleteItem.visibility = if (editable) View.VISIBLE else View.GONE

            holder.binding.root.setOnClickListener { onClick(note) }
            holder.binding.btnDeleteItem.setOnClickListener {
                if (editable) onDelete(note)
            }
        }

        override fun getItemCount(): Int = items.size
    }
}