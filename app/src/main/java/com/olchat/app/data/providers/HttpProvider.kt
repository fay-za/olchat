package com.olchat.app.data.providers

import com.olchat.app.domain.provider.ChatEvent
import com.olchat.app.domain.provider.ChatProvider
import com.olchat.app.domain.provider.ProviderError
import com.olchat.app.domain.provider.ProviderErrorKind
import com.olchat.app.domain.provider.ProviderException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/** Shared OkHttp plumbing: cleartext guard, streaming flow with clean cancellation, error mapping, safe retries. */
abstract class HttpProvider(
    protected val client: OkHttpClient,
    protected val json: Json,
    protected val io: CoroutineDispatcher,
) : ChatProvider {

    protected val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    protected fun postJson(url: String, body: String, headers: Map<String, String>): Request {
        checkCleartext(url)
        val b = Request.Builder().url(url).post(body.toRequestBody(jsonMediaType))
        headers.forEach { (k, v) -> b.header(k, v) }
        return b.build()
    }

    protected fun get(url: String, headers: Map<String, String>): Request {
        checkCleartext(url)
        val b = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> b.header(k, v) }
        return b.build()
    }

    private fun checkCleartext(url: String) {
        if (!CleartextPolicy.isAllowed(url)) throw CleartextNotAllowedException()
    }

    /** Non-streaming call with explicit error mapping and safe retry (only for idempotent metadata calls). */
    protected suspend fun executeText(block: () -> Request): String = retrySafe {
        withContext(io) {
            val request = try {
                block()
            } catch (e: CleartextNotAllowedException) {
                throw ProviderException(ProviderErrors.fromThrowable(e))
            }
            try {
                client.newCall(request).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) throw ProviderException(mapHttpError(resp.code, text))
                    text
                }
            } catch (e: ProviderException) {
                throw e
            } catch (e: Exception) {
                throw ProviderException(ProviderErrors.fromThrowable(e))
            }
        }
    }

    protected open fun mapHttpError(code: Int, body: String): ProviderError = ProviderErrors.fromHttp(code, body)

    /**
     * Streams a request on OkHttp's dispatcher thread. Cancelling the collecting coroutine cancels the call;
     * [handle] receives each complete line (without the trailing newline). Non-2xx responses become an Error event.
     */
    protected fun lineStream(requestFactory: () -> Request, mapError: (Int, String) -> ProviderError = { c, b -> ProviderErrors.fromHttp(c, b) }, handle: (resp: Response, emit: (ChatEvent) -> Unit) -> Unit): Flow<ChatEvent> {
        val request = try {
            requestFactory()
        } catch (e: Exception) {
            return flowOf(ChatEvent.Error(ProviderErrors.fromThrowable(e)))
        }
        return callbackFlow {
            val call = client.newCall(request)
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!call.isCanceled()) trySendBlocking(ChatEvent.Error(ProviderErrors.fromThrowable(e, streaming = true)))
                    close()
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        try {
                            if (!resp.isSuccessful) {
                                val body = resp.body?.string().orEmpty()
                                trySendBlocking(ChatEvent.Error(mapError(resp.code, body)))
                            } else {
                                handle(resp) { event -> trySendBlocking(event) }
                            }
                        } catch (e: IOException) {
                            if (!call.isCanceled()) trySendBlocking(ChatEvent.Error(ProviderErrors.fromThrowable(e, streaming = true)))
                        } catch (e: Exception) {
                            if (!call.isCanceled()) trySendBlocking(ChatEvent.Error(ProviderError(ProviderErrorKind.UNKNOWN, ProviderError.defaultMessage(ProviderErrorKind.UNKNOWN), details = e.toString().take(500))))
                        }
                    }
                    close()
                }
            })
            awaitClose { call.cancel() }
        }.flowOn(io)
    }

    /** Reads lines from the body until EOF, calling [onLine] for each. */
    protected fun readLines(resp: Response, onLine: (String) -> Unit) {
        val source = resp.body?.source() ?: return
        while (true) {
            val line = source.readUtf8Line() ?: break
            onLine(line)
        }
    }
}
