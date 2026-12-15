package com.cse489.studymononai.ui.student.subjects

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.BottomSheetAddSubjectBinding
import com.cse489.studymononai.databinding.BottomSheetShareSubjectBinding
import com.cse489.studymononai.databinding.FragmentSubjectsBinding
import com.cse489.studymononai.databinding.ItemSubjectBinding
import com.cse489.studymononai.model.SubjectItem
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Locale

class SubjectsFragment : Fragment() {

    private var _binding: FragmentSubjectsBinding? = null
    private val binding get() = _binding!!

    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private val allAccessibleSubjects = mutableListOf<SubjectItem>()
    private val displayedSubjects = mutableListOf<SubjectItem>()
    private lateinit var adapter: SubjectAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSubjectsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val currentUid = auth.currentUser?.uid.orEmpty()
        adapter = SubjectAdapter(
            items = displayedSubjects,
            currentUid = currentUid,
            onClick = { item ->
                val intent = Intent(requireContext(), SubjectDetailActivity::class.java).apply {
                    putExtra("SUBJECT_ID", item.id)
                    putExtra("SUBJECT_TITLE", item.title)
                }
                startActivity(intent)
            },
            onShareEdit = { item -> showShareSubjectSheet(item) },
            onDelete = { item -> confirmDeleteSubject(item) }
        )

        binding.rvSubjects.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSubjects.adapter = adapter

        binding.chipGroupSubjectFilter.setOnCheckedStateChangeListener { _, _ ->
            applyFilter()
        }

