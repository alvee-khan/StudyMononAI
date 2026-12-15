package com.cse489.studymononai.ui.student.profile

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.cse489.studymononai.databinding.FragmentProfileBinding
import com.cse489.studymononai.ui.auth.AuthActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Locale

class ProfileFragment : Fragment() {

    private var _binding: FragmentProfileBinding? = null
    private val binding get() = _binding!!

    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentProfileBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val user = auth.currentUser
        val name = user?.displayName?.takeIf { it.isNotBlank() }
            ?: user?.email?.substringBefore("@")
            ?: "Student"

        binding.tvProfileName.text = name
        binding.tvProfileEmail.text = user?.email.orEmpty()
        binding.tvAvatarInitials.text = name.first().uppercaseChar().toString()
        binding.tvProfileUid.text = "Account Ref: ${user?.uid?.take(10)?.uppercase(Locale.US).orEmpty()}"

        binding.btnLogoutProfile.setOnClickListener {
            auth.signOut()
            startActivity(Intent(requireContext(), AuthActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            })
            requireActivity().finish()
        }

        loadActivityStats()
    }

    private fun loadActivityStats() {
        val uid = auth.currentUser?.uid ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                coroutineScope {
                    val subjectsDeferred = async {
                        db.collection("subjects").whereEqualTo("userId", uid).get().await().size()
                    }
                    val notesDeferred = async {
                        db.collection("notes").whereEqualTo("userId", uid).get().await().size()
                    }
                    val pdfsDeferred = async {
                        db.collection("documents").whereEqualTo("uploaderUid", uid).get().await().size()
                    }

                    val subjects = subjectsDeferred.await()
                    val notes = notesDeferred.await()
                    val pdfs = pdfsDeferred.await()

                    if (_binding != null) {
                        binding.tvProfileSummary.text =
                            "Active Workspace: $subjects Subjects • $notes Notes • $pdfs PDFs"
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