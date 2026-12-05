package com.vaultshot.app.data.model

enum class QuickActionType {
    OPEN_URL,
    OPEN_MAPS,
    ADD_TO_CALENDAR,
    CALL_PHONE,
    SEND_EMAIL,
    COPY_TRACKING,
    COPY_WIFI_PASSWORD,
    COPY_CODE,
    COPY_PARKING_SPOT
}

data class QuickAction(
    val type: QuickActionType,
    val label: String,
    val value: String,
    val subtitle: String? = null,
    val eventTimeMillis: Long? = null
)
