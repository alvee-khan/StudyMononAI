package com.cse489.studymononai.ui.admin

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.ActivityAdminDashboardBinding
import com.cse489.studymononai.databinding.BottomSheetInspectAiQuizBinding
import com.cse489.studymononai.databinding.BottomSheetRestrictUserBinding
import com.cse489.studymononai.databinding.ItemAdminAiQuizBinding
import com.cse489.studymononai.databinding.ItemAdminQuizScoreBinding
import com.cse489.studymononai.databinding.ItemAdminUserBinding
import com.cse489.studymononai.databinding.ItemInspectQuestionBinding
import com.cse489.studymononai.databinding.ItemTopicOrNoteBinding
import com.cse489.studymononai.model.GeneratedQuiz
import com.cse489.studymononai.model.PdfDocumentItem
import com.cse489.studymononai.model.QuizResult
import com.cse489.studymononai.model.SubjectItem
import com.cse489.studymononai.model.UserProfile
import com.cse489.studymononai.ui.auth.AuthActivity
import com.cse489.studymononai.utils.CloudinaryUploader
import com.cse489.studymononai.utils.SecurityUtils
import com.cse489.studymononai.utils.UiUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class AdminDashboardActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdminDashboardBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private val users = mutableListOf<UserProfile>()
    private val docs = mutableListOf<PdfDocumentItem>()
    private val subjects = mutableListOf<SubjectItem>()
    private val aiQuizzes = mutableListOf<GeneratedQuiz>()
    private val quizzes = mutableListOf<QuizResult>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAdminDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiUtils.applyFullSystemBarInsets(binding.root)

        binding.rvAdminList.layoutManager = LinearLayoutManager(this)

        binding.btnAdminLogout.setOnClickListener {
            auth.signOut()
            startActivity(Intent(this, AuthActivity::class.java))
            finish()
        }

        binding.chipGroupAdminTabs.setOnCheckedStateChangeListener { _, checkedIds ->
            when (checkedIds.firstOrNull()) {
                R.id.chipAdminDocs -> loadAllDocuments()
                R.id.chipAdminSubjects -> loadAllSubjects()
                R.id.chipAdminAiQuestions -> loadAllGeneratedQuizzes()
                R.id.chipAdminQuizzes -> loadAllQuizScores()
                else -> loadAllUsers()
            }
        }

        refreshOverviewStats()
        loadAllUsers()
    }

    private fun refreshOverviewStats() {
        lifecycleScope.launch {
            try {
                val userSnap = db.collection("users").get().await()
                val studentCount = userSnap.documents
                    .mapNotNull { it.toObject(UserProfile::class.java) }
                    .count { it.role != "ADMIN" }
                val docCount = db.collection("documents").get().await().size()
                val quizCount = db.collection("quiz_results").get().await().size()

                binding.tvAdminStatUsers.text = studentCount.toString()
                binding.tvAdminStatDocs.text = docCount.toString()
                binding.tvAdminStatQuizzes.text = quizCount.toString()
            } catch (_: Exception) {
            }
        }
    }

    private fun loadAllUsers() {
        lifecycleScope.launch {
            try {
                val snap = db.collection("users").get().await()
                users.clear()
                users.addAll(
                    snap.documents.mapNotNull { doc ->
                        val profile = doc.toObject(UserProfile::class.java) ?: return@mapNotNull null
                        val blocked = doc.getBoolean("isBlocked")
                            ?: doc.getBoolean("blocked")
                            ?: profile.isBlocked
                        val restrictUntil = doc.getLong("restrictedUntil") ?: profile.restrictedUntil
                        profile.copy(
                            uid = profile.uid.ifEmpty { doc.id },
                            isBlocked = blocked,
                            restrictedUntil = restrictUntil
                        )
                    }
                        .filter { it.role != "ADMIN" }
                        .sortedByDescending { it.createdAt }
                )
                binding.tvAdminStatUsers.text = users.size.toString()
                binding.tvAdminEmpty.visibility = if (users.isEmpty()) View.VISIBLE else View.GONE
                binding.rvAdminList.adapter = AdminUserAdapter(
                    items = users,
                    onToggleBlock = { user -> toggleUserBlock(user) },
                    onRestrict = { user -> showRestrictSheet(user) },
                    onDelete = { user -> confirmDeleteUser(user) }
                )
            } catch (e: Exception) {
                Toast.makeText(this@AdminDashboardActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun toggleUserBlock(user: UserProfile) {
        val nextBlocked = !user.isBlocked
        lifecycleScope.launch {
            try {
                db.collection("users").document(user.uid)
                    .update(
                        mapOf(
                            "isBlocked" to nextBlocked,
                            "blocked" to FieldValue.delete()
                        )
                    )
                    .await()
                Toast.makeText(
                    this@AdminDashboardActivity,
                    if (nextBlocked) "${user.fullName.ifEmpty { "Student" }} blocked"
                    else "${user.fullName.ifEmpty { "Student" }} unblocked",
                    Toast.LENGTH_SHORT
                ).show()
                loadAllUsers()
            } catch (e: Exception) {
                Toast.makeText(
                    this@AdminDashboardActivity,
                    "Action failed: ${e.localizedMessage}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun showRestrictSheet(user: UserProfile) {
        val sheet = BottomSheetDialog(this)
        val sheetBinding = BottomSheetRestrictUserBinding.inflate(layoutInflater)
        sheet.setContentView(sheetBinding.root)
        sheetBinding.tvRestrictHeading.text = "Restrict ${user.fullName.ifEmpty { "Student" }}"

        fun applyRestriction(durationMillis: Long?) {
            val newUntil = if (durationMillis != null) System.currentTimeMillis() + durationMillis else 0L
            sheet.dismiss()
            lifecycleScope.launch {
                try {
                    db.collection("users").document(user.uid)
                        .update("restrictedUntil", newUntil)
                        .await()
                    Toast.makeText(
                        this@AdminDashboardActivity,
                        if (newUntil > 0L) "Restricted until ${SecurityUtils.formatTimestamp(newUntil)}"
                        else "Restriction cleared",
                        Toast.LENGTH_SHORT
                    ).show()
                    loadAllUsers()
                } catch (e: Exception) {
                    Toast.makeText(
                        this@AdminDashboardActivity,
                        "Failed to update restriction: ${e.localizedMessage}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        sheetBinding.btnRestrict1Hour.setOnClickListener { applyRestriction(60L * 60L * 1000L) }
        sheetBinding.btnRestrict24Hours.setOnClickListener { applyRestriction(24L * 60L * 60L * 1000L) }
        sheetBinding.btnRestrict7Days.setOnClickListener { applyRestriction(7L * 24L * 60L * 60L * 1000L) }
        sheetBinding.btnClearRestriction.setOnClickListener { applyRestriction(null) }

        sheet.show()
    }

    private fun confirmDeleteUser(user: UserProfile) {
        AlertDialog.Builder(this)
            .setTitle("Delete ${user.fullName}?")
            .setMessage("This will remove ${user.email} from StudyMonon AI.")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    try {
                        db.collection("users").document(user.uid).delete().await()
                        Toast.makeText(this@AdminDashboardActivity, "User deleted", Toast.LENGTH_SHORT).show()
                        loadAllUsers()
                    } catch (e: Exception) {
                        Toast.makeText(
                            this@AdminDashboardActivity,
                            "Delete failed: ${e.localizedMessage}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loadAllDocuments() {
        lifecycleScope.launch {
            try {
                val snap = db.collection("documents").get().await()
                docs.clear()
                docs.addAll(
                    snap.documents.mapNotNull { it.toObject(PdfDocumentItem::class.java) }
                        .sortedByDescending { it.createdAt }
                )
                binding.tvAdminStatDocs.text = docs.size.toString()
                binding.tvAdminEmpty.visibility = if (docs.isEmpty()) View.VISIBLE else View.GONE
                binding.rvAdminList.adapter = AdminDocAdapter(
                    items = docs,
                    onOpen = { doc ->
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(doc.fileUrl)))
                        } catch (_: Exception) {
                            Toast.makeText(this@AdminDashboardActivity, "No PDF viewer installed", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onDelete = { doc ->
                        AlertDialog.Builder(this@AdminDashboardActivity)
                            .setTitle("Delete PDF?")
                            .setMessage("Remove '${doc.title}' uploaded by ${doc.uploaderEmail}?")
                            .setPositiveButton("Delete") { _, _ ->
                                lifecycleScope.launch {
                                    db.collection("documents").document(doc.id).delete().await()
                                    loadAllDocuments()
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                )
            } catch (e: Exception) {
                Toast.makeText(this@AdminDashboardActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadAllSubjects() {
        lifecycleScope.launch {
            try {
                val snap = db.collection("subjects").get().await()
                subjects.clear()
                subjects.addAll(
                    snap.documents.mapNotNull { it.toObject(SubjectItem::class.java) }
                        .sortedByDescending { it.createdAt }
                )
                binding.tvAdminEmpty.visibility = if (subjects.isEmpty()) View.VISIBLE else View.GONE
                binding.rvAdminList.adapter = AdminSubjectAdapter(
                    items = subjects,
                    onDelete = { sub ->
                        AlertDialog.Builder(this@AdminDashboardActivity)
                            .setTitle("Delete Subject '${sub.title}'?")
                            .setMessage("Remove this subject from student records?")
                            .setPositiveButton("Delete") { _, _ ->
                                lifecycleScope.launch {
                                    db.collection("subjects").document(sub.id).delete().await()
                                    loadAllSubjects()
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                )
            } catch (e: Exception) {
                Toast.makeText(this@AdminDashboardActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadAllGeneratedQuizzes() {
        lifecycleScope.launch {
            try {
                val snap = db.collection("generated_quizzes").get().await()
                aiQuizzes.clear()
                aiQuizzes.addAll(
                    snap.documents.mapNotNull { it.toObject(GeneratedQuiz::class.java) }
                        .sortedByDescending { it.createdAt }
                )
                binding.tvAdminEmpty.visibility = if (aiQuizzes.isEmpty()) View.VISIBLE else View.GONE
                binding.rvAdminList.adapter = AdminGeneratedQuizAdapter(
                    items = aiQuizzes,
                    onInspect = { qz ->
                        showInspectAiQuizSheet(qz)
                    },
                    onDelete = { qz ->
                        lifecycleScope.launch {
                            db.collection("generated_quizzes").document(qz.id).delete().await()
                            loadAllGeneratedQuizzes()
                        }
                    }
                )
            } catch (e: Exception) {
                Toast.makeText(this@AdminDashboardActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showInspectAiQuizSheet(qz: GeneratedQuiz) {
        val sheet = BottomSheetDialog(this)
        val sheetBinding = BottomSheetInspectAiQuizBinding.inflate(layoutInflater)
        sheet.setContentView(sheetBinding.root)

        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true

        sheetBinding.tvInspectQuizTitle.text = qz.quizTitle
        sheetBinding.tvInspectQuizSubtitle.text =
            "${qz.sourceTitle} • ${SecurityUtils.formatTimestamp(qz.createdAt)}"
        sheetBinding.tvInspectQuizCountPill.text = "${qz.questions.size} MCQs"

        if (qz.questions.isEmpty()) {
            sheetBinding.tvInspectEmpty.visibility = View.VISIBLE
        } else {
            sheetBinding.tvInspectEmpty.visibility = View.GONE
            val dp10 = (10 * resources.displayMetrics.density).toInt()
            val dp12 = (12 * resources.displayMetrics.density).toInt()
            val dp6 = (6 * resources.displayMetrics.density).toInt()

            qz.questions.forEachIndexed { index, questionItem ->
                val qCardBinding = ItemInspectQuestionBinding.inflate(
                    layoutInflater,
                    sheetBinding.containerInspectQuestions,
                    false
                )
                qCardBinding.tvQuestionNumberPill.text = "Question ${index + 1}"
                qCardBinding.tvQuestionText.text = questionItem.question

                questionItem.options.forEachIndexed { optIndex, optionText ->
                    val isCorrect = optIndex == questionItem.correctIndex
                    val optionLabel = ('A' + optIndex)

                    val optView = TextView(this).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply {
                            if (optIndex > 0) topMargin = dp6
                        }
                        setBackgroundResource(R.drawable.bg_input_field)
                        setPadding(dp12, dp10, dp12, dp10)
                        textSize = 13f

                        if (isCorrect) {
                            text = "✓  $optionLabel. $optionText"
                            setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.status_success))
                            setTypeface(null, Typeface.BOLD)
                            ViewCompat.setBackgroundTintList(
                                this,
                                ColorStateList.valueOf(
                                    ContextCompat.getColor(this@AdminDashboardActivity, R.color.status_success_bg)
                                )
                            )
                        } else {
                            text = "$optionLabel. $optionText"
                            setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.text_secondary))
                        }
                    }

                    qCardBinding.containerQuestionOptions.addView(optView)
                }

                sheetBinding.containerInspectQuestions.addView(qCardBinding.root)
            }
        }

        sheetBinding.btnCloseInspectSheet.setOnClickListener {
            sheet.dismiss()
        }

        sheet.show()
    }

    private fun loadAllQuizScores() {
        lifecycleScope.launch {
            try {
                val snap = db.collection("quiz_results").get().await()
                quizzes.clear()
                quizzes.addAll(
                    snap.documents.mapNotNull { it.toObject(QuizResult::class.java) }
                        .sortedByDescending { it.takenAt }
                )
                binding.tvAdminStatQuizzes.text = quizzes.size.toString()
                binding.tvAdminEmpty.visibility = if (quizzes.isEmpty()) View.VISIBLE else View.GONE
                binding.rvAdminList.adapter = AdminQuizAdapter(
                    items = quizzes,
                    onDelete = { quiz ->
                        lifecycleScope.launch {
                            db.collection("quiz_results").document(quiz.id).delete().await()
                            loadAllQuizScores()
                        }
                    }
                )
            } catch (e: Exception) {
                Toast.makeText(this@AdminDashboardActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private class AdminUserAdapter(
        private val items: List<UserProfile>,
        private val onToggleBlock: (UserProfile) -> Unit,
        private val onRestrict: (UserProfile) -> Unit,
        private val onDelete: (UserProfile) -> Unit
    ) : RecyclerView.Adapter<AdminUserAdapter.VH>() {

        class VH(val binding: ItemAdminUserBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemAdminUserBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val user = items[position]
            val ctx = holder.binding.root.context
            val displayName = user.fullName.ifEmpty { "Unnamed Student" }
            val initial = (displayName.firstOrNull() ?: user.email.firstOrNull() ?: 'S')
                .uppercaseChar().toString()

            holder.binding.tvAdminUserAvatar.text = initial
            holder.binding.tvAdminUserName.text = displayName
            holder.binding.tvAdminUserEmail.text = user.email

            when {
                user.isBlocked -> {
                    holder.binding.tvAdminUserStatus.text = "Blocked"
                    holder.binding.tvAdminUserStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_danger))
                    ViewCompat.setBackgroundTintList(
                        holder.binding.tvAdminUserStatus,
                        ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.status_danger_bg))
                    )
                    holder.binding.btnBlockUser.text = "Unblock"
                }
                user.restrictedUntil > System.currentTimeMillis() -> {
                    holder.binding.tvAdminUserStatus.text =
                        "Until ${SecurityUtils.formatTimestamp(user.restrictedUntil)}"
                    holder.binding.tvAdminUserStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_warning))
                    ViewCompat.setBackgroundTintList(
                        holder.binding.tvAdminUserStatus,
                        ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.status_warning_bg))
                    )
                    holder.binding.btnBlockUser.text = "Block"
                }
                else -> {
                    holder.binding.tvAdminUserStatus.text = "Active"
                    holder.binding.tvAdminUserStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_success))
                    ViewCompat.setBackgroundTintList(
                        holder.binding.tvAdminUserStatus,
                        ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.status_success_bg))
                    )
                    holder.binding.btnBlockUser.text = "Block"
                }
            }

            holder.binding.btnBlockUser.setOnClickListener { onToggleBlock(user) }
            holder.binding.btnRestrictUser.setOnClickListener { onRestrict(user) }
            holder.binding.btnDeleteUser.setOnClickListener { onDelete(user) }
        }

        override fun getItemCount(): Int = items.size
    }

    private class AdminDocAdapter(
        private val items: List<PdfDocumentItem>,
        private val onOpen: (PdfDocumentItem) -> Unit,
        private val onDelete: (PdfDocumentItem) -> Unit
    ) : RecyclerView.Adapter<AdminDocAdapter.VH>() {

        class VH(val binding: ItemTopicOrNoteBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemTopicOrNoteBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val doc = items[position]
            holder.binding.cbTopicDone.visibility = View.GONE
            holder.binding.tvItemTitle.text = doc.title
            holder.binding.tvItemSubtitle.text =
                "${doc.visibility} • ${CloudinaryUploader.formatFileSize(doc.fileSizeBytes)} • ${doc.uploaderEmail}"
            holder.binding.root.setOnClickListener { onOpen(doc) }
            holder.binding.btnDeleteItem.setOnClickListener { onDelete(doc) }
        }

        override fun getItemCount(): Int = items.size
    }

    private class AdminSubjectAdapter(
        private val items: List<SubjectItem>,
        private val onDelete: (SubjectItem) -> Unit
    ) : RecyclerView.Adapter<AdminSubjectAdapter.VH>() {

        class VH(val binding: ItemTopicOrNoteBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemTopicOrNoteBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val sub = items[position]
            holder.binding.cbTopicDone.visibility = View.GONE
            holder.binding.tvItemTitle.text = sub.title
            holder.binding.tvItemSubtitle.text =
                "${sub.description} • Created ${SecurityUtils.formatTimestamp(sub.createdAt)}"
            holder.binding.btnDeleteItem.setOnClickListener { onDelete(sub) }
        }

        override fun getItemCount(): Int = items.size
    }

    private class AdminGeneratedQuizAdapter(
        private val items: List<GeneratedQuiz>,
        private val onInspect: (GeneratedQuiz) -> Unit,
        private val onDelete: (GeneratedQuiz) -> Unit
    ) : RecyclerView.Adapter<AdminGeneratedQuizAdapter.VH>() {

        class VH(val binding: ItemAdminAiQuizBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemAdminAiQuizBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val qz = items[position]
            holder.binding.tvAiQuizTitle.text = qz.quizTitle
            holder.binding.tvAiQuizSource.text = "Source: ${qz.sourceTitle}"
            holder.binding.tvAiQuizCountPill.text = "${qz.questions.size} MCQs"
            holder.binding.tvAiQuizDate.text = SecurityUtils.formatTimestamp(qz.createdAt)

            holder.binding.root.setOnClickListener { onInspect(qz) }
            holder.binding.btnDeleteAiQuiz.setOnClickListener { onDelete(qz) }
        }

        override fun getItemCount(): Int = items.size
    }

    private class AdminQuizAdapter(
        private val items: List<QuizResult>,
        private val onDelete: (QuizResult) -> Unit
    ) : RecyclerView.Adapter<AdminQuizAdapter.VH>() {

        class VH(val binding: ItemAdminQuizScoreBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemAdminQuizScoreBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val quiz = items[position]
            val ctx = holder.binding.root.context

            val studentName = quiz.studentName.ifEmpty { "Student" }
            val initial = (studentName.firstOrNull() ?: quiz.studentEmail.firstOrNull() ?: 'S')
                .uppercaseChar().toString()
            val pct = if (quiz.totalQuestions > 0) (quiz.score * 100) / quiz.totalQuestions else 0

            holder.binding.tvScoreAvatar.text = initial
            holder.binding.tvScoreStudentName.text = studentName
            holder.binding.tvScoreStudentEmail.text = quiz.studentEmail
            holder.binding.tvScorePill.text = "${quiz.score}/${quiz.totalQuestions} • $pct%"
            holder.binding.tvScoreQuizTitle.text = quiz.quizTitle
            holder.binding.progressQuizScore.progress = pct
            holder.binding.tvScoreTimestamp.text =
                "Taken on ${SecurityUtils.formatTimestamp(quiz.takenAt)}"

            val (textColorRes, bgColorRes) = when {
                pct >= 80 -> R.color.status_success to R.color.status_success_bg
                pct >= 50 -> R.color.status_warning to R.color.status_warning_bg
                else -> R.color.status_danger to R.color.status_danger_bg
            }
            val resolvedText = ContextCompat.getColor(ctx, textColorRes)
            val resolvedBg = ContextCompat.getColor(ctx, bgColorRes)

            holder.binding.tvScorePill.setTextColor(resolvedText)
            ViewCompat.setBackgroundTintList(
                holder.binding.tvScorePill,
                ColorStateList.valueOf(resolvedBg)
            )
            holder.binding.progressQuizScore.progressTintList = ColorStateList.valueOf(resolvedText)

            holder.binding.btnDeleteQuizScore.setOnClickListener { onDelete(quiz) }
        }

        override fun getItemCount(): Int = items.size
    }
}