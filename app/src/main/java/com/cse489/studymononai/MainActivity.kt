package com.cse489.studymononai.ui.student

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.ActivityMainBinding
import com.cse489.studymononai.ui.auth.AuthActivity
import com.cse489.studymononai.ui.student.home.HomeFragment
import com.cse489.studymononai.ui.student.pdfs.PdfLibraryFragment
import com.cse489.studymononai.ui.student.planner.PlannerFragment
import com.cse489.studymononai.ui.student.profile.ProfileFragment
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

    private var homeFragment: HomeFragment? = null
    private var subjectsFragment: SubjectsFragment? = null
    private var pdfLibraryFragment: PdfLibraryFragment? = null
    private var plannerFragment: PlannerFragment? = null
    private var activeTabFragment: Fragment? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupWindowInsets()
        restoreOrInitInitialTab(savedInstanceState)

        supportFragmentManager.addOnBackStackChangedListener {
            if (supportFragmentManager.backStackEntryCount == 0) {
                updateHeaderForTab(binding.bottomNav.selectedItemId)
            }
        }

        binding.btnGlobalSearch.setOnClickListener {
            openSearch()
        }

        binding.btnGlobalProfile.setOnClickListener {
            openProfile()
        }

        binding.bottomNav.setOnItemSelectedListener { item ->
            supportFragmentManager.popBackStack("overlay", FragmentManager.POP_BACK_STACK_INCLUSIVE)
            updateHeaderForTab(item.itemId)

            when (item.itemId) {
                R.id.nav_home -> {
                    val target = homeFragment ?: HomeFragment().also { homeFragment = it }
                    switchTab(target, "home")
                }
                R.id.nav_subjects -> {
                    val target = subjectsFragment ?: SubjectsFragment().also { subjectsFragment = it }
                    switchTab(target, "subjects")
                }
                R.id.nav_pdfs -> {
                    val target = pdfLibraryFragment ?: PdfLibraryFragment().also { pdfLibraryFragment = it }
                    switchTab(target, "pdfs")
                }
                R.id.nav_planner -> {
                    val target = plannerFragment ?: PlannerFragment().also { plannerFragment = it }
                    switchTab(target, "planner")
                }
            }
            true
        }

        handleDeepLinkIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLinkIntent(intent)
    }

    private fun handleDeepLinkIntent(targetIntent: Intent?) {
        if (targetIntent?.getStringExtra("OPEN_TAB") == "PLANNER") {
            binding.bottomNav.selectedItemId = R.id.nav_planner
        }
    }

    private fun setupWindowInsets() {
        val initialTopPadding = binding.topGlobalBar.paddingTop
        val initialBottomPadding = binding.bottomNav.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.topGlobalBar.updatePadding(top = initialTopPadding + insets.top)
            binding.bottomNav.updatePadding(bottom = initialBottomPadding + insets.bottom)
            windowInsets
        }
    }

    private fun restoreOrInitInitialTab(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) {
            val initial = HomeFragment().also { homeFragment = it }
            supportFragmentManager.beginTransaction()
                .add(R.id.fragmentContainer, initial, "home")
                .commit()
            activeTabFragment = initial
            updateHeaderForTab(R.id.nav_home)
        } else {
            homeFragment = supportFragmentManager.findFragmentByTag("home") as? HomeFragment
            subjectsFragment = supportFragmentManager.findFragmentByTag("subjects") as? SubjectsFragment
            pdfLibraryFragment = supportFragmentManager.findFragmentByTag("pdfs") as? PdfLibraryFragment
            plannerFragment = supportFragmentManager.findFragmentByTag("planner") as? PlannerFragment

            activeTabFragment = listOfNotNull(homeFragment, subjectsFragment, pdfLibraryFragment, plannerFragment)
                .firstOrNull { it.isAdded && !it.isHidden }
            updateHeaderForTab(binding.bottomNav.selectedItemId)
        }
    }

    private fun currentGreetingTitle(): String {
        val user = auth.currentUser
        val firstName = user?.displayName
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.substringBefore(" ")
            ?: user?.email
                ?.substringBefore("@")
                ?.substringBefore(".")
                ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
                ?.takeIf { it.isNotBlank() }
            ?: "Student"
        return "Hello, $firstName!"
    }

    private fun updateHeaderForTab(menuItemId: Int) {
        when (menuItemId) {
            R.id.nav_subjects -> {
                binding.tvGlobalHeaderTitle.text = "Subjects & Packages"
                binding.tvGlobalHeaderSubtitle.visibility = View.GONE
            }
            R.id.nav_pdfs -> {
                binding.tvGlobalHeaderTitle.text = "PDF Library"
                binding.tvGlobalHeaderSubtitle.visibility = View.GONE
            }
            R.id.nav_planner -> {
                binding.tvGlobalHeaderTitle.text = "Study Planner"
                binding.tvGlobalHeaderSubtitle.visibility = View.GONE
            }
            else -> {
                binding.tvGlobalHeaderTitle.text = currentGreetingTitle()
                binding.tvGlobalHeaderSubtitle.text = "What are we learning today?"
                binding.tvGlobalHeaderSubtitle.visibility = View.VISIBLE
            }
        }
    }

    private fun switchTab(target: Fragment, tag: String) {
        if (activeTabFragment === target) return
        val transaction = supportFragmentManager.beginTransaction()
        activeTabFragment?.let { transaction.hide(it) }
        if (target.isAdded) {
            transaction.show(target)
        } else {
            transaction.add(R.id.fragmentContainer, target, tag)
        }
        transaction.commit()
        activeTabFragment = target
    }

    private fun openOverlayScreen(fragment: Fragment, title: String) {
        supportFragmentManager.popBackStack("overlay", FragmentManager.POP_BACK_STACK_INCLUSIVE)
        binding.tvGlobalHeaderTitle.text = title
        binding.tvGlobalHeaderSubtitle.visibility = View.GONE
        supportFragmentManager.beginTransaction()
            .apply { activeTabFragment?.let { hide(it) } }
            .add(R.id.fragmentContainer, fragment, "overlay_fragment")
            .addToBackStack("overlay")
            .commit()
    }

    override fun onStart() {
        super.onStart()
        if (binding.bottomNav.selectedItemId == R.id.nav_home &&
            supportFragmentManager.backStackEntryCount == 0
        ) {
            binding.tvGlobalHeaderTitle.text = currentGreetingTitle()
        }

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

    fun openSearch() {
        openOverlayScreen(SearchFragment(), "Search")
    }

    fun openProfile() {
        openOverlayScreen(ProfileFragment(), "Profile")
    }

    fun navigateToTab(menuItemId: Int) {
        binding.bottomNav.selectedItemId = menuItemId
    }
}