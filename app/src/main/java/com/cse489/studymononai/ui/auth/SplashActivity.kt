package com.cse489.studymononai.ui.auth

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.cse489.studymononai.R
import com.cse489.studymononai.ui.admin.AdminDashboardActivity
import com.cse489.studymononai.ui.student.MainActivity
import com.cse489.studymononai.utils.SecurityUtils
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

@SuppressLint("CustomSplashScreen")
class SplashActivity : AppCompatActivity() {

    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        lifecycleScope.launch {
            delay(800)
            routeUser()
        }
    }

    private suspend fun routeUser() {
        val user = auth.currentUser
        if (user == null) {
            startActivity(Intent(this, AuthActivity::class.java))
            finish()
            return
        }

        val email = user.email.orEmpty()
        if (SecurityUtils.isAdminEmail(email)) {
            startActivity(Intent(this, AdminDashboardActivity::class.java))
            finish()
            return
        }

        try {
            val doc = db.collection("users").document(user.uid).get().await()
            val isBlocked = doc.getBoolean("isBlocked")
                ?: doc.getBoolean("blocked")
                ?: false
            val restrictedUntil = doc.getLong("restrictedUntil") ?: 0L

            if (isBlocked) {
                auth.signOut()
                startActivity(Intent(this, AuthActivity::class.java).apply {
                    putExtra("AUTH_NOTICE_TITLE", "Account Blocked")
                    putExtra("AUTH_NOTICE_BODY", "Your account has been permanently blocked by the administrator.")
                })
                finish()
                return
            }

            if (restrictedUntil > System.currentTimeMillis()) {
                auth.signOut()
                val untilText = SecurityUtils.formatTimestamp(restrictedUntil)
                startActivity(Intent(this, AuthActivity::class.java).apply {
                    putExtra("AUTH_NOTICE_TITLE", "Account Restricted")
                    putExtra("AUTH_NOTICE_BODY", "Your access is temporarily restricted until $untilText.")
                })
                finish()
                return
            }

            startActivity(Intent(this, MainActivity::class.java))
            finish()
        } catch (_: Exception) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
    }
}