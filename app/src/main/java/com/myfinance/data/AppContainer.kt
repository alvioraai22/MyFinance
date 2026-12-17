package com.myfinance.data

import android.content.Context

class AppContainer(context: Context) {
    val settings = SettingsStore(context)
    val secrets = SecretStore(context)
    val database = openDatabase(context, secrets.databasePassphrase())
    val repository = FinanceRepository(database)
}
