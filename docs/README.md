# StudyMonon AI

StudyMonon AI is an Android study companion for organizing subjects, PDF materials, notes, tasks, and AI-assisted revision. It combines Firebase-backed student data and authentication with Gemini-compatible AI services, Cloudinary file storage, and local PDF text extraction.

**Tagline:** Study Smarter, Achieve Better

## Features

- **User Authentication and Role-Based Access:** Secure student registration, login, and profile management powered by Firebase Authentication and Google Sign-In, alongside SHA-256-verified administrator access.
- **Subject and Topic Management:** Organizes study materials, notes, and academic resources according to subjects and topics.
- **Digital Note Management:** Allows students to create, edit, save, and organize personal study notes, with save-to-notes actions in AI tools.
- **Dual-Source PDF Library:** Supports device PDFs and PDF uploads stored through Cloudinary.
- **Gemini AI Tutor:** Provides conversational general study assistance with short-term conversation memory, copy/save actions, and custom API-key support.
- **Concept Explainer:** Explains academic topics in simple, step-by-step, or exam-oriented formats.
- **AI PDF Summarizer:** Generates summaries and key takeaways, with copy/save controls and an offline fallback.
- **Document-Grounded Assistant:** Answers questions from selected PDF content and provides page citations.
- **AI Quiz Arena:** Generates 5-, 8-, or 10-question multiple-choice quizzes and evaluates results.
- **AI Flashcard Generator:** Generates front-and-back revision cards with page references.
- **Study Planner and Reminders:** Creates tasks and schedules Android notifications for study sessions.
- **Learning Progress Dashboard:** Displays quiz results, scores, and completed activities.
- **Search and Administration:** Searches saved content and provides administrative tools for users and learning materials.

## Technology Stack

| Area | Technology |
|---|---|
| Platform | Android, API 24+ |
| Language | Kotlin |
| UI | View Binding, XML layouts, Material Components |
| Architecture | Activities, Fragments, ViewModel/Lifecycle components |
| Authentication | Firebase Authentication |
| Database | Cloud Firestore |
| AI | Gemini-compatible APIs with provider fallbacks |
| File storage | Cloudinary unsigned uploads |
| PDF processing | PDFBox Android |
| Async operations | Kotlin Coroutines |
| Networking | OkHttp |
| Reminders | AlarmManager, BroadcastReceiver, and WorkManager |

## Project Structure

```text
app/src/main/
├── java/com/cse489/studymononai/
│   ├── ui/       # Authentication, student, AI, and administrator screens
│   ├── model/    # Application data models
│   ├── receiver/ # Reminder receiver
│   └── utils/    # AI, PDF, Cloudinary, reminder, and security helpers
└── res/          # Layouts, icons, strings, themes, and drawables
```

## Documentation

- [AI Usage Declaration](AI_USAGE.md)
