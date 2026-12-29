package com.olchat.app.ui.screens.chat

/** State of the hands-free voice call overlay (mic listening, speaking, muted, last recognized words). */
data class CallUi(
    val active: Boolean = false,
    val listening: Boolean = false,
    val speaking: Boolean = false,
    val muted: Boolean = false,
    val speechAvailable: Boolean = true,
    val heard: String? = null,
    val error: String? = null,
    /** Character id whose reply is currently being spoken (null = the chat's first character). */
    val speakingCharacterId: String? = null,
)
