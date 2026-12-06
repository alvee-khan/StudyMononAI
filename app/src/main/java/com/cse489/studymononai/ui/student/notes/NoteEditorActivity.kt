package com.cse489.studymononai.ui.student.notes

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.cse489.studymononai.databinding.ActivityNoteEditorBinding
import com.cse489.studymononai.model.StudyNote
import com.cse489.studymononai.utils.UiUtils
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class NoteEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityNoteEditorBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private var noteId: String = ""
    private var subjectId: String = ""
    private var subjectTitle: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNoteEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiUtils.applyFullSystemBarInsets(binding.rootNoteEditor)

        noteId = intent.getStringExtra("NOTE_ID").orEmpty()
        subjectId = intent.getStringExtra("SUBJECT_ID").orEmpty()
        subjectTitle = intent.getStringExtra("SUBJECT_TITLE").orEmpty().ifEmpty { "General" }

        binding.tvEditorHeader.text = if (noteId.isEmpty()) "New Study Note" else "Edit Study Note"
        binding.tvSubjectBadge.text = "Subject: $subjectTitle"

        binding.btnBackNote.setOnClickListener { finish() }

        binding.etNoteContent.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val text = s?.toString().orEmpty().trim()
                val words = if (text.isEmpty()) 0 else text.split(Regex("\\s+")).size
                binding.tvWordCount.text = "$words words • ${text.length} chars"
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        if (noteId.isNotEmpty()) {
            loadExistingNote()
        }

        binding.btnSaveNote.setOnClickListener { saveNote() }
    }

    private fun loadExistingNote() {
        lifecycleScope.launch {
            try {
                val doc = db.collection("notes").document(noteId).get().await()
                val note = doc.toObject(StudyNote::class.java) ?: return@launch
                binding.etNoteTitle.setText(note.title)
                binding.etNoteContent.setText(note.content)
            } catch (_: Exception) {
            }
        }
    }

    private fun saveNote() {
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

        val note = StudyNote(
            id = docRef.id,
            userId = uid,
            subjectId = subjectId,
            subjectTitle = subjectTitle,
            title = title,
            content = content,
            updatedAt = System.currentTimeMillis()
        )

        binding.btnSaveNote.isEnabled = false
        lifecycleScope.launch {
            try {
                docRef.set(note).await()
                Toast.makeText(this@NoteEditorActivity, "Note saved", Toast.LENGTH_SHORT).show()
                finish()
            } catch (e: Exception) {
                binding.btnSaveNote.isEnabled = true
                Toast.makeText(this@NoteEditorActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }
}