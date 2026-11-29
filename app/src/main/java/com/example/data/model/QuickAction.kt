package com.example.data.model

enum class QuickActionType {
    COPY_WIFI_PASSWORD,
    COPY_TRACKING,
    COPY_CODE,
    COPY_PARKING_SPOT,
    OPEN_URL,
    CALL_PHONE,
    SEND_EMAIL
}

data class QuickAction(
    val type: QuickActionType,
    val label: String,
    val value: String
)
