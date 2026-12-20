package com.example.comeback

import android.app.Application
import androidx.room.Room
import androidx.work.Configuration
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.comeback.data.ComebackDatabase
import com.example.comeback.work.ComebackReminderWorker
import com.example.comeback.work.ComebackWorkerFactory
import java.util.concurrent.TimeUnit

class ComebackApp : Application(), Configuration.Provider {

    val database: ComebackDatabase by lazy {
        Room.databaseBuilder(this, ComebackDatabase::class.java, "comeback.db").build()
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(ComebackWorkerFactory(database.dao()) { System.currentTimeMillis() })
            .build()

    override fun onCreate() {
        super.onCreate()
        val request = PeriodicWorkRequestBuilder<ComebackReminderWorker>(6, TimeUnit.HOURS).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            ComebackReminderWorker.UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }
}
