package com.olchat.app.data.server

/** The two non-secret server settings [ServerApi] needs (the URL and the display username). */
interface ServerPrefs {
    suspend fun serverUrl(): String
    suspend fun setUsername(name: String)
}

/** Production implementation backed by DataStore settings. */
class DataStoreServerPrefs(private val settings: com.olchat.app.data.settings.SettingsRepository) : ServerPrefs {
    override suspend fun serverUrl(): String = settings.current().serverUrl
    override suspend fun setUsername(name: String) = settings.setServerUsername(name)
}
