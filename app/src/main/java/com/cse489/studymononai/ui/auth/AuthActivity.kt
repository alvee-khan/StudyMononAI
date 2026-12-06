package com.cse489.studymononai.ui.auth

import android.content.Intent
import android.os.Bundle
import android.util.Patterns
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.cse489.studymononai.BuildConfig
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.ActivityAuthBinding
import com.cse489.studymononai.model.UserProfile
import com.cse489.studymononai.ui.admin.AdminDashboardActivity
import com.cse489.studymononai.ui.student.MainActivity
import com.cse489.studymononai.utils.SecurityUtils
import com.cse489.studymononai.utils.UiUtils
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class AuthActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAuthBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private var isRegisterMode = false
    private var isAdminMode = false
    private var unverifiedUserCache: FirebaseUser? = null

    private val googleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(ApiException::class.java)
            val idToken = account.idToken
            if (idToken != null) {
                firebaseAuthWithGoogle(idToken)
            } else {
                setLoading(false)
                showMessage("Google Sign-In failed: missing token.")
            }
        } catch (e: ApiException) {
            setLoading(false)
            showMessage("Google Sign-In cancelled or failed (${e.statusCode}).")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAuthBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiUtils.applyFullSystemBarInsets(binding.root)

        val noticeTitle = intent.getStringExtra("AUTH_NOTICE_TITLE")
        val noticeBody = intent.getStringExtra("AUTH_NOTICE_BODY")
        if (!noticeBody.isNullOrBlank()) {
            AlertDialog.Builder(this)
                .setTitle(noticeTitle ?: "Access Denied")
                .setMessage(noticeBody)
                .setPositiveButton("OK", null)
                .show()
        }

        setupClicks()
        updateUiMode()
    }

    private fun setupClicks() {
        binding.btnAdminCorner.setOnClickListener {
            isAdminMode = !isAdminMode
            if (isAdminMode) {
                isRegisterMode = false
            }
            binding.tvResendVerification.visibility = View.GONE
            updateUiMode()
        }

        binding.tabLogin.setOnClickListener {
            isRegisterMode = false
            updateUiMode()
        }

        binding.tabRegister.setOnClickListener {
            isRegisterMode = true
            updateUiMode()
        }

        binding.btnPrimaryAction.setOnClickListener {
            if (isAdminMode) {
                handleAdminLogin()
            } else if (isRegisterMode) {
                handleRegister()
            } else {
                handleStudentLogin()
            }
        }

        binding.btnGoogleSignIn.setOnClickListener {
            launchGoogleSignIn()
        }

        binding.tvForgotPassword.setOnClickListener {
            handleForgotPassword()
        }

        binding.tvResendVerification.setOnClickListener {
            resendVerificationEmail()
        }
    }

    private fun updateUiMode() {
        if (isAdminMode) {
            binding.tvModeBadge.visibility = View.VISIBLE
            binding.tabRow.visibility = View.GONE
            binding.tilFullName.visibility = View.GONE
            binding.helperRow.visibility = View.GONE
            binding.btnPrimaryAction.text = "Admin Login"
            binding.btnAdminCorner.alpha = 1.0f
            return
        }

        binding.tvModeBadge.visibility = View.GONE
        binding.tabRow.visibility = View.VISIBLE
        binding.btnAdminCorner.alpha = 0.65f

        if (isRegisterMode) {
            binding.tabRegister.setBackgroundResource(R.drawable.bg_gradient_primary)
            binding.tabRegister.setTextColor(ContextCompat.getColor(this, R.color.white))
            binding.tabLogin.background = null
            binding.tabLogin.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))

            binding.tilFullName.visibility = View.VISIBLE
            binding.helperRow.visibility = View.GONE
            binding.btnPrimaryAction.text = "Create Account"
        } else {
            binding.tabLogin.setBackgroundResource(R.drawable.bg_gradient_primary)
            binding.tabLogin.setTextColor(ContextCompat.getColor(this, R.color.white))
            binding.tabRegister.background = null
            binding.tabRegister.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))

            binding.tilFullName.visibility = View.GONE
            binding.helperRow.visibility = View.VISIBLE
            binding.btnPrimaryAction.text = "Login"
        }
    }

    private fun handleRegister() {
        val name = binding.etFullName.text?.toString()?.trim().orEmpty()
        val email = binding.etEmail.text?.toString()?.trim().orEmpty()
        val password = binding.etPassword.text?.toString().orEmpty()

        if (name.length < 2) {
            binding.tilFullName.error = "Enter your full name"
            return
        }
        binding.tilFullName.error = null

        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            binding.tilEmail.error = "Enter a valid email address"
            return
        }
        binding.tilEmail.error = null

        if (password.length < 6) {
            binding.tilPassword.error = "Password must be at least 6 characters"
            return
        }
        binding.tilPassword.error = null

        setLoading(true)
        lifecycleScope.launch {
            try {
                val result = auth.createUserWithEmailAndPassword(email, password).await()
                val user = result.user ?: throw IllegalStateException("Account creation failed.")

                val profileUpdates = UserProfileChangeRequest.Builder()
                    .setDisplayName(name)
                    .build()
                user.updateProfile(profileUpdates).await()
                user.sendEmailVerification().await()

                val role = if (SecurityUtils.isAdminEmail(email)) "ADMIN" else "STUDENT"
                val userProfile = UserProfile(
                    uid = user.uid,
                    fullName = name,
                    email = email.lowercase(),
                    role = role
                )
                db.collection("users").document(user.uid).set(userProfile).await()

                auth.signOut()
                setLoading(false)

                isRegisterMode = false
                updateUiMode()
                AlertDialog.Builder(this@AuthActivity)
                    .setTitle("Verify Your Email")
                    .setMessage("A verification link has been sent to $email. Please open your inbox and verify your email before logging in.")
                    .setPositiveButton("OK", null)
                    .show()
            } catch (e: Exception) {
                setLoading(false)
                showMessage(e.localizedMessage ?: "Registration failed.")
            }
        }
    }

    private fun handleStudentLogin() {
        val email = binding.etEmail.text?.toString()?.trim().orEmpty()
        val password = binding.etPassword.text?.toString().orEmpty()

        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            binding.tilEmail.error = "Enter a valid email address"
            return
        }
        binding.tilEmail.error = null

        if (password.isEmpty()) {
            binding.tilPassword.error = "Enter your password"
            return
        }
        binding.tilPassword.error = null

        if (SecurityUtils.isAdminEmail(email)) {
            showMessage("Use the top-right admin icon for administrator login.")
            return
        }

        setLoading(true)
        lifecycleScope.launch {
            try {
                val result = auth.signInWithEmailAndPassword(email, password).await()
                val user = result.user ?: throw IllegalStateException("Login failed.")
                user.reload().await()

                if (!user.isEmailVerified) {
                    unverifiedUserCache = user
                    binding.tvResendVerification.visibility = View.VISIBLE
                    auth.signOut()
                    setLoading(false)
                    showMessage("Please verify your email address first. Check your inbox.")
                    return@launch
                }

                verifyAccessAndProceed(user, isAdminLogin = false)
            } catch (e: Exception) {
                setLoading(false)
                showMessage(e.localizedMessage ?: "Login failed.")
            }
        }
    }

    private fun handleAdminLogin() {
        val email = binding.etEmail.text?.toString()?.trim().orEmpty()
        val password = binding.etPassword.text?.toString().orEmpty()

        if (!SecurityUtils.isAdminEmail(email)) {
            showMessage("Unauthorized administrator email.")
            return
        }
        if (password.isEmpty()) {
            binding.tilPassword.error = "Enter your password"
            return
        }
        binding.tilPassword.error = null

        setLoading(true)
        lifecycleScope.launch {
            try {
                val result = auth.signInWithEmailAndPassword(email, password).await()
                val user = result.user ?: throw IllegalStateException("Admin login failed.")
                user.reload().await()

                if (!user.isEmailVerified) {
                    unverifiedUserCache = user
                    binding.tvResendVerification.visibility = View.VISIBLE
                    binding.helperRow.visibility = View.VISIBLE
                    auth.signOut()
                    setLoading(false)
                    showMessage("Verify your admin email via the link sent to your inbox.")
                    return@launch
                }

                verifyAccessAndProceed(user, isAdminLogin = true)
            } catch (e: Exception) {
                setLoading(false)
                showMessage(e.localizedMessage ?: "Admin authentication failed.")
            }
        }
    }

    private fun launchGoogleSignIn() {
        val webClientId = BuildConfig.GOOGLE_WEB_CLIENT_ID
        if (webClientId.isBlank()) {
            showMessage("Missing GOOGLE_WEB_CLIENT_ID in local.properties")
            return
        }
        setLoading(true)
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(webClientId)
            .requestEmail()
            .build()
        val client = GoogleSignIn.getClient(this, gso)
        client.signOut().addOnCompleteListener {
            googleLauncher.launch(client.signInIntent)
        }
    }

    private fun firebaseAuthWithGoogle(idToken: String) {
        lifecycleScope.launch {
            try {
                val credential = GoogleAuthProvider.getCredential(idToken, null)
                val result = auth.signInWithCredential(credential).await()
                val user = result.user ?: throw IllegalStateException("Google auth failed.")
                val email = user.email.orEmpty()

                if (isAdminMode && !SecurityUtils.isAdminEmail(email)) {
                    auth.signOut()
                    setLoading(false)
                    showMessage("This Google account is not authorized for Admin access.")
                    return@launch
                }

                verifyAccessAndProceed(user, isAdminLogin = isAdminMode || SecurityUtils.isAdminEmail(email))
            } catch (e: Exception) {
                setLoading(false)
                showMessage(e.localizedMessage ?: "Google Sign-In failed.")
            }
        }
    }

    private suspend fun verifyAccessAndProceed(user: FirebaseUser, isAdminLogin: Boolean) {
        val docRef = db.collection("users").document(user.uid)
        val snapshot = docRef.get().await()

        val email = user.email.orEmpty().lowercase()
        val displayName = user.displayName?.takeIf { it.isNotBlank() }
            ?: email.substringBefore("@")

        if (!snapshot.exists()) {
            val newProfile = UserProfile(
                uid = user.uid,
                fullName = displayName,
                email = email,
                role = if (isAdminLogin) "ADMIN" else "STUDENT"
            )
            docRef.set(newProfile).await()
        } else if (isAdminLogin) {
            docRef.set(mapOf("role" to "ADMIN"), SetOptions.merge()).await()
        }

        val latestDoc = docRef.get().await()
        val isBlocked = latestDoc.getBoolean("isBlocked")
            ?: latestDoc.getBoolean("blocked")
            ?: false
        val restrictedUntil = latestDoc.getLong("restrictedUntil") ?: 0L

        setLoading(false)

        if (!isAdminLogin) {
            if (isBlocked) {
                auth.signOut()
                AlertDialog.Builder(this)
                    .setTitle("Account Blocked")
                    .setMessage("Your account has been permanently blocked by the administrator.")
                    .setPositiveButton("OK", null)
                    .show()
                return
            }
            if (restrictedUntil > System.currentTimeMillis()) {
                auth.signOut()
                val untilText = SecurityUtils.formatTimestamp(restrictedUntil)
                AlertDialog.Builder(this)
                    .setTitle("Account Restricted")
                    .setMessage("Your access is temporarily restricted until $untilText.")
                    .setPositiveButton("OK", null)
                    .show()
                return
            }
        }

        if (isAdminLogin) {
            startActivity(Intent(this, AdminDashboardActivity::class.java))
        } else {
            startActivity(Intent(this, MainActivity::class.java))
        }
        finish()
    }

    private fun handleForgotPassword() {
        val email = binding.etEmail.text?.toString()?.trim().orEmpty()
        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            binding.tilEmail.error = "Enter your email above to reset password"
            return
        }
        binding.tilEmail.error = null
        setLoading(true)
        auth.sendPasswordResetEmail(email)
            .addOnSuccessListener {
                setLoading(false)
                showMessage("Password reset link sent to $email.")
            }
            .addOnFailureListener { e ->
                setLoading(false)
                showMessage(e.localizedMessage ?: "Could not send reset email.")
            }
    }

    private fun resendVerificationEmail() {
        val user = unverifiedUserCache ?: return
        setLoading(true)
        user.sendEmailVerification()
            .addOnSuccessListener {
                setLoading(false)
                showMessage("Verification link re-sent to ${user.email}.")
            }
            .addOnFailureListener { e ->
                setLoading(false)
                showMessage(e.localizedMessage ?: "Failed to resend email.")
            }
    }

    private fun setLoading(loading: Boolean) {
        binding.progressBar.visibility = if (loading) View.VISIBLE else View.GONE
        binding.btnPrimaryAction.isEnabled = !loading
        binding.btnGoogleSignIn.isEnabled = !loading
    }

    private fun showMessage(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }
}