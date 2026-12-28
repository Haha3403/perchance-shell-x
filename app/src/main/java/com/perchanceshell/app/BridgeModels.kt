// @version 1.0.1
package com.perchanceshell.app

data class BridgePermissions(
    var allowReadState: Boolean = true,
    var allowControlPlayground: Boolean = true,
    var allowAutoLockOnAction: Boolean = true,
    @Volatile var allowAutoReplyToPerchance: Boolean = false,
    @Volatile var oneShotAutoReplyOnly: Boolean = true,
    @Volatile var autoReplyQuota: Int = 0
) {
    fun isAutoReplyArmed(): Boolean {
        if (!allowAutoReplyToPerchance) return false
        return !oneShotAutoReplyOnly || autoReplyQuota > 0
    }

    fun armSingleTurn() {
        allowAutoReplyToPerchance = true
        autoReplyQuota = 1
    }

    fun lockAutoReply() {
        allowAutoReplyToPerchance = false
        autoReplyQuota = 0
    }

    @Synchronized
    fun consumeTurnIfArmed(): Boolean {
        if (!allowAutoReplyToPerchance) return false
        if (!oneShotAutoReplyOnly) return true
        if (autoReplyQuota <= 0) {
            allowAutoReplyToPerchance = false
            return false
        }
        autoReplyQuota -= 1
        if (autoReplyQuota <= 0) {
            autoReplyQuota = 0
            allowAutoReplyToPerchance = false
        }
        return true
    }
}

data class BridgeLogItem(
    val timestamp: String,
    val source: String,
    val summary: String,
    val isError: Boolean = false
)
