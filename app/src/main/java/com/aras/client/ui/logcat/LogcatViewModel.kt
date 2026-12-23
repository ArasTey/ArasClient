package com.aras.client.ui.logcat

import android.app.Application
import com.aras.client.AppConfig
import com.aras.client.R
import com.aras.client.ui.base.BaseViewModel
import com.aras.client.util.LogUtil
import com.aras.client.util.Utils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException

class LogcatViewModel(application: Application) : BaseViewModel(application) {
    private var allLogs: List<String> = emptyList()
    private var currentFilter: String = ""

    private val _filteredLogs = MutableStateFlow<List<String>>(emptyList())
    val filteredLogs: StateFlow<List<String>> = _filteredLogs.asStateFlow()

    fun loadLogcat() {
        runLogcat("-d", "-v", "time", "-s", "GoLog,${AppConfig.ANG_PACKAGE},AndroidRuntime,System.err") { lines ->
            allLogs = lines.asReversed()
            applyFilter()
        }
    }

    fun copyLogcat() {
        val all = filteredLogs.value.joinToString("\n")
        Utils.setClipboard(app, all)
        toast(R.string.toast_success)
    }

    fun clearLogcat() {
        runLogcat("-c") {
            allLogs = emptyList()
            _filteredLogs.value = emptyList()
        }
    }

    private fun runLogcat(vararg args: String, onSuccess: (List<String>) -> Unit) {
        if (isLoading.value) return
        launchLoading {
            try {
                val lines = withContext(Dispatchers.IO) {
                    val process = ProcessBuilder("logcat", *args).redirectErrorStream(true).start()
                    try {
                        val output = process.inputStream.bufferedReader().use { it.readLines() }
                        val status = process.waitFor()
                        if (status != 0) throw IOException("logcat exited with status $status")
                        output
                    } finally {
                        process.destroy()
                    }
                }
                onSuccess(lines)
            } catch (e: IOException) {
                LogUtil.e(AppConfig.TAG, "Failed to run logcat ${args.first()}", e)
                toastError(R.string.toast_failure)
            }
        }
    }

    fun filter(content: String?) {
        currentFilter = content?.trim() ?: ""
        applyFilter()
    }

    private fun applyFilter() {
        _filteredLogs.value = if (currentFilter.isEmpty()) {
            allLogs
        } else {
            allLogs.filter { it.contains(currentFilter) }
        }
    }
}
