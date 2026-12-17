package com.myfinance.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.awt.Desktop
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.launch

fun main() = application {
    val model = remember { DesktopModel(DesktopStore.open()) }
    Window(
        onCloseRequest = {
            model.store.close()
            exitApplication()
        },
        title = "MyFinance",
        state = rememberWindowState(width = 1240.dp, height = 820.dp)
    ) {
        FinanceDesktop(model)
    }
}

@Composable
private fun FinanceDesktop(model: DesktopModel) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { model.start() }
    LaunchedEffect(model.message) {
        val text = model.message ?: return@LaunchedEffect
        snackbar.showSnackbar(text)
        model.message = null
    }
    MyFinanceTheme(model.settings.theme) {
        if (!model.ready) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text("Opening records on this computer")
                }
            }
            return@MyFinanceTheme
        }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) }
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding)) {
                Sidebar(model)
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    if (model.screen == DeskScreen.Dashboard || model.screen == DeskScreen.Transactions ||
                        model.screen == DeskScreen.Bills || model.screen == DeskScreen.Budgets
                    ) {
                        MonthBar(model)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (model.screen) {
                            DeskScreen.Dashboard -> DashboardScreen(model)
                            DeskScreen.Transactions -> TransactionsScreen(model)
                            DeskScreen.Debts -> DebtsScreen(model)
                            DeskScreen.Bills -> BillsScreen(model)
                            DeskScreen.Budgets -> BudgetsScreen(model)
                            DeskScreen.Savings -> SavingsScreen(model)
                            DeskScreen.Reports -> ReportsScreen(model)
                            DeskScreen.Assistant -> AssistantScreen(model)
                            DeskScreen.Settings -> SettingsScreen(model)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Sidebar(model: DesktopModel) {
    Column(
        Modifier.width(210.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface).verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text("MyFinance", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp))
        Text(
            "This computer",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 10.dp).padding(bottom = 8.dp)
        )
        DeskScreen.entries.forEach { screen ->
            val selected = model.screen == screen
            Text(
                screen.label,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(
                    if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
                ).clickable { model.screen = screen }.padding(horizontal = 12.dp, vertical = 10.dp)
            )
        }
    }
}

@Composable
private fun MonthBar(model: DesktopModel) {
    val label = model.month.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + model.month.year
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = { model.shiftMonth(-1) }) { Text("‹", style = MaterialTheme.typography.headlineMedium) }
        Text(label, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 8.dp))
        IconButton(onClick = { model.shiftMonth(1) }) { Text("›", style = MaterialTheme.typography.headlineMedium) }
        if (model.month != java.time.YearMonth.now()) {
            androidx.compose.material3.TextButton(onClick = { model.month = java.time.YearMonth.now() }) { Text("This month") }
        }
    }
}

internal fun openFile(file: java.io.File) {
    if (Desktop.isDesktopSupported()) {
        runCatching { Desktop.getDesktop().open(file) }
    }
}

@Composable
internal fun rememberWork(model: DesktopModel): ((suspend () -> Unit) -> Unit) {
    val scope = rememberCoroutineScope()
    return remember(model) { { block -> scope.launch { block() } } }
}

internal fun today(): LocalDate = LocalDate.now()
