package com.myfinance

import android.app.Application
import com.myfinance.data.AppContainer
import com.myfinance.reminder.ReminderWorker

class MyFinanceApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        ReminderWorker.schedule(this)
    }
}
