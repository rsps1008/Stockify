package com.rsps1008.stockify.data

import android.util.Log
import kotlinx.coroutines.delay
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import kotlin.coroutines.cancellation.CancellationException
import javax.net.ssl.SSLHandshakeException

class CertificateValidationException(cause: Throwable) :
    IOException("TLS certificate validation failed", cause)

private fun safeLogW(tag: String, message: String, throwable: Throwable? = null) {
    try {
        if (throwable == null) Log.w(tag, message) else Log.w(tag, message, throwable)
    } catch (_: RuntimeException) {
        // Android's JVM unit-test stub throws for Log calls.
    }
}

private fun safeLogE(tag: String, message: String, throwable: Throwable? = null) {
    try {
        if (throwable == null) Log.e(tag, message) else Log.e(tag, message, throwable)
    } catch (_: RuntimeException) {
        // Android's JVM unit-test stub throws for Log calls.
    }
}

suspend fun <T> retryOnTransientNetworkFailure(
    tag: String,
    stockCode: String,
    maxAttempts: Int = 2,
    initialDelayMs: Long = 250L,
    block: suspend () -> T
): T? {
    var attempt = 1

    while (attempt <= maxAttempts) {
        try {
            return block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            if (e.containsCertificateValidationFailure()) {
                safeLogE(
                    tag,
                    "TLS certificate validation failed for $stockCode: ${e.message}",
                    e
                )
                throw CertificateValidationException(e)
            }
            if (attempt >= maxAttempts) {
                safeLogE(
                    tag,
                    "Network request failed for $stockCode after $attempt attempts: ${e.message}",
                    e
                )
                return null
            }

            safeLogW(
                tag,
                "Transient network error for $stockCode on attempt $attempt/$maxAttempts: ${e.message}; retrying"
            )
            delay(initialDelayMs * attempt)
        } catch (e: CertPathValidatorException) {
            safeLogE(
                tag,
                "TLS certificate path validation failed for $stockCode: ${e.message}",
                e
            )
            throw CertificateValidationException(e)
        } catch (e: CertificateException) {
            safeLogE(
                tag,
                "TLS certificate validation failed for $stockCode: ${e.message}",
                e
            )
            throw CertificateValidationException(e)
        } catch (e: UnknownHostException) {
            if (attempt >= maxAttempts) {
                safeLogE(
                    tag,
                    "Host resolution failed for $stockCode after $attempt attempts: ${e.message}",
                    e
                )
                return null
            }

            safeLogW(
                tag,
                "Host resolution failed for $stockCode on attempt $attempt/$maxAttempts: ${e.message}; retrying"
            )
            delay(initialDelayMs * attempt)
        } catch (e: UnresolvedAddressException) {
            if (attempt >= maxAttempts) {
                safeLogE(
                    tag,
                    "Unresolved address for $stockCode after $attempt attempts: ${e.message}",
                    e
                )
                return null
            }

            safeLogW(
                tag,
                "Unresolved address for $stockCode on attempt $attempt/$maxAttempts: ${e.message}; retrying"
            )
            delay(initialDelayMs * attempt)
        } catch (e: ConnectException) {
            if (attempt >= maxAttempts) {
                safeLogE(
                    tag,
                    "Connection failed for $stockCode after $attempt attempts: ${e.message}",
                    e
                )
                return null
            }

            safeLogW(
                tag,
                "Connection failed for $stockCode on attempt $attempt/$maxAttempts: ${e.message}; retrying"
            )
            delay(initialDelayMs * attempt)
        } catch (e: SocketTimeoutException) {
            if (attempt >= maxAttempts) {
                safeLogE(
                    tag,
                    "Timeout for $stockCode after $attempt attempts: ${e.message}",
                    e
                )
                return null
            }

            safeLogW(
                tag,
                "Timeout for $stockCode on attempt $attempt/$maxAttempts: ${e.message}; retrying"
            )
            delay(initialDelayMs * attempt)
        } catch (e: IllegalStateException) {
            if (attempt >= maxAttempts) {
                safeLogE(
                    tag,
                    "HTTP client state failure for $stockCode after $attempt attempts: ${e.message}",
                    e
                )
                return null
            }

            safeLogW(
                tag,
                "HTTP client state failure for $stockCode on attempt $attempt/$maxAttempts: ${e.message}; retrying",
                e
            )
            delay(initialDelayMs * attempt)
        }

        attempt++
    }

    return null
}

private fun Throwable.containsCertificateValidationFailure(): Boolean {
    var current: Throwable? = this
    while (current != null) {
        if (current is SSLHandshakeException ||
            current is CertPathValidatorException ||
            current is CertificateException
        ) {
            return true
        }
        current = current.cause
    }
    return false
}
