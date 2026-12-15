package com.cse489.studymononai.ui.student.ai

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.ActivityConceptExplainerBinding
import com.cse489.studymononai.model.StudyNote
import com.cse489.studymononai.utils.GeminiAiService
import com.cse489.studymononai.utils.UiUtils
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class ConceptExplainerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityConceptExplainerBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }
    private var latestExplanation: GeminiAiService.ConceptExplanation? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityConceptExplainerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiUtils.applyFullSystemBarInsets(binding.rootConceptExplainer)

        binding.btnBackExplain.setOnClickListener { finish() }

        binding.btnRunExplain.setOnClickListener {
            val topic = binding.etConceptTopic.text.toString().trim()
            if (topic.isEmpty()) {
                binding.etConceptTopic.error = "Enter a topic or concept"
                return@setOnClickListener
            }

            val style = when (binding.chipGroupExplainStyle.checkedChipId) {
                R.id.chipStyleSteps -> "Step-by-Step Breakdown"
                R.id.chipStyleExam -> "Exam Formula & Application"
                else -> "Simple Intuition"
            }

            binding.layoutExplainLoading.visibility = View.VISIBLE
            binding.btnRunExplain.isEnabled = false

            lifecycleScope.launch {
                try {
                    val result = GeminiAiService.explainConcept(this@ConceptExplainerActivity, topic, style)
                    latestExplanation = result
                    binding.containerExplainResult.visibility = View.VISIBLE
                    binding.tvExplainTitle.text = result.title
                    binding.tvExplainIntuition.text = result.intuition
                    binding.tvExplainSteps.text = result.steps.mapIndexed { idx, s -> "${idx + 1}. $s" }.joinToString("\n\n")
                    binding.tvExplainExample.text = result.example
                    binding.tvExplainTip.text = result.memoryTip
                } finally {
                    binding.layoutExplainLoading.visibility = View.GONE
                    binding.btnRunExplain.isEnabled = true
                }
            }
        }

        binding.btnSaveExplainToNotes.setOnClickListener {
            val exp = latestExplanation ?: return@setOnClickListener
            val uid = auth.currentUser?.uid ?: return@setOnClickListener
            lifecycleScope.launch {
                try {
                    val docRef = db.collection("notes").document()
                    val fullBody = buildString {
                        appendLine("Core Intuition:")
                        appendLine(exp.intuition)
                        appendLine("\nSteps:")
                        exp.steps.forEachIndexed { idx, s -> appendLine("${idx + 1}. $s") }
                        appendLine("\nExample:")
                        appendLine(exp.example)
                        appendLine("\nMemory Tip: ${exp.memoryTip}")
                    }
                    docRef.set(
                        StudyNote(
                            id = docRef.id,
                            userId = uid,
                            subjectTitle = "Concept Explainer",
                            title = exp.title,
                            content = fullBody.trim(),
                            updatedAt = System.currentTimeMillis()
                        )
                    ).await()
                    Toast.makeText(this@ConceptExplainerActivity, "Saved to Study Notes!", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this@ConceptExplainerActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}