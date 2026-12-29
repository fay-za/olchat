package com.olchat.app.domain.util

/** Injectable wall clock so time-dependent logic is unit-testable. */
fun interface AppClock {
    fun now(): Long

    companion object {
        val SYSTEM = AppClock { System.currentTimeMillis() }
    }
}
