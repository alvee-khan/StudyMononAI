package com.cse489.studymononai.ui.auth

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.util.Patterns
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.cse489.studymononai.BuildConfig
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.ActivityAuthBinding
import com.cse489.studymononai.databinding.DialogModernNoticeBinding
import com.cse489.studymononai.model.UserProfile
import com.cse489.studymononai.ui.admin.AdminDashboardActivity
import com.cse489.studymononai.ui.student.MainActivity
import com.cse489.studymononai.utils.SecurityUtils
import com.cse489.studymononai.utils.UiUtils
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class AuthActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAuthBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private val googleSignInClient: GoogleSignInClient? by lazy {
        val webClientId = BuildConfig.GOOGLE_WEB_CLIENT_ID
        if (webClientId.isBlank()) {
            null
        } else {
            val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestIdToken(webClientId)
                .requestEmail()
                .build()
            GoogleSignIn.getClient(this, gso)
        }
    }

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
            val resolvedTitle = noticeTitle ?: "Access Denied"
            val badge = when {
                resolvedTitle.contains("Blocked", ignoreCase = true) -> "ACCOUNT BLOCKED"
                resolvedTitle.contains("Restricted", ignoreCase = true) -> "TEMPORARILY RESTRICTED"
                else -> "ACCESS NOTICE"
            }
            showModernNoticeDialog(
                title = resolvedTitle,
                message = noticeBody,
                badgeText = badge,
                buttonText = "Understood",
                isDanger = true
            )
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
            clearFormFields()
            updateUiMode()
        }

        binding.tabLogin.setOnClickListener {
            if (!isRegisterMode) return@setOnClickListener
            isRegisterMode = false
            clearFormFields()
            updateUiMode()
        }

        binding.tabRegister.setOnClickListener {
            if (isRegisterMode) return@setOnClickListener
            isRegisterMode = true
            clearFormFields()
            updateUiMode()
        }

        binding.btnPrimaryAction.setOnClickListener {
            hideKeyboard()
            when {
                isAdminMode -> handleAdminLogin()
                isRegisterMode -> handleRegister()
                else -> handleStudentLogin()
            }
        }

        binding.btnGoogleSignIn.setOnClickListener {
            hideKeyboard()
            launchGoogleSignIn()
        }

        binding.tvForgotPassword.setOnClickListener {
            hideKeyboard()
            handleForgotPassword()
        }

        binding.tvResendVerification.setOnClickListener {
            resendVerificationEmail()
        }
    }

    private fun clearFormFields() {
        hideKeyboard()
        currentFocus?.clearFocus()
        binding.etFullName.setText("")
        binding.etEmail.setText("")
        binding.etPassword.setText("")
        binding.tilFullName.error = null
        binding.tilEmail.error = null
        binding.tilPassword.error = null
        binding.tvResendVerification.visibility = View.GONE
    }

    private fun updateUiMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val autofillMode = if (isRegisterMode) {
                View.IMPORTANT_FOR_AUTOFILL_NO
            } else {
                View.IMPORTANT_FOR_AUTOFILL_YES
            }
            binding.etEmail.importantForAutofill = autofillMode
            binding.etPassword.importantForAutofill = autofillMode
        }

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

        setLoading(true, "Creating account...")
        lifecycleScope.launch {
            try {
                val result = auth.createUserWithEmailAndPassword(email, password).await()
                val user = result.user ?: throw IllegalStateException("Account creation failed.")

                val role = if (SecurityUtils.isAdminEmail(email)) "ADMIN" else "STUDENT"
                val userProfile = UserProfile(
                    uid = user.uid,
                    fullName = name,
                    email = email.lowercase(),
                    role = role
                )
                val profileUpdates = UserProfileChangeRequest.Builder()
                    .setDisplayName(name)
                    .build()

                coroutineScope {
                    awaitAll(
                        async { user.updateProfile(profileUpdates).await() },
                        async { user.sendEmailVerification().await() },
                        async { db.collection("users").document(user.uid).set(userProfile).await() }
                    )
                }

                auth.signOut()
                setLoading(false)

                isRegisterMode = false
                clearFormFields()
                updateUiMode()
                showModernNoticeDialog(
                    title = "Verify Your Email",
                    message = "A verification link has been sent to $email. Please open your inbox and verify your email before logging in.",
                    badgeText = "EMAIL VERIFICATION",
                    buttonText = "Got It",
                    isDanger = false
                )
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

        setLoading(true, "Signing in...")
        lifecycleScope.launch {
            try {
                val result = auth.signInWithEmailAndPassword(email, password).await()
                val user = result.user ?: throw IllegalStateException("Login failed.")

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

        setLoading(true, "Signing in...")
        lifecycleScope.launch {
            try {
                val result = auth.signInWithEmailAndPassword(email, password).await()
                val user = result.user ?: throw IllegalStateException("Admin login failed.")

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
        val client = googleSignInClient
        if (client == null) {
            showMessage("Missing GOOGLE_WEB_CLIENT_ID in local.properties")
            return
        }
        setLoading(true)
        googleLauncher.launch(client.signInIntent)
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
                    googleSignInClient?.signOut()
                    setLoading(false)
                    showMessage("This Google account is not authorized for Admin access.")
                    return@launch
                }

                verifyAccessAndProceed(
                    user = user,
                    isAdminLogin = isAdminMode || SecurityUtils.isAdminEmail(email)
                )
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

        val isBlocked: Boolean
        val restrictedUntil: Long

        if (!snapshot.exists()) {
            val newProfile = UserProfile(
                uid = user.uid,
                fullName = displayName,
                email = email,
                role = if (isAdminLogin) "ADMIN" else "STUDENT"
            )
            docRef.set(newProfile).await()
            isBlocked = false
            restrictedUntil = 0L
        } else {
            if (isAdminLogin && snapshot.getString("role") != "ADMIN") {
                docRef.set(mapOf("role" to "ADMIN"), SetOptions.merge()).await()
            }
            isBlocked = snapshot.getBoolean("isBlocked")
                ?: snapshot.getBoolean("blocked")
                        ?: false
            restrictedUntil = snapshot.getLong("restrictedUntil") ?: 0L
        }

        setLoading(false)

        if (!isAdminLogin) {
            if (isBlocked) {
                auth.signOut()
                showModernNoticeDialog(
                    title = "Account Blocked",
                    message = "Your account has been permanently blocked by the administrator.",
                    badgeText = "ACCOUNT BLOCKED",
                    buttonText = "Understood",
                    isDanger = true
                )
                return
            }
            if (restrictedUntil > System.currentTimeMillis()) {
                auth.signOut()
                val untilText = SecurityUtils.formatTimestamp(restrictedUntil)
                showModernNoticeDialog(
                    title = "Account Restricted",
                    message = "Your access is temporarily restricted until $untilText.",
                    badgeText = "TEMPORARILY RESTRICTED",
                    buttonText = "Understood",
                    isDanger = true
                )
                return
            }
        }

        val target = if (isAdminLogin) AdminDashboardActivity::class.java else MainActivity::class.java
        startActivity(Intent(this, target).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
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

    private fun showModernNoticeDialog(
        title: String,
        message: String,
        badgeText: String = "NOTICE",
        buttonText: String = "OK",
        isDanger: Boolean = true
    ) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val dialogBinding = DialogModernNoticeBinding.inflate(layoutInflater)
        dialog.setContentView(dialogBinding.root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        val accentColor = ContextCompat.getColor(
            this,
            if (isDanger) R.color.status_danger else R.color.primary_indigo
        )

        dialogBinding.tvNoticeBadge.text = badgeText
        dialogBinding.tvNoticeBadge.setTextColor(accentColor)
        dialogBinding.ivNoticeIcon.imageTintList = ColorStateList.valueOf(accentColor)
        dialogBinding.tvNoticeTitle.text = title
        dialogBinding.tvNoticeMessage.text = message
        dialogBinding.btnNoticeConfirm.text = buttonText
        dialogBinding.btnNoticeConfirm.backgroundTintList = ColorStateList.valueOf(accentColor)

        dialogBinding.btnNoticeConfirm.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun setLoading(loading: Boolean, loadingLabel: String? = null) {
        binding.progressBar.visibility = if (loading) View.VISIBLE else View.GONE
        binding.btnPrimaryAction.isEnabled = !loading
        binding.btnGoogleSignIn.isEnabled = !loading
        binding.tabLogin.isEnabled = !loading
        binding.tabRegister.isEnabled = !loading
        binding.btnAdminCorner.isEnabled = !loading

        if (loading && loadingLabel != null) {
            binding.btnPrimaryAction.text = loadingLabel
        } else if (!loading) {
            updateUiMode()
        }
    }

    private fun hideKeyboard() {
        val view = currentFocus ?: binding.root
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun showMessage(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }
}