package com.app.ralaunch.core.error.model

/**
 * Data needed to open [com.app.ralaunch.core.error.ui.CrashReportActivity] for a game process
 * that died without being able to report the failure itself (native abort, hard exit, ...).
 */
data class GameCrashReport(
    val stackTrace: String,
    val errorDetails: String,
    val exceptionClass: String,
    val exceptionMessage: String
)
