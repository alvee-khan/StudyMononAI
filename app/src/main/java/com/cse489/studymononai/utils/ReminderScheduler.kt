package com.cse489.studymononai.utils

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

object ReminderScheduler {

    fun scheduleReminder(
        context: Context,
        taskId: String,
        title: String,
        subject: String,
        triggerAtMillis: Long
    ) {
        val delayMillis = triggerAtMillis - System.currentTimeMillis()
        if (delayMillis <= 0L) return

        val inputData = Data.Builder()
            .putString("TASK_TITLE", title)
            .putString("TASK_SUBJECT", subject)
            .build()

        val request = OneTimeWorkRequestBuilder<StudyReminderWorker>()
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .setInputData(inputData)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "study_reminder_$taskId",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancelReminder(context: Context, taskId: String) {
        WorkManager.getInstance(context).cancelUniqueWork("study_reminder_$taskId")
    }
}