package com.cse489.studymononai.utils

import android.content.Context
import android.util.Log
import com.cse489.studymononai.BuildConfig
import com.cse489.studymononai.model.FlashcardItem
import com.cse489.studymononai.model.PdfPageText
import com.cse489.studymononai.model.QuizQuestion
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object GeminiAiService {

    private const val TAG = "GeminiAiService"
    private const val PREFS_NAME = "studymonon_ai_prefs"
    private const val KEY_CUSTOM_API = "custom_gemini_api_key"

    // Verified keyless OpenAI-compatible gateway (200 free req/hr per IP, no key required)
    private const val KILO_GATEWAY_URL = "https://api.kilo.ai/api/gateway/chat/completions"
    private const val KILO_FREE_MODEL = "kilo-auto/free"

    private val GEMINI_MODEL_PRIORITY = listOf(
        "gemini-3.5-flash-lite",
        "gemini-4-hydrogen",
        "gemini-3.8-flash"
    )

    @Volatile
    var lastUsedModel: String? = null
        private set

    @Volatile
    var lastApiError: String? = null
        private set

    data class SummaryResponse(
        val summary: String,
        val keyPoints: List<String>
    )

    data class AssistantResponse(
        val answer: String,
        val citedPages: List<Int>
    )

    data class ConceptExplanation(
        val title: String,
        val intuition: String,
        val steps: List<String>,
        val example: String,
        val memoryTip: String
    )

    fun getApiKey(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_CUSTOM_API, "").orEmpty().trim()
        val candidate = saved.ifEmpty { BuildConfig.GEMINI_API_KEY.trim() }
        return if (candidate.isEmpty() ||
            candidate.equals("null", ignoreCase = true) ||
            candidate.contains("your_", ignoreCase = true) ||
            candidate.contains("actual_key", ignoreCase = true) ||
            candidate.length < 20
        ) {
            ""
        } else {
            candidate
        }
    }

    fun saveCustomApiKey(context: Context, key: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_API, key.trim())
            .apply()
    }

    suspend fun askGeneralGemini(
        context: Context,
        question: String,
        recentHistory: List<Pair<String, String>> = emptyList()
    ): String = withContext(Dispatchers.IO) {
        val todayFormatted = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US).format(Date())

        val historyBlock = if (recentHistory.isEmpty()) {
            ""
        } else {
            "Recent conversation:\n" + recentHistory.takeLast(4).joinToString("\n") { (role, msg) ->
                "$role:$msg"
            } + "\n\n"
        }

        try {
            val prompt = """
                You are Gemini AI Tutor inside StudyMonon AI. Today's date is $todayFormatted.
                Answer concisely, clearly, and accurately using plain text with bullet points or numbered steps where helpful. Do not use raw markdown hashes (###) or asterisks (**).
                Return ONLY valid JSON:
                {"answer": "Your clear response."}

                ${historyBlock}User Question:$question
            """.trimIndent()

            val rawJson = executePromptJson(context, prompt)
            val answer = parseAnswerOrRawText(rawJson)
            if (answer.isNotEmpty()) {
                logAiQuestionToFirestore(
                    title = "Gemini General Tutor",
                    question = question,
                    answer = answer,
                    citedPages = emptyList(),
                    modelUsed = lastUsedModel ?: KILO_FREE_MODEL
                )
                return@withContext answer
            }
        } catch (e: Exception) {
            lastApiError = e.localizedMessage
            Log.w(TAG, "askGeneralGemini error: ${e.message}")
            return@withContext "Could not connect (${e.localizedMessage ?: "check internet"}). Please try again."
        }

        "No response returned. Please try rephrasing your question."
    }

    suspend fun explainConcept(
        context: Context,
        topic: String,
        style: String
    ): ConceptExplanation = withContext(Dispatchers.IO) {
        try {
            val prompt = """
                Explain "$topic" in style "$style" for a university student. Be concise and clear.
                Return ONLY valid JSON:
                {
                  "title": "Clean Concept Title",
                  "intuition": "2-3 sentence intuitive explanation.",
                  "steps": ["Step 1: ...", "Step 2: ...", "Step 3: ..."],
                  "example": "A concrete worked example or analogy.",
                  "memoryTip": "1-sentence exam memory trick."
                }
            """.trimIndent()

            val rawJson = executePromptJson(context, prompt)
            val obj = JSONObject(extractJsonObject(rawJson))
            val title = obj.optString("title").ifBlank { topic }
            val intuition = obj.optString("intuition").trim()
            val stepsArr = obj.optJSONArray("steps") ?: JSONArray()
            val steps = mutableListOf<String>()
            for (i in 0 until stepsArr.length()) {
                val s = stepsArr.optString(i).trim()
                if (s.isNotEmpty()) steps.add(s)
            }
            val example = obj.optString("example").trim()
            val memoryTip = obj.optString("memoryTip").trim()

            if (intuition.isNotEmpty()) {
                return@withContext ConceptExplanation(
                    title = title,
                    intuition = intuition,
                    steps = steps.ifEmpty { listOf("Break the problem into core definitions and apply the main rule.") },
                    example = example.ifEmpty { "Apply the definition directly to a standard textbook case." },
                    memoryTip = memoryTip.ifEmpty { "Focus on the relationship between inputs and outputs." }
                )
            }
        } catch (e: Exception) {
            lastApiError = e.localizedMessage
            Log.w(TAG, "explainConcept error: ${e.message}")
        }

        ConceptExplanation(
            title = topic,
            intuition = "Could not connect to the AI server right now for \"$topic\". Check your internet connection and try again.",
            steps = listOf(
                "Identify the core definition and variables in $topic.",
                "Connect how each component affects the final result.",
                "Test your understanding with a sample problem."
            ),
            example = "Check your internet connection and tap Explain Concept again.",
            memoryTip = "Summarize $topic in one sentence in your own words."
        )
    }

    suspend fun summarizeMaterial(
        context: Context,
        title: String,
        pages: List<PdfPageText>
    ): SummaryResponse = withContext(Dispatchers.IO) {
        val combinedContext = buildPageContext(pages, maxChars = 16_000)

        try {
            val prompt = """
                Summarize the study material "$title" concisely for exam revision.
                Return ONLY valid JSON:
                {
                  "summary": "A clear 2-paragraph student summary with page citations like (Page 1).",
                  "keyPoints": ["Key takeaway 1 (Page X)", "Key takeaway 2 (Page Y)", "Key takeaway 3", "Key takeaway 4", "Key takeaway 5"]
                }

                Material:
                $combinedContext
            """.trimIndent()

            val rawJson = executePromptJson(context, prompt)
            val obj = JSONObject(extractJsonObject(rawJson))
            val summary = obj.optString("summary").trim()
            val arr = obj.optJSONArray("keyPoints") ?: JSONArray()
            val points = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotEmpty()) points.add(item)
            }
            if (summary.isNotEmpty()) {
                return@withContext SummaryResponse(summary, points)
            }
        } catch (e: Exception) {
            lastApiError = e.localizedMessage
            Log.w(TAG, "summarizeMaterial falling back to local summary: ${e.message}")
        }

        buildLocalSummary(title, pages)
    }

    suspend fun askStudyAssistant(
        context: Context,
        title: String,
        question: String,
        pages: List<PdfPageText>
    ): AssistantResponse = withContext(Dispatchers.IO) {
        val relevantPages = selectRelevantPages(question, pages, maxPages = 10)
        val combinedContext = buildPageContext(relevantPages, maxChars = 15_000)

        try {
            val prompt = """
                Answer the student's question using ONLY "$title". Cite exact page numbers.
                Return ONLY valid JSON:
                {
                  "answer": "Clear explanation referencing the material and page numbers.",
                  "citedPages": [1, 2]
                }

                Question: $question

                Pages:
                $combinedContext
            """.trimIndent()

            val rawJson = executePromptJson(context, prompt)
            val obj = JSONObject(extractJsonObject(rawJson))
            val answer = obj.optString("answer").trim()
            val pagesArr = obj.optJSONArray("citedPages") ?: JSONArray()
            val cited = mutableListOf<Int>()
            for (i in 0 until pagesArr.length()) {
                val p = pagesArr.optInt(i, -1)
                if (p > 0 && !cited.contains(p)) cited.add(p)
            }
            if (answer.isNotEmpty()) {
                val resolvedPages = cited.ifEmpty { relevantPages.take(2).map { it.pageNumber } }
                logAiQuestionToFirestore(
                    title = title,
                    question = question,
                    answer = answer,
                    citedPages = resolvedPages,
                    modelUsed = lastUsedModel ?: KILO_FREE_MODEL
                )
                return@withContext AssistantResponse(
                    answer = answer,
                    citedPages = resolvedPages
                )
            }
        } catch (e: Exception) {
            lastApiError = e.localizedMessage
            Log.w(TAG, "askStudyAssistant falling back to local answer: ${e.message}")
        }

        val fallback = buildLocalAnswer(question, relevantPages)
        logAiQuestionToFirestore(
            title = title,
            question = question,
            answer = fallback.answer,
            citedPages = fallback.citedPages,
            modelUsed = "local-fallback"
        )
        fallback
    }

    suspend fun generateQuiz(
        context: Context,
        title: String,
        pages: List<PdfPageText>,
        questionCount: Int = 5
    ): List<QuizQuestion> = withContext(Dispatchers.IO) {
        val combinedContext = buildPageContext(pages, maxChars = 16_000)

        try {
            val prompt = """
                Create $questionCount multiple-choice exam questions from "$title".
                Return ONLY valid JSON:
                {
                  "questions": [
                    {
                      "question": "Question text?",
                      "options": ["Option A", "Option B", "Option C", "Option D"],
                      "correctIndex": 0,
                      "explanation": "Short reason why this is correct.",
                      "pageReference": "Page 1"
                    }
                  ]
                }

                Material:
                $combinedContext
            """.trimIndent()

            val rawJson = executePromptJson(context, prompt)
            val obj = JSONObject(extractJsonObject(rawJson))
            val arr = obj.optJSONArray("questions") ?: JSONArray()
            val list = mutableListOf<QuizQuestion>()
            for (i in 0 until arr.length()) {
                val qObj = arr.optJSONObject(i) ?: continue
                val optsArr = qObj.optJSONArray("options") ?: continue
                val opts = mutableListOf<String>()
                for (j in 0 until optsArr.length()) {
                    opts.add(optsArr.optString(j))
                }
                if (opts.size >= 2) {
                    list.add(
                        QuizQuestion(
                            question = qObj.optString("question"),
                            options = opts,
                            correctIndex = qObj.optInt("correctIndex", 0).coerceIn(0, opts.size - 1),
                            explanation = qObj.optString("explanation"),
                            pageReference = qObj.optString("pageReference", "Page 1")
                        )
                    )
                }
            }
            if (list.isNotEmpty()) return@withContext list
        } catch (e: Exception) {
            lastApiError = e.localizedMessage
            Log.w(TAG, "generateQuiz falling back to local quiz: ${e.message}")
        }

        buildLocalQuiz(title, pages, questionCount)
    }

    suspend fun generateFlashcards(
        context: Context,
        title: String,
        pages: List<PdfPageText>,
        cardCount: Int = 6
    ): List<FlashcardItem> = withContext(Dispatchers.IO) {
        val combinedContext = buildPageContext(pages, maxChars = 16_000)

        try {
            val prompt = """
                Create $cardCount concise revision flashcards from "$title".
                Return ONLY valid JSON:
                {
                  "cards": [
                    {
                      "front": "Concept or question",
                      "back": "Short, clear answer",
                      "pageReference": "Page 1"
                    }
                  ]
                }

                Material:
                $combinedContext
            """.trimIndent()

            val rawJson = executePromptJson(context, prompt)
            val obj = JSONObject(extractJsonObject(rawJson))
            val arr = obj.optJSONArray("cards") ?: JSONArray()
            val list = mutableListOf<FlashcardItem>()
            for (i in 0 until arr.length()) {
                val cObj = arr.optJSONObject(i) ?: continue
                val front = cObj.optString("front").trim()
                val back = cObj.optString("back").trim()
                if (front.isNotEmpty() && back.isNotEmpty()) {
                    list.add(
                        FlashcardItem(
                            front = front,
                            back = back,
                            pageReference = cObj.optString("pageReference", "Page 1")
                        )
                    )
                }
            }
            if (list.isNotEmpty()) return@withContext list
        } catch (e: Exception) {
            lastApiError = e.localizedMessage
            Log.w(TAG, "generateFlashcards falling back to local cards: ${e.message}")
        }

        buildLocalFlashcards(title, pages, cardCount)
    }

    private fun executePromptJson(context: Context, prompt: String): String {
        val apiKey = getApiKey(context)

        if (apiKey.startsWith("gsk_")) {
            return try {
                val res = callOpenAiCompatibleEndpoint(
                    endpointUrl = "https://api.groq.com/openai/v1/chat/completions",
                    bearerToken = apiKey,
                    modelName = "llama-3.1-8b-instant",
                    prompt = prompt
                )
                lastUsedModel = "groq/llama-3.1-8b-instant"
                lastApiError = null
                res
            } catch (e: Exception) {
                Log.w(TAG, "Groq failed, falling back to Kilo free gateway: ${e.message}")
                callKiloFreeGateway(prompt)
            }
        }

        if (apiKey.startsWith("sk-or-")) {
            return try {
                val res = callOpenAiCompatibleEndpoint(
                    endpointUrl = "https://openrouter.ai/api/v1/chat/completions",
                    bearerToken = apiKey,
                    modelName = "meta-llama/llama-3.3-70b-instruct:free",
                    prompt = prompt
                )
                lastUsedModel = "openrouter/llama-3.3-70b:free"
                lastApiError = null
                res
            } catch (e: Exception) {
                Log.w(TAG, "OpenRouter failed, falling back to Kilo free gateway: ${e.message}")
                callKiloFreeGateway(prompt)
            }
        }

        if (apiKey.isNotEmpty()) {
            try {
                return callGeminiJsonWithFallback(apiKey, prompt)
            } catch (e: Exception) {
                Log.w(TAG, "Gemini failed, falling back to Kilo free gateway: ${e.message}")
            }
        }

        return callKiloFreeGateway(prompt)
    }

    private fun callKiloFreeGateway(prompt: String): String {
        val result = callOpenAiCompatibleEndpoint(
            endpointUrl = KILO_GATEWAY_URL,
            bearerToken = null,
            modelName = KILO_FREE_MODEL,
            prompt = prompt
        )
        lastUsedModel = KILO_FREE_MODEL
        lastApiError = null
        return result
    }

    private fun callOpenAiCompatibleEndpoint(
        endpointUrl: String,
        bearerToken: String?,
        modelName: String,
        prompt: String
    ): String {
        val conn = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "StudyMononAI/1.0")
            setRequestProperty("Connection", "close")
            if (!bearerToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $bearerToken")
            }
            connectTimeout = 10_000
            readTimeout = 25_000
            doOutput = true
        }

        try {
            val messages = JSONArray().apply {
                put(
                    JSONObject().apply {
                        put("role", "system")
                        put("content", "Respond strictly with valid JSON matching the requested schema.")
                    }
                )
                put(
                    JSONObject().apply {
                        put("role", "user")
                        put("content", prompt)
                    }
                )
            }

            val body = JSONObject().apply {
                put("model", modelName)
                put("messages", messages)
                put("temperature", 0.3)
                put("stream", false)
            }

            conn.outputStream.use { os ->
                os.write(body.toString().toByteArray(Charsets.UTF_8))
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                throw IllegalStateException("Gateway ($modelName) HTTP $code:$responseText")
            }

            val root = JSONObject(responseText.trim())
            val content = root.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")

            if (content.isBlank()) {
                throw IllegalStateException("Empty response from $modelName")
            }
            return content
        } finally {
            conn.disconnect()
        }
    }

    private fun callGeminiJsonWithFallback(apiKey: String, prompt: String): String {
        var lastError: Exception? = null
        for (modelName in GEMINI_MODEL_PRIORITY) {
            try {
                val result = callGeminiModel(apiKey, modelName, prompt)
                lastUsedModel = modelName
                lastApiError = null
                return result
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "Model $modelName failed, trying next fallback:${e.message}")
            }
        }
        throw lastError ?: IllegalStateException("All Gemini models failed.")
    }

    private fun callGeminiModel(apiKey: String, modelName: String, prompt: String): String {
        val endpoint =
            "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Connection", "close")
            connectTimeout = 10_000
            readTimeout = 25_000
            doOutput = true
        }

        try {
            val body = JSONObject().apply {
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", prompt))
                        )
                    )
                )
                put(
                    "generationConfig",
                    JSONObject().apply {
                        put("maxOutputTokens", 2048)
                        put("temperature", 0.3)
                        put("responseMimeType", "application/json")
                        put(
                            "thinkingConfig",
                            JSONObject().put("thinkingLevel", "low")
                        )
                    }
                )
            }

            conn.outputStream.use { os ->
                os.write(body.toString().toByteArray(Charsets.UTF_8))
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                throw IllegalStateException("Gemini API ($modelName) HTTP $code:$responseText")
            }

            val root = JSONObject(responseText)
            return root.getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
        } finally {
            conn.disconnect()
        }
    }

    private fun parseAnswerOrRawText(raw: String): String {
        return try {
            val obj = JSONObject(extractJsonObject(raw))
            obj.optString("answer").trim().ifEmpty { raw.trim() }
        } catch (_: Exception) {
            raw.trim()
        }
    }

    private fun extractJsonObject(raw: String): String {
        val cleaned = raw.removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        return if (start in 0 until end) {
            cleaned.substring(start, end + 1)
        } else {
            cleaned
        }
    }

    private suspend fun logAiQuestionToFirestore(
        title: String,
        question: String,
        answer: String,
        citedPages: List<Int>,
        modelUsed: String
    ) {
        try {
            val user = FirebaseAuth.getInstance().currentUser ?: return
            val docRef = FirebaseFirestore.getInstance().collection("ai_questions").document()
            val payload = hashMapOf(
                "id" to docRef.id,
                "studentUid" to user.uid,
                "studentName" to (user.displayName ?: user.email?.substringBefore("@") ?: "Student"),
                "studentEmail" to user.email.orEmpty().lowercase(Locale.US),
                "documentTitle" to title,
                "question" to question,
                "answer" to answer,
                "citedPages" to citedPages,
                "modelUsed" to modelUsed,
                "createdAt" to System.currentTimeMillis()
            )
            docRef.set(payload).await()
        } catch (_: Exception) {
        }
    }

    private fun buildPageContext(pages: List<PdfPageText>, maxChars: Int): String {
        val sb = StringBuilder()
        for (p in pages) {
            val chunk = "[Page ${p.pageNumber}]\n${p.text}\n\n"
            if (sb.length + chunk.length > maxChars) {
                val remaining = (maxChars - sb.length).coerceAtLeast(0)
                if (remaining > 120) sb.append(chunk.take(remaining))
                break
            }
            sb.append(chunk)
        }
        return sb.toString()
    }

    private fun selectRelevantPages(question: String, pages: List<PdfPageText>, maxPages: Int): List<PdfPageText> {
        if (pages.size <= maxPages) return pages
        val keywords = question.lowercase(Locale.US)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length > 2 }
            .toSet()

        if (keywords.isEmpty()) return pages.take(maxPages)

        return pages.sortedByDescending { page ->
            val lower = page.text.lowercase(Locale.US)
            keywords.count { lower.contains(it) }
        }.take(maxPages).sortedBy { it.pageNumber }
    }

    private fun buildLocalSummary(title: String, pages: List<PdfPageText>): SummaryResponse {
        val sentences = pages.flatMap { p ->
            p.text.split(Regex("(?<=[.!?])\\s+"))
                .map { it.trim() }
                .filter { it.length in 35..220 }
                .take(2)
                .map { it to p.pageNumber }
        }
        val lead = sentences.take(3).joinToString(" ") { "${it.first} (Page ${it.second})" }
            .ifEmpty { "Summary of $title across ${pages.size} extracted section(s)." }
        val points = sentences.take(5).map { "${it.first} [Page ${it.second}]" }
            .ifEmpty { listOf("Loaded ${pages.size} page(s) from $title.") }
        return SummaryResponse(summary = lead, keyPoints = points)
    }

    private fun buildLocalAnswer(question: String, pages: List<PdfPageText>): AssistantResponse {
        val keywords = question.lowercase(Locale.US).split(Regex("[^a-z0-9]+")).filter { it.length > 2 }
        val scored = pages.map { p ->
            val hits = keywords.count { p.text.lowercase(Locale.US).contains(it) }
            p to hits
        }.sortedByDescending { it.second }

        val topPages = scored.take(2).map { it.first }
        val excerpt = topPages.joinToString("\n\n") { p ->
            "From Page ${p.pageNumber}: ${p.text.take(260)}..."
        }.ifEmpty { "No matching passage was found in the selected material." }

        return AssistantResponse(
            answer = excerpt,
            citedPages = topPages.map { it.pageNumber }
        )
    }

    private fun buildLocalQuiz(
        title: String,
        pages: List<PdfPageText>,
        count: Int
    ): List<QuizQuestion> {
        val candidates = pages.flatMap { p ->
            p.text.split(Regex("(?<=[.!?])\\s+"))
                .map { it.trim() }
                .filter { it.length in 45..180 }
                .map { it to p.pageNumber }
        }.take(count)

        if (candidates.isEmpty()) {
            return listOf(
                QuizQuestion(
                    question = "Which document is currently selected for study revision?",
                    options = listOf(title, "Unassigned Archive", "System Log", "Blank Draft"),
                    correctIndex = 0,
                    explanation = "You selected $title as your active study material.",
                    pageReference = "Page 1"
                )
            )
        }

        return candidates.mapIndexed { idx, (fact, pageNum) ->
            val distractors = listOf(
                "It applies exclusively to unrelated hardware registers.",
                "It is deprecated and excluded from the syllabus.",
                "It requires manual assembly without high-level structures."
            )
            val options = mutableListOf(fact)
            options.addAll(distractors)
            val correctIdx = idx % 4
            if (correctIdx != 0) {
                val tmp = options[0]
                options[0] = options[correctIdx]
                options[correctIdx] = tmp
            }
            QuizQuestion(
                question = "According to Page $pageNum of $title, which statement is accurate?",
                options = options,
                correctIndex = correctIdx,
                explanation = "Directly stated on Page $pageNum.",
                pageReference = "Page $pageNum"
            )
        }
    }

    private fun buildLocalFlashcards(
        title: String,
        pages: List<PdfPageText>,
        count: Int
    ): List<FlashcardItem> {
        val candidates = pages.flatMap { p ->
            p.text.split(Regex("(?<=[.!?])\\s+"))
                .map { it.trim() }
                .filter { it.length in 40..200 }
                .map { it to p.pageNumber }
        }.take(count)

        if (candidates.isEmpty()) {
            return listOf(
                FlashcardItem(
                    front = "Study Source: $title",
                    back = "Upload a text-searchable PDF or check your internet connection for full AI flashcard generation.",
                    pageReference = "Page 1"
                )
            )
        }

        return candidates.mapIndexed { idx, (sentence, pageNum) ->
            FlashcardItem(
                front = "Key Concept #${idx + 1} (Page $pageNum)",
                back = sentence,
                pageReference = "Page $pageNum"
            )
        }
    }
}