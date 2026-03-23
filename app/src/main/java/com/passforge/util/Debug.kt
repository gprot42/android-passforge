package com.passforge.util

import android.util.Log

object Debug {
    var enabled = true
    private const val TAG = "PassForge"
    
    fun log(message: String) {
        if (enabled) {
            Log.d(TAG, message)
        }
    }
    
    fun error(message: String, throwable: Throwable? = null) {
        if (enabled) {
            Log.e(TAG, message, throwable)
        }
    }
    
    fun logCsvParse(header: String, value: String) {
        if (enabled) {
            Log.d(TAG, "CSV: $header = '$value'")
        }
    }
}
