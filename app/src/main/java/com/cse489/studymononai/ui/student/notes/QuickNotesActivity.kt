package com.cse489.studymononai.ui.student.notes

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.ActivityQuickNotesBinding
import com.cse489.studymononai.databinding.ItemTopicOrNoteBinding
import com.cse489.studymononai.model.StudyNote
import com.cse489.studymononai.utils.SecurityUtils
import com.cse489.studymononai.utils.UiUtils
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class QuickNotesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityQuickNotesBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private val allNotes = mutableListOf<StudyNote>()
    private val displayedNotes = mutableListOf<StudyNote>()
    private lateinit var adapter: QuickNoteAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityQuickNotesBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiUtils.applyFullSystemBarInsets(binding.rootQuickNotes)

        binding.btnBackQuickNotes.setOnClickListener { finish() }

        adapter = QuickNoteAdapter(
            items = displayedNotes,
            onClick = { note ->
                val intent = Intent(this, NoteEditorActivity::class.java).apply {
                    putExtra("NOTE_ID", note.id)
                    putExtra("SUBJECT_ID", note.subjectId)
                    putExtra("SUBJECT_TITLE", note.subjectTitle)
                }
                startActivity(intent)
            },
            onDelete = { note -> confirmDeleteNote(note) }
        )

        binding.rvQuickNotes.layoutManager = LinearLayoutManager(this)
        binding.rvQuickNotes.adapter = adapter

        binding.chipGroupNoteScope.setOnCheckedStateChangeListener { _, _ ->
            applyFilter()
        }

        binding.btnWriteNewNote.setOnClickListener {
            startActivity(Intent(this, NoteEditorActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        loadNotes()
    }

    private fun loadNotes() {
        val uid = auth.currentUser?.uid ?: return
        lifecycleScope.launch {
            try {
                val snap = db.collection("notes")
                    .whereEqualTo("userId", uid)
                    .get()
                    .await()

                allNotes.clear()
                allNotes.addAll(
                    snap.documents.mapNotNull { it.toObject(StudyNote::class.java) }
                        .sortedByDescending { it.updatedAt }
                )
                applyFilter()
            } catch (e: Exception) {
                Toast.makeText(this@QuickNotesActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun applyFilter() {
        val filtered = if (binding.chipGroupNoteScope.checkedChipId == R.id.chipAllNotes) {
            allNotes
        } else {
            allNotes.filter { it.subjectId.isEmpty() }
        }

        displayedNotes.clear()
        displayedNotes.addAll(filtered)
        adapter.notifyDataSetChanged()
        binding.tvEmptyQuickNotes.visibility =
            if (displayedNotes.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun confirmDeleteNote(note: StudyNote) {
        AlertDialog.Builder(this)
            .setTitle("Delete '${note.title}'?")
            .setMessage("This note will be permanently removed.")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    db.collection("notes").document(note.id).delete().await()
                    Toast.makeText(this@QuickNotesActivity, "Note deleted", Toast.LENGTH_SHORT).show()
                    loadNotes()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private class QuickNoteAdapter(
        private val items: List<StudyNote>,
        private val onClick: (StudyNote) -> Unit,
        private val onDelete: (StudyNote) -> Unit
    ) : RecyclerView.Adapter<QuickNoteAdapter.VH>() {

        class VH(val binding: ItemTopicOrNoteBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemTopicOrNoteBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val note = items[position]
            holder.binding.cbTopicDone.visibility = View.GONE
            holder.binding.tvItemTitle.text = note.title

            val preview = note.content.replace("\n", " ").trim().take(55)
            val snippet = if (preview.isNotEmpty()) " • $preview" else ""
            holder.binding.tvItemSubtitle.text =
                "${note.subjectTitle} • ${SecurityUtils.formatTimestamp(note.updatedAt)}$snippet"

            holder.binding.root.setOnClickListener { onClick(note) }
            holder.binding.btnDeleteItem.setOnClickListener { onDelete(note) }
        }

        override fun getItemCount(): Int = items.size
    }
}