        binding.fabAddSubject.setOnClickListener { showAddSubjectSheet() }
    }

    override fun onResume() {
        super.onResume()
        loadSubjects()
    }

    private fun loadSubjects() {
        val user = auth.currentUser ?: return
        val uid = user.uid
        val myEmail = user.email.orEmpty().trim().lowercase(Locale.US)

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val snap = db.collection("subjects").get().await()
                val accessible = snap.documents
                    .mapNotNull { it.toObject(SubjectItem::class.java) }
                    .filter { sub ->
                        sub.userId == uid ||
                                sub.visibility == "PUBLIC" ||
                                (sub.visibility == "SHARED" && sub.allowedEmails.any {
                                    it.trim().lowercase(Locale.US) == myEmail
                                })
                    }
                    .sortedByDescending { it.createdAt }

                allAccessibleSubjects.clear()
                allAccessibleSubjects.addAll(accessible)
                applyFilter()
            } catch (e: Exception) {
                Toast.makeText(requireContext(), e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun applyFilter() {
        val uid = auth.currentUser?.uid.orEmpty()
        val myEmail = auth.currentUser?.email.orEmpty().trim().lowercase(Locale.US)

        val filtered = when (binding.chipGroupSubjectFilter.checkedChipId) {
            R.id.chipSubMine -> allAccessibleSubjects.filter { it.userId == uid }
            R.id.chipSubPublic -> allAccessibleSubjects.filter { it.visibility == "PUBLIC" }
            R.id.chipSubShared -> allAccessibleSubjects.filter {
                it.userId != uid && subjectIsSharedWith(it, myEmail)
            }
            else -> allAccessibleSubjects
        }

        displayedSubjects.clear()
        displayedSubjects.addAll(filtered)
        adapter.notifyDataSetChanged()
        binding.tvEmptySubjects.visibility =
            if (displayedSubjects.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun subjectIsSharedWith(sub: SubjectItem, email: String): Boolean =
        sub.visibility == "SHARED" && sub.allowedEmails.any {
            it.trim().lowercase(Locale.US) == email
        }

    private fun showAddSubjectSheet() {
        val user = auth.currentUser ?: return
        val sheet = BottomSheetDialog(requireContext())
        val sheetBinding = BottomSheetAddSubjectBinding.inflate(layoutInflater)
        sheet.setContentView(sheetBinding.root)

        sheetBinding.chipGroupSubjectVisibility.setOnCheckedStateChangeListener { _, checkedIds ->
            sheetBinding.tilSheetSubjectAllowedEmails.visibility =
                if (checkedIds.firstOrNull() == R.id.chipSubVisShared) View.VISIBLE else View.GONE
        }

        sheetBinding.btnSheetCreateSubject.setOnClickListener {
            val title = sheetBinding.etSheetSubjectTitle.text.toString().trim()
            val desc = sheetBinding.etSheetSubjectDesc.text.toString().trim()
            if (title.isEmpty()) {
                sheetBinding.etSheetSubjectTitle.error = "Subject title is required"
                return@setOnClickListener
            }

            val visibility = when (sheetBinding.chipGroupSubjectVisibility.checkedChipId) {
                R.id.chipSubVisPublic -> "PUBLIC"
                R.id.chipSubVisShared -> "SHARED"
                else -> "PRIVATE"
            }
            val allowedEmails = if (visibility == "SHARED") {
                sheetBinding.etSheetSubjectAllowedEmails.text.toString()
                    .split(",")
                    .map { it.trim().lowercase(Locale.US) }
                    .filter { it.isNotEmpty() }
            } else {
                emptyList()
            }

            val docRef = db.collection("subjects").document()
            val ownerName = user.displayName?.takeIf { it.isNotBlank() }
                ?: user.email?.substringBefore("@")
                ?: "Student"

            val item = SubjectItem(
                id = docRef.id,
                userId = user.uid,
                ownerName = ownerName,
                ownerEmail = user.email.orEmpty().lowercase(Locale.US),
                title = title,
                description = desc.ifEmpty { "Study materials & notes" },
                visibility = visibility,
                allowedEmails = allowedEmails
            )
            sheet.dismiss()
            viewLifecycleOwner.lifecycleScope.launch {
                docRef.set(item).await()
                loadSubjects()
            }
        }

        sheet.show()
    }

    private fun showShareSubjectSheet(subject: SubjectItem) {
        val sheet = BottomSheetDialog(requireContext())
        val sheetBinding = BottomSheetShareSubjectBinding.inflate(layoutInflater)
        sheet.setContentView(sheetBinding.root)

        sheetBinding.tvShareSubjectHeading.text = "Share: ${subject.title}"
        sheetBinding.tvSharePackageSummary.text =
            "Bundles ${subject.topicCount} topic(s) & ${subject.noteCount} note(s) inside this subject."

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
            viewLifecycleOwner.lifecycleScope.launch {
                db.collection("subjects").document(subject.id)
                    .update(
                        mapOf(
                            "visibility" to newVis,
                            "allowedEmails" to newEmails
                        )
                    )
                    .await()
                Toast.makeText(
                    requireContext(),
                    "Subject package permissions updated ($newVis)",
                    Toast.LENGTH_SHORT
                ).show()
                loadSubjects()
            }
        }

        sheet.show()
    }

    private fun confirmDeleteSubject(item: SubjectItem) {
        AlertDialog.Builder(requireContext())
            .setTitle("Delete ${item.title}?")
            .setMessage("This will remove the subject from your list.")
            .setPositiveButton("Delete") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    db.collection("subjects").document(item.id).delete().await()
                    loadSubjects()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private class SubjectAdapter(
        private val items: List<SubjectItem>,
        private val currentUid: String,
        private val onClick: (SubjectItem) -> Unit,
        private val onShareEdit: (SubjectItem) -> Unit,
        private val onDelete: (SubjectItem) -> Unit
    ) : RecyclerView.Adapter<SubjectAdapter.VH>() {

        class VH(val binding: ItemSubjectBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemSubjectBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            val ctx = holder.binding.root.context
            val isOwner = item.userId == currentUid

            holder.binding.tvSubjectTitle.text = item.title
            holder.binding.tvSubjectDesc.text = item.description
            holder.binding.tvSubjectVisibilityPill.text = item.visibility

            val (pillTextCol, pillBgCol) = when (item.visibility) {
                "PUBLIC" -> R.color.status_success to R.color.status_success_bg
                "SHARED" -> R.color.status_warning to R.color.status_warning_bg
                else -> R.color.primary_indigo to null
            }
            holder.binding.tvSubjectVisibilityPill.setTextColor(
                ContextCompat.getColor(ctx, pillTextCol)
            )
            ViewCompat.setBackgroundTintList(
                holder.binding.tvSubjectVisibilityPill,
                pillBgCol?.let { ColorStateList.valueOf(ContextCompat.getColor(ctx, it)) }
            )

            val ownerLabel = if (isOwner) {
                "by You"
            } else {
                "Shared by ${item.ownerName.ifEmpty { item.ownerEmail.ifEmpty { "Student" } }}"
            }
            holder.binding.tvSubjectPackageMeta.text =
                "Package: ${item.topicCount} Topics • ${item.noteCount} Notes • $ownerLabel"

            holder.binding.btnShareSubject.visibility = if (isOwner) View.VISIBLE else View.GONE
            holder.binding.btnDeleteSubject.visibility = if (isOwner) View.VISIBLE else View.GONE

            holder.binding.root.setOnClickListener { onClick(item) }
            holder.binding.btnShareSubject.setOnClickListener { onShareEdit(item) }
            holder.binding.btnDeleteSubject.setOnClickListener { onDelete(item) }
        }

        override fun getItemCount(): Int = items.size
    }
}