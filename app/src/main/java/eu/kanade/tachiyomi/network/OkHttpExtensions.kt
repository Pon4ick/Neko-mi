package eu.kanade.tachiyomi.network

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import rx.Observable
import rx.SingleSubscriber
import rx.subscriptions.Subscriptions
import tachiyomi.core.network.ProgressListener as NekoProgress
import tachiyomi.core.network.ProgressResponseBody
import tachiyomi.core.network.await as nekoAwait
import tachiyomi.core.network.decodeFromJsonResponse as decodeResponse
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

interface ProgressListener : NekoProgress {
    override fun update(bytesRead: Long, contentLength: Long, done: Boolean)
}

fun OkHttpClient.newCachelessCallWithProgress(
    request: Request,
    listener: ProgressListener,
    existingSize: Long = 0L,
): Call =
    newBuilder()
        .cache(null)
        .addNetworkInterceptor { chain ->
            val current = chain.request()
            val ranged =
                if (existingSize > 0 && current.header("Range") == null) {
                    current.newBuilder().header("Range", "bytes=$existingSize-").build()
                } else current
            val response = chain.proceed(ranged)
            val offset = if (response.code == 206) existingSize else 0L
            val progress =
                object : NekoProgress {
                    override fun update(bytesRead: Long, contentLength: Long, done: Boolean) {
                        listener.update(
                            bytesRead + offset,
                            if (contentLength < 0) contentLength else contentLength + offset,
                            done,
                        )
                    }
                }
            response.newBuilder().body(ProgressResponseBody(response.body, progress)).build()
        }
        .build()
        .newCall(request)

fun Call.asObservable(): Observable<Response> = Observable.unsafeCreate { subscriber ->
    val call = clone()
    subscriber.add(Subscriptions.create { call.cancel() })
    if (!subscriber.isUnsubscribed) {
        try {
            val response = call.execute()
            if (subscriber.isUnsubscribed) response.close() else subscriber.onNext(response)
            if (!subscriber.isUnsubscribed) subscriber.onCompleted()
        } catch (e: Exception) {
            if (!subscriber.isUnsubscribed) subscriber.onError(e)
        }
    }
}

private fun Response.checked(): Response {
    if (isSuccessful) return this
    close()
    throw HttpException(code)
}

fun Call.asObservableSuccess(): Observable<Response> = asObservable().map { it.checked() }

suspend fun Call.await() = nekoAwait()

suspend fun Call.awaitSuccess() = await().checked()

fun <T> decodeFromJsonResponse(deserializer: DeserializationStrategy<T>, response: Response): T =
    with(Injekt.get<Json>()) { decodeResponse(deserializer, response) }

internal suspend fun <T> Observable<T>.awaitSingle(): T =
    suspendCancellableCoroutine { continuation ->
        val subscriber =
            object : SingleSubscriber<T>() {
                override fun onSuccess(value: T) = continuation.resume(value)

                override fun onError(error: Throwable) = continuation.resumeWithException(error)
            }
        continuation.invokeOnCancellation { subscriber.unsubscribe() }
        if (continuation.isActive) toSingle().subscribe(subscriber)
    }
