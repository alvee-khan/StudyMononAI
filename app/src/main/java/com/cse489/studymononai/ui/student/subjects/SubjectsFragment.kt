package com.cse489.studymononai.ui.student.subjects

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cse489.studymononai.databinding.BottomSheetAddSubjectBinding
import com.cse489.studymononai.databinding.FragmentSubjectsBinding
import com.cse489.studymononai.databinding.ItemSubjectBinding
import com.cse489.studymononai.model.SubjectItem
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class SubjectsFragment : Fragment() {

    private var _binding: FragmentSubjectsBinding? = null
    private val binding get() = _binding!!

    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }
    private val subjects = mutableListOf<SubjectItem>()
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

        adapter = SubjectAdapter(
            items = subjects,
            onClick = { item ->
                val intent = Intent(requireContext(), SubjectDetailActivity::class.java).apply {
                    putExtra("SUBJECT_ID", item.id)
                    putExtra("SUBJECT_TITLE", item.title)
                }
                startActivity(intent)
            },
            onDelete = { item -> confirmDeleteSubject(item) }
        )

        binding.rvSubjects.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSubjects.adapter = adapter

        binding.fabAddSubject.setOnClickListener { showAddSubjectSheet() }
    }

    override fun onResume() {
        super.onResume()
        loadSubjects()
    }

    private fun loadSubjects() {
        val uid = auth.currentUser?.uid ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val snap = db.collection("subjects")
                    .whereEqualTo("userId", uid)
                    .get()
                    .await()
                val loaded = snap.documents.mapNotNull { it.toObject(SubjectItem::class.java) }
                    .sortedByDescending { it.createdAt }
                subjects.clear()
                subjects.addAll(loaded)
                adapter.notifyDataSetChanged()
                binding.tvEmptySubjects.visibility = if (subjects.isEmpty()) View.VISIBLE else View.GONE
            } catch (e: Exception) {
                Toast.makeText(requireContext(), e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showAddSubjectSheet() {
        val uid = auth.currentUser?.uid ?: return
        val sheet = BottomSheetDialog(requireContext())
        val sheetBinding = BottomSheetAddSubjectBinding.inflate(layoutInflater)
        sheet.setContentView(sheetBinding.root)

        sheetBinding.btnSheetCreateSubject.setOnClickListener {
            val title = sheetBinding.etSheetSubjectTitle.text.toString().trim()
            val desc = sheetBinding.etSheetSubjectDesc.text.toString().trim()
            if (title.isEmpty()) {
                sheetBinding.etSheetSubjectTitle.error = "Subject title is required"
                return@setOnClickListener
            }

            val docRef = db.collection("subjects").document()
            val item = SubjectItem(
                id = docRef.id,
                userId = uid,
                title = title,
                description = desc.ifEmpty { "Study materials & notes" }
            )
            sheet.dismiss()
            viewLifecycleOwner.lifecycleScope.launch {
                docRef.set(item).await()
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
        private val onClick: (SubjectItem) -> Unit,
        private val onDelete: (SubjectItem) -> Unit
    ) : RecyclerView.Adapter<SubjectAdapter.VH>() {

        class VH(val binding: ItemSubjectBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemSubjectBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.binding.tvSubjectTitle.text = item.title
            holder.binding.tvSubjectDesc.text = item.description
            holder.binding.root.setOnClickListener { onClick(item) }
            holder.binding.btnDeleteSubject.setOnClickListener { onDelete(item) }
        }

        override fun getItemCount(): Int = items.size
    }
}