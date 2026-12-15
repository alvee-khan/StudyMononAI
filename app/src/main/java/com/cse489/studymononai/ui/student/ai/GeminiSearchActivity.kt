package com.cse489.studymononai.ui.student.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.ActivityGeminiSearchBinding
import com.cse489.studymononai.model.StudyNote
import com.cse489.studymononai.utils.GeminiAiService
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class GeminiSearchActivity : AppCompatActivity() {

    private data class ChatTurn(
        val isUser: Boolean,
        val text: String
    )

    private lateinit var binding: ActivityGeminiSearchBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private val turns = mutableListOf<ChatTurn>()
    private lateinit var adapter: GeminiChatAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityGeminiSearchBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyInsets()

        binding.btnBackGemini.setOnClickListener { finish() }
        binding.btnGeminiApiKey.setOnClickListener { showApiKeyDialog() }

        adapter = GeminiChatAdapter(
            items = turns,
            onCopy = { content ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Gemini Answer", content))
                Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
            },
            onSaveNote = { content ->
                saveAnswerAsNote(content)
            }
        )

        binding.rvGeminiChat.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
        binding.rvGeminiChat.adapter = adapter

        turns.add(
            ChatTurn(
                isUser = false,
                text = "Hi! I am your Gemini AI Tutor. Ask me anything—programming, math problems, science concepts, or general questions."
            )
        )
        adapter.notifyDataSetChanged()

        binding.chipPrompt1.setOnClickListener { sendQuery(binding.chipPrompt1.text.toString()) }
        binding.chipPrompt2.setOnClickListener { sendQuery(binding.chipPrompt2.text.toString()) }
        binding.chipPrompt3.setOnClickListener { sendQuery(binding.chipPrompt3.text.toString()) }

        binding.btnSendGeminiQuery.setOnClickListener {
            val q = binding.etGeminiQuery.text.toString().trim()
            if (q.isNotEmpty()) {
                binding.etGeminiQuery.setText("")
                sendQuery(q)
            }
        }

        binding.etGeminiQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                val q = binding.etGeminiQuery.text.toString().trim()
                if (q.isNotEmpty()) {
                    binding.etGeminiQuery.setText("")
                    sendQuery(q)
                }
                true
            } else {
                false
            }
        }

        val initialQuery = intent.getStringExtra("INITIAL_QUERY").orEmpty().trim()
        if (initialQuery.isNotEmpty()) {
            sendQuery(initialQuery)
        }
    }

    private fun applyInsets() {
        val baseL = binding.rootGeminiSearch.paddingLeft
        val baseT = binding.rootGeminiSearch.paddingTop
        val baseR = binding.rootGeminiSearch.paddingRight
        val baseB = binding.rootGeminiSearch.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootGeminiSearch) { view, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(baseL + sys.left, baseT + sys.top, baseR + sys.right, baseB + maxOf(sys.bottom, ime.bottom))
            if (ime.bottom > 0 && turns.isNotEmpty()) {
                binding.rvGeminiChat.post { binding.rvGeminiChat.scrollToPosition(turns.size - 1) }
            }
            insets
        }
    }

    private fun sendQuery(query: String) {
        binding.scrollStarterPrompts.visibility = View.GONE
        turns.add(ChatTurn(isUser = true, text = query))
        adapter.notifyItemInserted(turns.size - 1)
        binding.rvGeminiChat.scrollToPosition(turns.size - 1)

        binding.layoutGeminiThinking.visibility = View.VISIBLE
        binding.btnSendGeminiQuery.isEnabled = false

        val history = turns.dropLast(1).map { (if (it.isUser) "User" else "Gemini") to it.text }

        lifecycleScope.launch {
            try {
                val reply = GeminiAiService.askGeneralGemini(this@GeminiSearchActivity, query, history)
                turns.add(ChatTurn(isUser = false, text = reply))
                adapter.notifyItemInserted(turns.size - 1)
                binding.rvGeminiChat.scrollToPosition(turns.size - 1)
            } finally {
                binding.layoutGeminiThinking.visibility = View.GONE
                binding.btnSendGeminiQuery.isEnabled = true
            }
        }
    }

    private fun saveAnswerAsNote(content: String) {
        val uid = auth.currentUser?.uid ?: return
        lifecycleScope.launch {
            try {
                val docRef = db.collection("notes").document()
                val title = content.lineSequence().firstOrNull()?.take(48)?.ifBlank { "Gemini AI Note" } ?: "Gemini AI Note"
                val note = StudyNote(
                    id = docRef.id,
                    userId = uid,
                    subjectTitle = "Gemini AI",
                    title = title,
                    content = content,
                    updatedAt = System.currentTimeMillis()
                )
                docRef.set(note).await()
                Toast.makeText(this@GeminiSearchActivity, "Saved to Study Notes!", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@GeminiSearchActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showApiKeyDialog() {
        val input = EditText(this).apply {
            hint = "Paste Google AI Studio Gemini API Key"
            setText(GeminiAiService.getApiKey(this@GeminiSearchActivity))
            setPadding(48, 32, 48, 32)
        }
        AlertDialog.Builder(this)
            .setTitle("Gemini API Key")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                GeminiAiService.saveCustomApiKey(this, input.text.toString())
                Toast.makeText(this, "API Key saved!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private class GeminiChatAdapter(
        private val items: List<ChatTurn>,
        private val onCopy: (String) -> Unit,
        private val onSaveNote: (String) -> Unit
    ) : RecyclerView.Adapter<GeminiChatAdapter.VH>() {

        class VH(
            val wrapper: LinearLayout,
            val bubble: LinearLayout,
            val tvSender: TextView,
            val tvBody: TextView,
            val actionRow: LinearLayout,
            val btnCopy: TextView,
            val btnSave: TextView
        ) : RecyclerView.ViewHolder(wrapper)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val d = ctx.resources.displayMetrics.density

            val wrapper = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * d).toInt() }
            }

            val bubble = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
                elevation = 2 * d
            }

            val tvSender = TextView(ctx).apply {
                textSize = 11f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }

            val tvBody = TextView(ctx).apply {
                textSize = 14f
                setLineSpacing(3 * d, 1f)
                setPadding(0, (4 * d).toInt(), 0, 0)
            }

            val actionRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, (10 * d).toInt(), 0, 0)
            }

            val btnCopy = TextView(ctx).apply {
                text = "Copy"
                textSize = 11f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.primary_indigo))
                setBackgroundResource(R.drawable.bg_tile_rounded)
                setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
            }

            val btnSave = TextView(ctx).apply {
                text = "Save to Notes"
                textSize = 11f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.tile_emerald_fg))
                setBackgroundResource(R.drawable.bg_tile_rounded)
                backgroundTintList = ContextCompat.getColorStateList(ctx, R.color.tile_emerald_bg)
                setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = (8 * d).toInt() }
            }

            actionRow.addView(btnCopy)
            actionRow.addView(btnSave)
            bubble.addView(tvSender)
            bubble.addView(tvBody)
            bubble.addView(actionRow)
            wrapper.addView(bubble)

            return VH(wrapper, bubble, tvSender, tvBody, actionRow, btnCopy, btnSave)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            val ctx = holder.wrapper.context
            val d = ctx.resources.displayMetrics.density

            if (item.isUser) {
                holder.wrapper.gravity = Gravity.END
                holder.bubble.setBackgroundResource(R.drawable.bg_glass_hero)
                holder.bubble.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = (48 * d).toInt() }
                holder.tvSender.text = "You"
                holder.tvSender.setTextColor(ContextCompat.getColor(ctx, R.color.accent_lavender))
                holder.tvBody.setTextColor(ContextCompat.getColor(ctx, R.color.white))
                holder.actionRow.visibility = View.GONE
            } else {
                holder.wrapper.gravity = Gravity.START
                holder.bubble.setBackgroundResource(R.drawable.bg_glass_card)
                holder.bubble.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (24 * d).toInt() }
                holder.tvSender.text = "Gemini AI"
                holder.tvSender.setTextColor(ContextCompat.getColor(ctx, R.color.primary_indigo))
                holder.tvBody.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                holder.actionRow.visibility = View.VISIBLE
                holder.btnCopy.setOnClickListener { onCopy(item.text) }
                holder.btnSave.setOnClickListener { onSaveNote(item.text) }
            }
            holder.tvBody.text = item.text
        }

        override fun getItemCount(): Int = items.size
    }
}