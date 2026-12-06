package com.cse489.studymononai.ui.student.home

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.FragmentHomeBinding
import com.cse489.studymononai.ui.student.MainActivity
import com.cse489.studymononai.ui.student.notes.QuickNotesActivity
import com.cse489.studymononai.ui.student.profile.ProfileFragment
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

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

        val user = auth.currentUser
        val firstName = user?.displayName?.split(" ")?.firstOrNull()
            ?: user?.email?.substringBefore("@")
            ?: "Student"
        binding.tvGreeting.text = "Hello, $firstName!"

        binding.btnHomeProfile.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragmentContainer, ProfileFragment())
                .addToBackStack(null)
                .commit()
        }

        binding.cardQuickSubjects.setOnClickListener {
            (activity as? MainActivity)?.navigateToTab(R.id.nav_subjects)
        }
        binding.cardQuickPdfs.setOnClickListener {
            (activity as? MainActivity)?.navigateToTab(R.id.nav_pdfs)
        }
        binding.cardQuickPlanner.setOnClickListener {
            (activity as? MainActivity)?.navigateToTab(R.id.nav_planner)
        }
        binding.cardQuickNewNote.setOnClickListener {
            startActivity(Intent(requireContext(), QuickNotesActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        loadCounts()
    }

    private fun loadCounts() {
        val uid = auth.currentUser?.uid ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val subjects = db.collection("subjects").whereEqualTo("userId", uid).get().await()
                val notes = db.collection("notes").whereEqualTo("userId", uid).get().await()
                val pdfs = db.collection("documents").whereEqualTo("uploaderUid", uid).get().await()

                if (_binding != null) {
                    binding.tvStatSubjects.text = subjects.size().toString()
                    binding.tvStatNotes.text = notes.size().toString()
                    binding.tvStatPdfs.text = pdfs.size().toString()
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