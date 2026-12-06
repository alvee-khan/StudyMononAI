package com.cse489.studymononai.ui.student

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.ActivityMainBinding
import com.cse489.studymononai.ui.auth.AuthActivity
import com.cse489.studymononai.ui.student.home.HomeFragment
import com.cse489.studymononai.ui.student.pdfs.PdfLibraryFragment
import com.cse489.studymononai.ui.student.planner.PlannerFragment
import com.cse489.studymononai.ui.student.search.SearchFragment
import com.cse489.studymononai.ui.student.subjects.SubjectsFragment
import com.cse489.studymononai.utils.SecurityUtils
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }
    private var accountGuardListener: ListenerRegistration? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.fragmentContainer) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(insets.left, insets.top, insets.right, 0)
            WindowInsetsCompat.CONSUMED
        }

        if (savedInstanceState == null) {
            switchTab(HomeFragment())
        }

        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> switchTab(HomeFragment())
                R.id.nav_subjects -> switchTab(SubjectsFragment())
                R.id.nav_pdfs -> switchTab(PdfLibraryFragment())
                R.id.nav_planner -> switchTab(PlannerFragment())
                R.id.nav_search -> switchTab(SearchFragment())
            }
            true
        }
    }

    override fun onStart() {
        super.onStart()
        val uid = auth.currentUser?.uid ?: return
        accountGuardListener = db.collection("users").document(uid)
            .addSnapshotListener { doc, _ ->
                if (doc == null || !doc.exists()) return@addSnapshotListener
                val isBlocked = doc.getBoolean("isBlocked")
                    ?: doc.getBoolean("blocked")
                    ?: false
                val restrictedUntil = doc.getLong("restrictedUntil") ?: 0L

                if (isBlocked) {
                    kickToAuth(
                        "Account Blocked",
                        "Your account has been permanently blocked by the administrator."
                    )
                } else if (restrictedUntil > System.currentTimeMillis()) {
                    val untilText = SecurityUtils.formatTimestamp(restrictedUntil)
                    kickToAuth(
                        "Account Restricted",
                        "Your access is temporarily restricted until $untilText."
                    )
                }
            }
    }

    override fun onStop() {
        super.onStop()
        accountGuardListener?.remove()
        accountGuardListener = null
    }

    private fun kickToAuth(title: String, body: String) {
        accountGuardListener?.remove()
        accountGuardListener = null
        auth.signOut()
        startActivity(Intent(this, AuthActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra("AUTH_NOTICE_TITLE", title)
            putExtra("AUTH_NOTICE_BODY", body)
        })
        finish()
    }

    fun navigateToTab(menuItemId: Int) {
        binding.bottomNav.selectedItemId = menuItemId
    }

    private fun switchTab(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, fragment)
            .commit()
    }
}