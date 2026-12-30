package com.olchat.app.data.server

import com.olchat.app.data.providers.CleartextNotAllowedException
import com.olchat.app.data.providers.OLChatJson
import com.olchat.app.data.security.KeystoreSecretStore
import com.olchat.app.data.security.SecretStore
import com.olchat.app.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * HTTP client for the OLChat server (accounts, sync and discovery). Access/refresh tokens live only in the
 * Keystore-backed [SecretStore]; nothing else is persisted here. Blocking calls run on the IO dispatcher.
 */
@Singleton
class ServerApi @Inject constructor(
    private val client: OkHttpClient,
    private val prefs: ServerPrefs,
    private val secrets: SecretStore,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    private val json = OLChatJson
    private val refreshMutex = Mutex()

    companion object {
        const val KEY_ACCESS = "server_access_token"
        const val KEY_REFRESH = "server_refresh_token"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    // ---------- session ----------

    fun isSignedIn(): Boolean = secrets.get(KEY_REFRESH) != null

    suspend fun currentBaseUrl(): String = normalizeBase(prefs.serverUrl())

    fun normalizeBase(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        val url = trimmed.toHttpUrlOrNull() ?: throw ServerException(400, "invalid_server_url", "That server address is not a valid URL.")
        if (url.scheme != "https" && url.scheme != "http") throw ServerException(400, "invalid_server_url", "The server address must start with https://")
        return trimmed
    }

    private suspend fun storeSession(auth: AuthResponse) {
        secrets.put(KEY_ACCESS, auth.accessToken)
        secrets.put(KEY_REFRESH, auth.refreshToken)
        prefs.setUsername(auth.user.username)
    }

    private fun clearSession() {
        secrets.remove(KEY_ACCESS)
        secrets.remove(KEY_REFRESH)
    }

    /** Drops the local session without contacting the server (used when the server address changes). */
    suspend fun clearLocalSession() {
        clearSession()
        prefs.setUsername("")
    }

    /** Checks that a server answers at [rawUrl] (defaults to the saved address). Returns true when healthy. */
    suspend fun testConnection(rawUrl: String? = null): Boolean {
        val base = if (rawUrl.isNullOrBlank()) currentBaseUrl() else normalizeBase(rawUrl)
        val (code, body) = send(get("$base/health"))
        if (code !in 200..299) throw errorFrom(code, body)
        return runCatching { json.parseToJsonElement(body).let { it is kotlinx.serialization.json.JsonObject && it["status"]?.toString()?.contains("ok") == true } }.getOrDefault(false)
    }

    /** Signs out locally and best-effort revokes the refresh token on the server. */
    suspend fun logout() {
        val refresh = secrets.get(KEY_REFRESH)
        val base = runCatching { currentBaseUrl() }.getOrNull()
        if (refresh != null && base != null) {
            runCatching { send(postJson("$base/auth/logout", json.encodeToString(mapOf("refreshToken" to refresh)))) }
        }
        clearSession()
        prefs.setUsername("")
    }

    suspend fun register(username: String, password: String, email: String?, inviteCode: String?): ServerUser {
        val base = currentBaseUrl()
        val payload = buildMap {
            put("username", username.trim()); put("password", password)
            if (!email.isNullOrBlank()) put("email", email.trim())
            if (!inviteCode.isNullOrBlank()) put("inviteCode", inviteCode.trim())
        }
        val auth = decodeOrThrow<AuthResponse>(sendBody(postJson("$base/auth/register", json.encodeToString(payload))))
        storeSession(auth)
        return auth.user
    }

    suspend fun login(username: String, password: String): ServerUser {
        val base = currentBaseUrl()
        val auth = decodeOrThrow<AuthResponse>(sendBody(postJson("$base/auth/login", json.encodeToString(mapOf("username" to username.trim(), "password" to password)))))
        storeSession(auth)
        return auth.user
    }

    /** Runs an authenticated request; on 401 refreshes the access token once and retries. Returns the body text. */
    private suspend fun authed(build: (base: String, token: String) -> Request): String {
        val base = currentBaseUrl()
        val access = secrets.get(KEY_ACCESS)
        if (access == null) {
            val refreshed = refreshAccess(base) ?: throw ServerException(401, "signed_out", "Sign in first.")
            return authedWith(base, refreshed, build)
        }
        return authedWith(base, access, build)
    }

    private suspend fun authedWith(base: String, access: String, build: (String, String) -> Request): String {
        val (code, body) = send(build(base, access))
        if (code in 200..299) return body
        if (code == 401) {
            val refreshed = refreshAccess(base) ?: throw ServerException(401, "session_expired", "Your session expired. Sign in again.")
            val (code2, body2) = send(build(base, refreshed))
            if (code2 in 200..299) return body2
            throw errorFrom(code2, body2)
        }
        throw errorFrom(code, body)
    }

    /** Rotates the refresh token. Refresh tokens are single-use, so concurrent callers are serialised. */
    private suspend fun refreshAccess(base: String): String? = refreshMutex.withLock {
        val refresh = secrets.get(KEY_REFRESH) ?: return null
        val (code, body) = runCatching { send(postJson("$base/auth/refresh", json.encodeToString(mapOf("refreshToken" to refresh)))) }.getOrElse { return null }
        if (code in 200..299) {
            val auth = runCatching { json.decodeFromString<AuthResponse>(body) }.getOrNull()
            if (auth != null && auth.accessToken.isNotBlank() && auth.refreshToken.isNotBlank()) {
                storeSession(auth)
                return auth.accessToken
            }
        }
        if (code == 401 || code == 403) { clearSession(); prefs.setUsername("") }
        null
    }

    // ---------- account ----------

    suspend fun me(): ServerUser = decodeOrThrow(authed { base, token -> get("$base/me", token) })

    suspend fun updateEmail(email: String?): ServerUser = decodeOrThrow(
        authed { base, token -> jsonRequest("PATCH", "$base/me", token, json.encodeToString(mapOf("email" to email))) },
    )

    suspend fun changePassword(currentPassword: String, newPassword: String) {
        authed { base, token -> jsonRequest("POST", "$base/me/password", token, json.encodeToString(mapOf("currentPassword" to currentPassword, "newPassword" to newPassword))) }
    }

    suspend fun deleteAccount(password: String) {
        authed { base, token -> jsonRequest("DELETE", "$base/me", token, json.encodeToString(mapOf("password" to password))) }
        clearSession(); prefs.setUsername("")
    }

    // ---------- sync ----------

    suspend fun syncPush(request: SyncPushRequest): SyncPushResponse = decodeOrThrow(
        authed { base, token -> jsonRequest("POST", "$base/sync/push", token, json.encodeToString(request)) },
    )

    suspend fun syncPull(since: Long): SyncPullResponse = decodeOrThrow(
        authed { base, token -> get("$base/sync/pull?since=$since", token) },
    )

    // ---------- discovery & community (public reads work signed out; likes/comments/follows need an account) ----------

    private fun enc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8")

    /** GET that attaches the bearer token when signed in (so `liked` / `isFollowing` flags are filled) and still works signed out. */
    private suspend fun publicGet(pathAndQuery: String): String =
        if (isSignedIn()) authed { base, token -> get(base + pathAndQuery, token) } else sendBody(get(currentBaseUrl() + pathAndQuery))

    suspend fun feed(): FeedResponse = decodeOrThrow(publicGet("/feed"))

    suspend fun searchCharacters(q: String = "", category: String = "", tag: String = "", sort: String = "new", page: Int = 1, pageSize: Int = 20): PagedCharacters {
        val query = buildList {
            if (q.isNotBlank()) add("q=${enc(q)}")
            if (category.isNotBlank()) add("category=${enc(category)}")
            if (tag.isNotBlank()) add("tag=${enc(tag)}")
            add("sort=${enc(sort)}"); add("page=$page"); add("pageSize=$pageSize")
        }.joinToString("&")
        return decodeOrThrow(publicGet("/characters?$query"))
    }

    suspend fun tags(): List<TagCount> = decodeOrThrow<TagListResponse>(publicGet("/tags")).items

    suspend fun categories(): List<TagCount> = decodeOrThrow<TagListResponse>(publicGet("/categories")).items

    suspend fun getCharacter(id: String): RemoteCharacter = decodeOrThrow(publicGet("/characters/${enc(id)}"))

    suspend fun comments(characterId: String, page: Int = 1, pageSize: Int = 30): CommentPage =
        decodeOrThrow(publicGet("/characters/${enc(characterId)}/comments?page=$page&pageSize=$pageSize"))

    suspend fun creator(id: String): ServerUser = decodeOrThrow(publicGet("/users/${enc(id)}"))

    suspend fun creatorCharacters(id: String, page: Int = 1, pageSize: Int = 20): PagedCharacters =
        decodeOrThrow(publicGet("/users/${enc(id)}/characters?page=$page&pageSize=$pageSize"))

    private suspend fun requireSignIn() { if (!isSignedIn()) throw ServerException(401, "signed_out", "Sign in under Settings → Account to do that.") }

    suspend fun like(characterId: String) { requireSignIn(); authed { base, token -> Request.Builder().url("$base/characters/${enc(characterId)}/like").header("Authorization", "Bearer $token").post(ByteArray(0).toRequestBody(null)).build() } }
    suspend fun unlike(characterId: String) { requireSignIn(); authed { base, token -> Request.Builder().url("$base/characters/${enc(characterId)}/like").header("Authorization", "Bearer $token").delete().build() } }

    suspend fun postComment(characterId: String, body: String): ServerComment {
        requireSignIn()
        return decodeOrThrow(authed { base, token -> jsonRequest("POST", "$base/characters/${enc(characterId)}/comments", token, json.encodeToString(mapOf("body" to body))) })
    }

    suspend fun deleteComment(commentId: String) {
        requireSignIn(); authed { base, token -> Request.Builder().url("$base/comments/${enc(commentId)}").header("Authorization", "Bearer $token").delete().build() }
    }

    suspend fun follow(userId: String) { requireSignIn(); authed { base, token -> Request.Builder().url("$base/users/${enc(userId)}/follow").header("Authorization", "Bearer $token").post(ByteArray(0).toRequestBody(null)).build() } }
    suspend fun unfollow(userId: String) { requireSignIn(); authed { base, token -> Request.Builder().url("$base/users/${enc(userId)}/follow").header("Authorization", "Bearer $token").delete().build() } }

    /** Creates (serverId == null) or updates the user's public copy of a character and returns the server row. */
    suspend fun publishCharacter(serverId: String?, row: RemoteCharacter): RemoteCharacter {
        requireSignIn()
        val body = json.encodeToString(row)
        return decodeOrThrow(authed { base, token -> if (serverId == null) jsonRequest("POST", "$base/characters", token, body) else jsonRequest("PUT", "$base/characters/${enc(serverId)}", token, body) })
    }

    suspend fun deleteRemoteCharacter(serverId: String) { requireSignIn(); authed { base, token -> Request.Builder().url("$base/characters/${enc(serverId)}").header("Authorization", "Bearer $token").delete().build() } }

    /**
     * Publishes a character. When the previously published copy no longer exists on the server (404 — e.g. it was
     * removed elsewhere or a half-finished unpublish left only a tombstone), a fresh public copy is created instead.
     */
    suspend fun publishCharacterRecovering(serverId: String?, row: RemoteCharacter): RemoteCharacter {
        if (serverId == null) return publishCharacter(null, row)
        return try {
            publishCharacter(serverId, row)
        } catch (e: ServerException) {
            if (e.status == 404) publishCharacter(null, row) else throw e
        }
    }

    /** Moderator/admin: removes any public character from the server directory. */
    suspend fun adminDeleteCharacter(characterId: String) {
        requireSignIn()
        authed { base, token -> Request.Builder().url("$base/admin/characters/${enc(characterId)}").header("Authorization", "Bearer $token").delete().build() }
    }

    /** Removes the public copy; a copy that is already gone (404) counts as removed so the local state can be cleared. */
    suspend fun deleteRemoteCharacterIfExists(serverId: String) {
        try {
            deleteRemoteCharacter(serverId)
        } catch (e: ServerException) {
            if (e.status != 404) throw e
        }
    }

    // ---------- friends (mutual) ----------

    suspend fun friends(): FriendsResponse = decodeOrThrow(publicGet("/friends"))

    suspend fun searchUsers(q: String): List<UserSearchItem> = decodeOrThrow<UserSearchResponse>(publicGet("/users/search?q=${enc(q)}")).items

    suspend fun sendFriendRequest(username: String): FriendRequestResult {
        requireSignIn()
        return decodeOrThrow(authed { base, token -> jsonRequest("POST", "$base/friends/requests", token, json.encodeToString(mapOf("username" to username))) })
    }

    suspend fun acceptFriendRequest(id: String): FriendRequestResult {
        requireSignIn()
        return decodeOrThrow(authed { base, token -> jsonRequest("POST", "$base/friends/requests/${enc(id)}/accept", token, "{}") })
    }

    suspend fun declineFriendRequest(id: String) {
        requireSignIn(); authed { base, token -> jsonRequest("POST", "$base/friends/requests/${enc(id)}/decline", token, "{}") }
    }

    suspend fun removeFriend(userId: String) {
        requireSignIn(); authed { base, token -> Request.Builder().url("$base/friends/${enc(userId)}").header("Authorization", "Bearer $token").delete().build() }
    }

    // ---------- shared group chats ----------

    suspend fun createSharedGroup(id: String, name: String, characters: List<GroupCharacterDto>): GroupDto {
        requireSignIn()
        val body = json.encodeToString(SharedGroupCreateRequest(id = id, name = name, characters = characters))
        return decodeOrThrow(authed { base, token -> jsonRequest("POST", "$base/groups", token, body) })
    }

    suspend fun sharedGroups(): List<GroupDto> = decodeOrThrow<GroupListResponse>(publicGet("/groups")).items

    suspend fun groupInvites(): List<GroupInviteDto> = decodeOrThrow<GroupInviteListResponse>(publicGet("/groups/invites")).items

    suspend fun inviteToGroup(groupId: String, userId: String): GroupInviteDto {
        requireSignIn()
        return decodeOrThrow(authed { base, token -> jsonRequest("POST", "$base/groups/${enc(groupId)}/invites", token, json.encodeToString(mapOf("userId" to userId))) })
    }

    suspend fun acceptGroupInvite(id: String): GroupDto {
        requireSignIn()
        return decodeOrThrow(authed { base, token -> jsonRequest("POST", "$base/groups/invites/${enc(id)}/accept", token, "{}") })
    }

    suspend fun declineGroupInvite(id: String) {
        requireSignIn(); authed { base, token -> jsonRequest("POST", "$base/groups/invites/${enc(id)}/decline", token, "{}") }
    }

    suspend fun cancelGroupInvite(id: String) {
        requireSignIn(); authed { base, token -> Request.Builder().url("$base/groups/invites/${enc(id)}").header("Authorization", "Bearer $token").delete().build() }
    }

    suspend fun groupMessages(groupId: String, sinceSeq: Long): List<GroupMessageDto> =
        decodeOrThrow<GroupMessagesResponse>(publicGet("/groups/${enc(groupId)}/messages?since=$sinceSeq")).items

    suspend fun sendGroupMessage(groupId: String, message: GroupMessageDto): GroupMessageDto {
        requireSignIn()
        return decodeOrThrow(authed { base, token -> jsonRequest("POST", "$base/groups/${enc(groupId)}/messages", token, json.encodeToString(message)) })
    }

    // ---------- low level ----------

    private fun get(url: String, token: String? = null): Request = Request.Builder().url(url).apply { if (token != null) header("Authorization", "Bearer $token") }.get().build()

    private fun postJson(url: String, body: String): Request = Request.Builder().url(url).post(body.toRequestBody(JSON_MEDIA)).build()

    private fun jsonRequest(method: String, url: String, token: String, body: String): Request {
        val rb = body.toRequestBody(JSON_MEDIA)
        return Request.Builder().url(url).header("Authorization", "Bearer $token").method(method, if (method == "GET") null else rb).build()
    }

    private inline fun <reified T> decodeOrThrow(body: String): T = try {
        json.decodeFromString<T>(body)
    } catch (e: Exception) {
        throw ServerException(500, "bad_response", "The server sent an unexpected response.")
    }

    /** Sends an unauthenticated request and returns the body, throwing a [ServerException] for non-2xx responses. */
    private suspend fun sendBody(request: Request): String {
        val (code, body) = send(request)
        if (code in 200..299) return body
        throw errorFrom(code, body)
    }

    private suspend fun send(request: Request): Pair<Int, String> = withContext(io) {
        try {
            client.newCall(request).execute().use { resp -> resp.code to resp.body?.string().orEmpty() }
        } catch (e: CleartextNotAllowedException) {
            throw ServerException(400, "cleartext_blocked", "Plain http:// is only allowed for local network servers. Use https:// for public servers.")
        } catch (e: IOException) {
            throw ServerException(0, "network", "Can't reach the server. Check your connection and the server address.")
        } catch (e: IllegalArgumentException) {
            throw ServerException(400, "invalid_server_url", "That server address is not valid.")
        }
    }

    private fun errorFrom(code: Int, body: String): ServerException {
        val parsed = runCatching { json.decodeFromString<ServerErrorEnvelope>(body).error }.getOrNull()
        if (parsed != null && parsed.message.isNotBlank()) return ServerException(code, parsed.code.ifBlank { "error" }, parsed.message)
        return when {
            code == 429 -> ServerException(code, "rate_limited", "Too many attempts. Wait a minute and try again.")
            code == 413 -> ServerException(code, "too_large", "That is too large for the server.")
            code >= 500 -> ServerException(code, "server_error", "The server had a problem. Try again in a moment.")
            else -> ServerException(code, "error", "The server rejected the request (error $code).")
        }
    }
}

