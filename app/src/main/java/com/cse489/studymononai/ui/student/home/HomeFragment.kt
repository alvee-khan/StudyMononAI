package com.cse489.studymononai.ui.student.home

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.FragmentHomeBinding
import com.cse489.studymononai.databinding.ItemHomePendingTaskBinding
import com.cse489.studymononai.model.QuizResult
import com.cse489.studymononai.model.StudyTask
import com.cse489.studymononai.model.SubjectItem
import com.cse489.studymononai.model.TopicItem
import com.cse489.studymononai.ui.student.MainActivity
import com.cse489.studymononai.ui.student.ai.AiQuizActivity
import com.cse489.studymononai.ui.student.ai.AiStudioActivity
import com.cse489.studymononai.ui.student.ai.ConceptExplainerActivity
import com.cse489.studymononai.ui.student.ai.FlashcardsActivity
import com.cse489.studymononai.ui.student.ai.GeminiSearchActivity
import com.cse489.studymononai.ui.student.ai.PdfSummarizeActivity
import com.cse489.studymononai.ui.student.notes.NoteEditorActivity
import com.cse489.studymononai.ui.student.notes.QuickNotesActivity
import com.cse489.studymononai.ui.student.subjects.SubjectDetailActivity
import com.cse489.studymononai.utils.ReminderScheduler
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }
    private var todayTasksListener: ListenerRegistration? = null
    private val cachedTodayPending = mutableListOf<StudyTask>()
    private var featuredSubject: SubjectItem? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // 1. Open-Ended Gemini AI Tutor & General Search
        binding.barAiTutorPrompt.setOnClickListener {
            startActivity(Intent(requireContext(), GeminiSearchActivity::class.java))
        }

        // 2. 4 Distinct Dedicated Pages (Explain, Summarize, AI Quiz, Cards)
        binding.pillAiExplain.setOnClickListener {
            startActivity(Intent(requireContext(), ConceptExplainerActivity::class.java))
        }
        binding.pillAiSummarize.setOnClickListener {
            startActivity(Intent(requireContext(), PdfSummarizeActivity::class.java))
        }
        binding.pillAiQuiz.setOnClickListener {
            startActivity(Intent(requireContext(), AiQuizActivity::class.java))
        }
        binding.pillAiFlashcards.setOnClickListener {
            startActivity(Intent(requireContext(), FlashcardsActivity::class.java))
        }

        // 3. Continue Studying Cards
        binding.btnViewAllSubjects.setOnClickListener {
            (activity as? MainActivity)?.navigateToTab(R.id.nav_subjects)
        }
        binding.cardContinueSubject.setOnClickListener {
            val sub = featuredSubject
            if (sub != null) {
                startActivity(Intent(requireContext(), SubjectDetailActivity::class.java).apply {
                    putExtra("SUBJECT_ID", sub.id)
                    putExtra("SUBJECT_TITLE", sub.title)
                })
            } else {
                (activity as? MainActivity)?.navigateToTab(R.id.nav_subjects)
            }
        }
        binding.cardContinueQuiz.setOnClickListener {
            startActivity(Intent(requireContext(), AiQuizActivity::class.java))
        }

        // 4. Today's Schedule Card -> Opens Planner Tab
        binding.cardTodayNotifications.setOnClickListener {
            (activity as? MainActivity)?.navigateToTab(R.id.nav_planner)
        }

        // 5. Quick Tools (AI Study Studio + Notes tools)
        binding.cardQuickAiStudio.setOnClickListener {
            startActivity(Intent(requireContext(), AiStudioActivity::class.java))
        }
        binding.cardQuickPenNote.setOnClickListener {
            startActivity(Intent(requireContext(), NoteEditorActivity::class.java))
        }
        binding.cardQuickQuizDecks.setOnClickListener {
            startActivity(Intent(requireContext(), FlashcardsActivity::class.java))
        }
        binding.cardQuickNotesVault.setOnClickListener {
            startActivity(Intent(requireContext(), QuickNotesActivity::class.java))
        }
    }

    override fun onStart() {
        super.onStart()
        startListeningToTodayPendingTasks()
    }

    override fun onStop() {
        super.onStop()
        todayTasksListener?.remove()
        todayTasksListener = null
    }

    override fun onResume() {
        super.onResume()
        loadDashboardData()
    }

    private fun startListeningToTodayPendingTasks() {
        val uid = auth.currentUser?.uid ?: return
        todayTasksListener?.remove()

        todayTasksListener = db.collection("study_tasks")
            .whereEqualTo("userId", uid)
            .addSnapshotListener { snap, error ->
                if (_binding == null || error != null || snap == null) return@addSnapshotListener

                val endOfTodayMillis = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 23)
                    set(Calendar.MINUTE, 59)
                    set(Calendar.SECOND, 59)
                    set(Calendar.MILLISECOND, 999)
                }.timeInMillis

                val pending = snap.documents
                    .mapNotNull { it.toObject(StudyTask::class.java) }
                    .filter { !it.isCompleted && it.scheduledTimeMillis <= endOfTodayMillis }
                    .sortedBy { it.scheduledTimeMillis }

                cachedTodayPending.clear()
                cachedTodayPending.addAll(pending)
                renderTodayPendingNotifications()
            }
    }

    private fun renderTodayPendingNotifications() {
        if (_binding == null) return
        val ctx = requireContext()
        val now = System.currentTimeMillis()
        val timeFormatter = SimpleDateFormat("hh:mm a", Locale.getDefault())

        binding.containerHomePendingTasks.removeAllViews()

        if (cachedTodayPending.isEmpty()) {
            binding.containerHomePendingTasks.visibility = View.GONE
            binding.tvHomePendingBadge.text = "All Done"
            binding.tvHomePendingBadge.setTextColor(
                ContextCompat.getColor(ctx, R.color.status_success)
            )
            ViewCompat.setBackgroundTintList(
                binding.tvHomePendingBadge,
                ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.status_success_bg))
            )
            binding.ivHomeNotifBell.imageTintList = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, R.color.status_success)
            )
            binding.tvHomeNotifSubtitle.text = "All caught up today"
            return
        }

        binding.containerHomePendingTasks.visibility = View.VISIBLE
        val count = cachedTodayPending.size
        binding.tvHomePendingBadge.text = "$count Due"
        binding.tvHomePendingBadge.setTextColor(
            ContextCompat.getColor(ctx, R.color.primary_indigo)
        )
        ViewCompat.setBackgroundTintList(
            binding.tvHomePendingBadge,
            ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.tile_indigo_bg))
        )
        binding.ivHomeNotifBell.imageTintList = ColorStateList.valueOf(
            ContextCompat.getColor(ctx, R.color.primary_indigo)
        )

        val nextUpcoming = cachedTodayPending.firstOrNull { it.scheduledTimeMillis >= now }
        binding.tvHomeNotifSubtitle.text = if (nextUpcoming != null) {
            "Next at ${timeFormatter.format(Date(nextUpcoming.scheduledTimeMillis))}"
        } else {
            "$count task(s) waiting"
        }

        cachedTodayPending.forEach { task ->
            val itemBinding = ItemHomePendingTaskBinding.inflate(
                layoutInflater,
                binding.containerHomePendingTasks,
                false
            )

            itemBinding.tvHomeTaskTitle.text = task.title
            itemBinding.tvHomeTaskSubject.text = "${task.subjectTitle} • ${task.scheduleType}"

            val isOverdue = task.scheduledTimeMillis < now
            val formattedTime = timeFormatter.format(Date(task.scheduledTimeMillis))
            itemBinding.tvHomeTaskTimeBadge.text = if (isOverdue) "Due $formattedTime" else formattedTime
            itemBinding.tvHomeTaskTimeBadge.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isOverdue) R.color.status_danger else R.color.primary_indigo
                )
            )

            itemBinding.cbHomeTaskDone.setOnCheckedChangeListener(null)
            itemBinding.cbHomeTaskDone.isChecked = false
            itemBinding.cbHomeTaskDone.setOnCheckedChangeListener { _, checked ->
                if (checked) completeTaskFromHome(task)
            }

            itemBinding.root.setOnClickListener {
                (activity as? MainActivity)?.navigateToTab(R.id.nav_planner)
            }

            binding.containerHomePendingTasks.addView(itemBinding.root)
        }
    }

    private fun completeTaskFromHome(task: StudyTask) {
        cachedTodayPending.removeAll { it.id == task.id }
        renderTodayPendingNotifications()

        ReminderScheduler.cancelReminder(requireContext().applicationContext, task.id)

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                db.collection("study_tasks").document(task.id)
                    .update("isCompleted", true)
                    .await()
                if (isAdded) {
                    Toast.makeText(
                        requireContext(),
                        "Completed \"${task.title}\"",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                if (isAdded) {
                    Toast.makeText(requireContext(), e.localizedMessage, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun loadDashboardData() {
        val user = auth.currentUser ?: return
        val uid = user.uid
        val email = user.email.orEmpty()

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                coroutineScope {
                    val subjectsDeferred = async {
                        db.collection("subjects").whereEqualTo("userId", uid).get().await()
                    }
                    val notesDeferred = async {
                        db.collection("notes").whereEqualTo("userId", uid).get().await()
                    }
                    val pdfsDeferred = async {
                        db.collection("documents").whereEqualTo("uploaderUid", uid).get().await()
                    }
                    val topicSnapDeferred = async {
                        db.collection("topics").whereEqualTo("userId", uid).get().await()
                    }
                    val quizSnapDeferred = async {
                        db.collection("quiz_results").get().await()
                    }

                    val subjectsSnap = subjectsDeferred.await()
                    val notes = notesDeferred.await()
                    val pdfs = pdfsDeferred.await()
                    val topicSnap = topicSnapDeferred.await()
                    val quizSnap = quizSnapDeferred.await()

                    val subjects = subjectsSnap.documents
                        .mapNotNull { it.toObject(SubjectItem::class.java) }
                        .sortedByDescending { it.createdAt }
                    val topics = topicSnap.documents.mapNotNull { it.toObject(TopicItem::class.java) }

                    featuredSubject = subjects.firstOrNull()
                    val subTopics = featuredSubject?.let { fs ->
                        topics.filter { it.subjectId == fs.id }
                    } ?: topics
                    val completedTopics = subTopics.count { it.isCompleted }
                    val topicPct = if (subTopics.isEmpty()) 0 else (completedTopics * 100) / subTopics.size

                    val myQuizzes = quizSnap.documents
                        .mapNotNull { it.toObject(QuizResult::class.java) }
                        .filter { it.userId == uid || it.studentEmail.equals(email, ignoreCase = true) }
                        .sortedByDescending { it.takenAt }

                    val avgPct = if (myQuizzes.isEmpty()) {
                        null
                    } else {
                        myQuizzes.map { q ->
                            if (q.totalQuestions > 0) (q.score * 100) / q.totalQuestions else 0
                        }.average().toInt()
                    }

                    if (_binding != null) {
                        binding.tvStatSubjects.text = subjects.size.toString()
                        binding.tvStatNotes.text = notes.size().toString()
                        binding.tvStatPdfs.text = pdfs.size().toString()
                        binding.tvAvgScore.text = if (avgPct != null) "$avgPct%" else "—"

                        val sub = featuredSubject
                        if (sub != null) {
                            binding.tvContinueSubTag.text = "${subTopics.size} Topics"
                            binding.tvContinueSubTitle.text = sub.title
                        } else {
                            binding.tvContinueSubTag.text = "Get started"
                            binding.tvContinueSubTitle.text = "Add Subject"
                        }
                        binding.progressTopics.progress = topicPct
                        binding.tvTopicProgressLabel.text = "$topicPct% completed"

                        binding.tvContinueQuizTag.text = "${myQuizzes.size} Quizzes"
                        if (myQuizzes.isEmpty()) {
                            binding.tvRecentQuizSummary.text = "AI Quiz"
                            binding.progressQuizMastery.progress = 0
                            binding.tvQuizScoreLabel.text = "Start quiz"
                        } else {
                            val latest = myQuizzes.first()
                            val latestPct = if (latest.totalQuestions > 0) {
                                (latest.score * 100) / latest.totalQuestions
                            } else 0
                            binding.tvRecentQuizSummary.text = latest.quizTitle
                            binding.progressQuizMastery.progress = latestPct
                            binding.tvQuizScoreLabel.text = "$latestPct% score"
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}