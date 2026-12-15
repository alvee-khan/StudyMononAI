package com.cse489.studymononai.ui.student.planner

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.BottomSheetAddTaskBinding
import com.cse489.studymononai.databinding.FragmentPlannerBinding
import com.cse489.studymononai.databinding.ItemStudyTaskBinding
import com.cse489.studymononai.model.StudyTask
import com.cse489.studymononai.utils.ReminderScheduler
import com.cse489.studymononai.utils.SecurityUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Calendar

class PlannerFragment : Fragment() {

    private var _binding: FragmentPlannerBinding? = null
    private val binding get() = _binding!!

    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }
    private var tasksListener: ListenerRegistration? = null

    private val allTasks = mutableListOf<StudyTask>()
    private val displayedTasks = mutableListOf<StudyTask>()
    private lateinit var adapter: TaskAdapter

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentPlannerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        requestNotificationPermissionIfNeeded()

        adapter = TaskAdapter(
            items = displayedTasks,
            onToggle = { task, checked ->
                toggleTaskCompletion(task, checked)
            },
            onRescheduleReminder = { task ->
                showQuickReminderPicker(task)
            },
            onDelete = { task ->
                deleteTask(task)
            }
        )

        binding.rvStudyTasks.apply {
            layoutManager = LinearLayoutManager(requireContext())
            setHasFixedSize(true)
            adapter = this@PlannerFragment.adapter
        }

        binding.chipGroupSchedule.setOnCheckedStateChangeListener { _, _ ->
            applyFilter()
        }

        binding.btnAddStudyTask.setOnClickListener {
            showCreateTaskSheet()
        }
    }

    override fun onStart() {
        super.onStart()
        startListeningToTasks()
    }

    override fun onStop() {
        super.onStop()
        tasksListener?.remove()
        tasksListener = null
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val status = ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.POST_NOTIFICATIONS
            )
            if (status != PackageManager.PERMISSION_GRANTED) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun startListeningToTasks() {
        val uid = auth.currentUser?.uid ?: return
        tasksListener?.remove()

        tasksListener = db.collection("study_tasks")
            .whereEqualTo("userId", uid)
            .addSnapshotListener { snap, error ->
                if (_binding == null) return@addSnapshotListener
                if (error != null) {
                    Toast.makeText(requireContext(), error.localizedMessage, Toast.LENGTH_SHORT).show()
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener

                allTasks.clear()
                allTasks.addAll(
                    snap.documents.mapNotNull { it.toObject(StudyTask::class.java) }
                        .sortedWith(
                            compareBy<StudyTask> { it.isCompleted }
                                .thenBy { it.scheduledTimeMillis }
                        )
                )
                applyFilter()
            }
    }

    private fun toggleTaskCompletion(task: StudyTask, checked: Boolean) {
        val indexAll = allTasks.indexOfFirst { it.id == task.id }
        if (indexAll != -1) {
            allTasks[indexAll] = allTasks[indexAll].copy(isCompleted = checked)
        }
        applyFilter()

        val ctx = requireContext().applicationContext
        if (checked) {
            ReminderScheduler.cancelReminder(ctx, task.id)
        } else if (task.scheduledTimeMillis > System.currentTimeMillis()) {
            ReminderScheduler.scheduleReminder(
                ctx,
                task.id,
                task.title,
                task.subjectTitle,
                task.scheduledTimeMillis
            )
        }

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                db.collection("study_tasks").document(task.id)
                    .update("isCompleted", checked)
                    .await()
            } catch (e: Exception) {
                Toast.makeText(requireContext(), "Sync failed: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun deleteTask(task: StudyTask) {
        val ctx = requireContext().applicationContext
        ReminderScheduler.cancelReminder(ctx, task.id)

        allTasks.removeAll { it.id == task.id }
        applyFilter()

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                db.collection("study_tasks").document(task.id).delete().await()
            } catch (e: Exception) {
                Toast.makeText(requireContext(), e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showQuickReminderPicker(task: StudyTask) {
        val calendar = Calendar.getInstance().apply {
            timeInMillis = if (task.scheduledTimeMillis > System.currentTimeMillis()) {
                task.scheduledTimeMillis
            } else {
                System.currentTimeMillis() + 15 * 60 * 1000L
            }
        }

        DatePickerDialog(
            requireContext(),
            { _, year, month, day ->
                calendar.set(Calendar.YEAR, year)
                calendar.set(Calendar.MONTH, month)
                calendar.set(Calendar.DAY_OF_MONTH, day)
                TimePickerDialog(
                    requireContext(),
                    { _, hour, minute ->
                        calendar.set(Calendar.HOUR_OF_DAY, hour)
                        calendar.set(Calendar.MINUTE, minute)
                        calendar.set(Calendar.SECOND, 0)

                        val newTime = calendar.timeInMillis
                        val ctx = requireContext().applicationContext
                        ReminderScheduler.scheduleReminder(
                            ctx,
                            task.id,
                            task.title,
                            task.subjectTitle,
                            newTime
                        )

                        viewLifecycleOwner.lifecycleScope.launch {
                            try {
                                db.collection("study_tasks").document(task.id)
                                    .update(
                                        mapOf(
                                            "scheduledTimeMillis" to newTime,
                                            "isCompleted" to false
                                        )
                                    )
                                    .await()
                                Toast.makeText(
                                    requireContext(),
                                    "Reminder set for ${SecurityUtils.formatTimestamp(newTime)}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } catch (e: Exception) {
                                Toast.makeText(requireContext(), e.localizedMessage, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    calendar.get(Calendar.HOUR_OF_DAY),
                    calendar.get(Calendar.MINUTE),
                    false
                ).show()
            },
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun applyFilter() {
        if (_binding == null) return

        val endOfTodayMillis = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis

        val todayPendingTasks = allTasks.filter {
            !it.isCompleted && it.scheduledTimeMillis <= endOfTodayMillis
        }

        updatePendingStatusHeader(todayPendingTasks)

        val filtered = when (binding.chipGroupSchedule.checkedChipId) {
            R.id.chipPendingTasks -> todayPendingTasks
            R.id.chipSingleTasks -> allTasks.filter { it.scheduleType.equals("SINGLE", ignoreCase = true) }
            R.id.chipDailyTasks -> allTasks.filter { it.scheduleType.equals("DAILY", ignoreCase = true) }
            R.id.chipWeeklyTasks -> allTasks.filter { it.scheduleType.equals("WEEKLY", ignoreCase = true) }
            else -> allTasks
        }

        displayedTasks.clear()
        displayedTasks.addAll(filtered)
        adapter.notifyDataSetChanged()

        binding.tvEmptyPlanner.visibility = if (displayedTasks.isEmpty()) View.VISIBLE else View.GONE
        binding.tvEmptyPlanner.text = when (binding.chipGroupSchedule.checkedChipId) {
            R.id.chipPendingTasks -> "All tasks for today are completed!\nTap below to add a new task & reminder."
            R.id.chipSingleTasks -> "No one-time single tasks yet.\nTap below to schedule a single task."
            else -> "No pending tasks or study plans yet.\nTap below to add a task with a reminder."
        }
    }

    private fun updatePendingStatusHeader(todayPendingTasks: List<StudyTask>) {
        val count = todayPendingTasks.size
        binding.tvPendingCountBadge.text = if (count == 0) "All Done" else "$count Pending"

        val nextUpcoming = todayPendingTasks
            .filter { it.scheduledTimeMillis >= System.currentTimeMillis() }
            .minByOrNull { it.scheduledTimeMillis }

        binding.tvPendingTasksSubtext.text = if (nextUpcoming != null) {
            "Next reminder: ${nextUpcoming.title} at ${SecurityUtils.formatTimestamp(nextUpcoming.scheduledTimeMillis)}"
        } else if (count > 0) {
            "$count pending task(s) due today • Tap a task to set a reminder"
        } else {
            "No pending tasks due today • Tap below to schedule one"
        }
    }

    private fun showCreateTaskSheet() {
        val uid = auth.currentUser?.uid ?: return
        val calendar = Calendar.getInstance().apply { add(Calendar.MINUTE, 15) }

        val sheet = BottomSheetDialog(requireContext())
        val sheetBinding = BottomSheetAddTaskBinding.inflate(layoutInflater)
        sheet.setContentView(sheetBinding.root)

        sheetBinding.tvPickedReminderTime.text =
            "Reminder: ${SecurityUtils.formatTimestamp(calendar.timeInMillis)}"

        sheetBinding.btnPickDateTime.setOnClickListener {
            DatePickerDialog(
                requireContext(),
                { _, year, month, day ->
                    calendar.set(Calendar.YEAR, year)
                    calendar.set(Calendar.MONTH, month)
                    calendar.set(Calendar.DAY_OF_MONTH, day)
                    TimePickerDialog(
                        requireContext(),
                        { _, hour, minute ->
                            calendar.set(Calendar.HOUR_OF_DAY, hour)
                            calendar.set(Calendar.MINUTE, minute)
                            calendar.set(Calendar.SECOND, 0)
                            sheetBinding.tvPickedReminderTime.text =
                                "Reminder: ${SecurityUtils.formatTimestamp(calendar.timeInMillis)}"
                        },
                        calendar.get(Calendar.HOUR_OF_DAY),
                        calendar.get(Calendar.MINUTE),
                        false
                    ).show()
                },
                calendar.get(Calendar.YEAR),
                calendar.get(Calendar.MONTH),
                calendar.get(Calendar.DAY_OF_MONTH)
            ).show()
        }

        sheetBinding.btnSheetSaveTask.setOnClickListener {
            val title = sheetBinding.etSheetTaskTitle.text.toString().trim()
            if (title.isEmpty()) {
                sheetBinding.etSheetTaskTitle.error = "Enter a task or session title"
                return@setOnClickListener
            }
            val subject = sheetBinding.etSheetTaskSubject.text.toString().trim().ifEmpty { "General" }
            val type = when (sheetBinding.chipGroupTaskFreq.checkedChipId) {
                R.id.chipFreqDaily -> "DAILY"
                R.id.chipFreqWeekly -> "WEEKLY"
                else -> "SINGLE"
            }

            val docRef = db.collection("study_tasks").document()
            val task = StudyTask(
                id = docRef.id,
                userId = uid,
                title = title,
                subjectTitle = subject,
                scheduleType = type,
                scheduledTimeMillis = calendar.timeInMillis
            )

            sheet.dismiss()
            val ctx = requireContext().applicationContext
            ReminderScheduler.scheduleReminder(
                ctx,
                task.id,
                task.title,
                task.subjectTitle,
                task.scheduledTimeMillis
            )

            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    docRef.set(task).await()
                    Toast.makeText(requireContext(), "Task & reminder scheduled!", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(requireContext(), e.localizedMessage, Toast.LENGTH_SHORT).show()
                }
            }
        }

        sheet.show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private class TaskAdapter(
        private val items: List<StudyTask>,
        private val onToggle: (StudyTask, Boolean) -> Unit,
        private val onRescheduleReminder: (StudyTask) -> Unit,
        private val onDelete: (StudyTask) -> Unit
    ) : RecyclerView.Adapter<TaskAdapter.VH>() {

        class VH(val binding: ItemStudyTaskBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemStudyTaskBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val task = items[position]
            holder.binding.cbTaskCompleted.setOnCheckedChangeListener(null)
            holder.binding.cbTaskCompleted.isChecked = task.isCompleted
            holder.binding.tvTaskTitle.text = task.title

            if (task.isCompleted) {
                holder.binding.tvTaskTitle.paintFlags =
                    holder.binding.tvTaskTitle.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                holder.binding.tvTaskTitle.alpha = 0.55f
            } else {
                holder.binding.tvTaskTitle.paintFlags =
                    holder.binding.tvTaskTitle.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                holder.binding.tvTaskTitle.alpha = 1.0f
            }

            val statusLabel = if (task.isCompleted) "Done" else "Pending"
            holder.binding.tvTaskMeta.text =
                "${task.subjectTitle} • ${task.scheduleType} • $statusLabel • ${SecurityUtils.formatTimestamp(task.scheduledTimeMillis)}"

            holder.binding.cbTaskCompleted.setOnCheckedChangeListener { _, checked ->
                onToggle(task, checked)
            }
            holder.binding.root.setOnClickListener {
                onRescheduleReminder(task)
            }
            holder.binding.btnDeleteTask.setOnClickListener {
                onDelete(task)
            }
        }

        override fun getItemCount(): Int = items.size
    }
}