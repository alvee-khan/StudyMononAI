package com.cse489.studymononai.ui.student.planner

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Calendar

class PlannerFragment : Fragment() {

    private var _binding: FragmentPlannerBinding? = null
    private val binding get() = _binding!!

    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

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
                viewLifecycleOwner.lifecycleScope.launch {
                    db.collection("study_tasks").document(task.id)
                        .update("isCompleted", checked).await()
                }
            },
            onDelete = { task ->
                viewLifecycleOwner.lifecycleScope.launch {
                    ReminderScheduler.cancelReminder(requireContext(), task.id)
                    db.collection("study_tasks").document(task.id).delete().await()
                    loadTasks()
                }
            }
        )

        binding.rvStudyTasks.layoutManager = LinearLayoutManager(requireContext())
        binding.rvStudyTasks.adapter = adapter

        binding.chipGroupSchedule.setOnCheckedStateChangeListener { _, _ ->
            applyFilter()
        }

        binding.btnAddStudyTask.setOnClickListener {
            showCreateTaskSheet()
        }
    }

    override fun onResume() {
        super.onResume()
        loadTasks()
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

    private fun loadTasks() {
        val uid = auth.currentUser?.uid ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val snap = db.collection("study_tasks")
                    .whereEqualTo("userId", uid)
                    .get()
                    .await()
                allTasks.clear()
                allTasks.addAll(
                    snap.documents.mapNotNull { it.toObject(StudyTask::class.java) }
                        .sortedBy { it.scheduledTimeMillis }
                )
                applyFilter()
            } catch (e: Exception) {
                Toast.makeText(requireContext(), e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun applyFilter() {
        val filtered = when (binding.chipGroupSchedule.checkedChipId) {
            R.id.chipDailyTasks -> allTasks.filter { it.scheduleType == "DAILY" }
            R.id.chipWeeklyTasks -> allTasks.filter { it.scheduleType == "WEEKLY" }
            else -> allTasks
        }
        displayedTasks.clear()
        displayedTasks.addAll(filtered)
        adapter.notifyDataSetChanged()
        binding.tvEmptyPlanner.visibility = if (displayedTasks.isEmpty()) View.VISIBLE else View.GONE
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
                sheetBinding.etSheetTaskTitle.error = "Enter a session title"
                return@setOnClickListener
            }
            val subject = sheetBinding.etSheetTaskSubject.text.toString().trim().ifEmpty { "General" }
            val type = if (sheetBinding.chipGroupTaskFreq.checkedChipId == R.id.chipFreqWeekly) "WEEKLY" else "DAILY"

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
            viewLifecycleOwner.lifecycleScope.launch {
                docRef.set(task).await()
                ReminderScheduler.scheduleReminder(
                    requireContext(),
                    task.id,
                    task.title,
                    task.subjectTitle,
                    task.scheduledTimeMillis
                )
                Toast.makeText(requireContext(), "Study session & notification scheduled!", Toast.LENGTH_SHORT).show()
                loadTasks()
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
            holder.binding.tvTaskMeta.text =
                "${task.subjectTitle} • ${task.scheduleType} • ${SecurityUtils.formatTimestamp(task.scheduledTimeMillis)}"
            holder.binding.cbTaskCompleted.setOnCheckedChangeListener { _, checked -> onToggle(task, checked) }
            holder.binding.btnDeleteTask.setOnClickListener { onDelete(task) }
        }

        override fun getItemCount(): Int = items.size
    }
}