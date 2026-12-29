package com.shopkeeper.mobileshop.utils

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.util.Date

class GlobalExceptionHandler(private val context: Context) : Thread.UncaughtExceptionHandler {
    private val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()

    override fun uncaughtException(thread: Thread, exception: Throwable) {
        try {
            val logFile = File(context.filesDir, LOG_FILE_NAME)
            if (logFile.exists() && logFile.length() > MAX_LOG_BYTES) {
                logFile.writeText("")
            }
            FileWriter(logFile, true).use { writer ->
                PrintWriter(writer).use { printWriter ->
                    printWriter.println("--- CRASH at ${Date()} ---")
                    exception.printStackTrace(printWriter)
                    printWriter.println("-----------------------------------")
                }
            }
        } catch (e: Exception) {
            Log.e("GlobalExceptionHandler", "Failed to write crash log", e)
        }
        defaultHandler?.uncaughtException(thread, exception)
    }

    companion object {
        private const val LOG_FILE_NAME = "crash_logs.txt"
        private const val MAX_LOG_BYTES = 100 * 1024L

        fun readLogs(context: Context): String {
            val logFile = File(context.filesDir, LOG_FILE_NAME)
            return if (logFile.exists()) logFile.readText() else "No crash logs found."
        }

        fun clearLogs(context: Context) {
            try {
                val logFile = File(context.filesDir, LOG_FILE_NAME)
                if (logFile.exists()) {
                    logFile.delete()
                }
            } catch (e: Exception) {
                Log.e("GlobalExceptionHandler", "Failed to clear logs", e)
            }
        }
    }
}
