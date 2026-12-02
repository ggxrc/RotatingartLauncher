package com.app.ralaunch.feature.steam.model

/** Steam Guard 挑战类型 */
enum class SteamGuardType { DEVICE_CODE, EMAIL_CODE }

data class SteamGuardChallenge(val type: SteamGuardType, val emailHint: String?, val previousCodeWrong: Boolean)

sealed class SteamLoginState {
    data object LoggedOut : SteamLoginState()
    data object Connecting : SteamLoginState()
    data class NeedsGuard(val challenge: SteamGuardChallenge) : SteamLoginState()
    data class LoggedIn(val accountName: String) : SteamLoginState()
    data class Failed(val message: String) : SteamLoginState()
}

sealed class SteamDownloadState {
    data object Idle : SteamDownloadState()
    data class Running(val status: String, val percent: Float) : SteamDownloadState()
    data class Done(val directory: String) : SteamDownloadState()
    data class Failed(val message: String) : SteamDownloadState()
}

/** 云存档同步结果 */
sealed class SteamCloudResult {
    data class Success(val downloaded: Int, val uploaded: Int) : SteamCloudResult()
    /** 本地与云端均有改动，需要用户选择方向 */
    data class Conflict(val localNewer: Boolean) : SteamCloudResult()
    data class Failed(val message: String) : SteamCloudResult()
}

enum class SteamCloudDirection { AUTO, PREFER_LOCAL, PREFER_REMOTE }

/** Celeste 在 Steam 上的固定信息 */
object SteamCeleste {
    const val APP_ID = 504230
}
