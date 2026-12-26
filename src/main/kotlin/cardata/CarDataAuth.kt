package io.konektis.cardata

import io.klogging.Klogging
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.parameters
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import kotlin.time.Duration.Companion.seconds

data class DeviceCodeResponse(
    val deviceCode: String, val userCode: String, val verificationUri: String, val intervalSeconds: Int,
    val expiresInSeconds: Int = 600,
)

data class TokenResponse(
    val idToken: String, val refreshToken: String?, val expiresInSeconds: Int, val gcid: String?,
)

private val authJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

@Serializable
private data class DeviceCodeBody(
    @SerialName("device_code") val deviceCode: String,
    @SerialName("user_code") val userCode: String,
    @SerialName("verification_uri") val uri: String? = null,
    /** With the code filled in. */
    @SerialName("verification_uri_complete") val completeUri: String? = null,
    val interval: Int = 5,
    @SerialName("expires_in") val expiresIn: Int = 600,
)

/** What the token endpoint answers: a token, or an [error]. */
@Serializable
private data class TokenBody(
    val error: String? = null,
    @SerialName("id_token") val idToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Int = 3600,
    val gcid: String? = null,
)

fun parseDeviceCodeResponse(body: String): DeviceCodeResponse? = runCatching {
    val answer = authJson.decodeFromString<DeviceCodeBody>(body)
    DeviceCodeResponse(answer.deviceCode, answer.userCode, answer.completeUri ?: answer.uri ?: return null, answer.interval, answer.expiresIn)
}.getOrNull()

/** Parse a token endpoint success body. Returns null for error bodies (e.g. authorization_pending). */
fun parseTokenResponse(body: String): TokenResponse? {
    val answer = runCatching { authJson.decodeFromString<TokenBody>(body) }.getOrNull()?.takeIf { it.error == null }
    return answer?.idToken?.let { TokenResponse(it, answer.refreshToken, answer.expiresIn, answer.gcid) }
}

/**
 * True when a refresh was refused for good, so only a new approval helps. BMW answers `invalid_request`
 * as well as the standard `invalid_grant`. Outages and rate limits are worth a retry instead.
 */
fun isLoginRefused(status: Int, body: String): Boolean {
    if (status != 400 && status != 401) return false
    val error = errorOf(body)
    return error == "invalid_grant" || error == "invalid_request"
}

private fun errorOf(body: String): String? = runCatching { authJson.decodeFromString<TokenBody>(body).error }.getOrNull()

/** BMW understood the request and won't have it, as opposed to an outage or a rate limit. */
private fun isRefusal(status: Int) = status in 400..499 && status != 408 && status != 429

/** True when [expiresAt] is within [marginSeconds] of [now] (so we should refresh proactively). */
fun needsRefresh(expiresAt: Instant, now: Instant, marginSeconds: Long): Boolean =
    !expiresAt.minusSeconds(marginSeconds).isAfter(now)

/**
 * OAuth client for BMW CarData (Device Code Flow with PKCE). One-time [ensureAuthorized] bootstrap
 * persists a refresh token; [currentIdToken] mints/refreshes the ~1h ID token used as the MQTT password.
 * Pure parsing/timing live in the top-level helpers above.
 */
class CarDataAuth(
    private val config: CarDataConfig,
    private val tokenStore: CarDataTokenStore,
    private val http: HttpClient,
    private val report: (CarState) -> Unit = {},
    private val now: () -> Instant = Instant::now,
) : Klogging {

    @Volatile private var cached: TokenResponse? = null
    @Volatile private var expiresAt: Instant = Instant.EPOCH
    /** BMW refused the stored login. It stays stored until a new approval replaces it. */
    @Volatile private var loginRefused = false

    /** PKCE pair: a high-entropy verifier and its S256 challenge (both base64url, no padding). */
    private fun pkce(): Pair<String, String> {
        val verifierBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(verifierBytes)
        val challengeBytes = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(challengeBytes)
        return verifier to challenge
    }

    /** Bootstrap once via the device-code flow; no-op while there is a stored login that BMW has not refused. */
    suspend fun ensureAuthorized() {
        if (!loginRefused && tokenStore.get(config.clientId) != null) return
        val (verifier, challenge) = pkce()
        val deviceResponse = http.submitForm(CarDataEndpoints.DEVICE_CODE_URL, parameters {
            append("client_id", config.clientId)
            append("response_type", "device_code")
            append("scope", CarDataEndpoints.SCOPE)
            append("code_challenge", challenge)
            append("code_challenge_method", "S256")
        })
        val deviceBody = deviceResponse.bodyAsText()
        if (isRefusal(deviceResponse.status.value))
            throw CarLoginException(CarFailure.login_refused, "BMW refused to start an approval: $deviceBody")
        val dc = parseDeviceCodeResponse(deviceBody)
            ?: error("CarData device-code request failed: $deviceBody")
        logger.warn(
            "BMW CarData: authorize this server — open ${dc.verificationUri} and enter code ${dc.userCode}"
        )
        val deadline = now().plusSeconds(dc.expiresInSeconds.toLong())
        // The page shows this as a link, so only pass on an address that is safe to open.
        val url = dc.verificationUri.takeIf { it.startsWith("https://", ignoreCase = true) }
        report(CarState.ApprovalNeeded(url, dc.userCode, deadline.toEpochMilli()))
        while (now().isBefore(deadline)) {
            delay(dc.intervalSeconds.seconds)
            if (exchange(dc, verifier)) {
                logger.info("BMW CarData: device authorized")
                report(CarState.Connecting)
                return
            }
        }
        throw CarLoginException(CarFailure.approval_expired, "the code was not approved in time")
    }

    /** True once the approval is given. Not cancellable: BMW hands out this login only once, so it must be stored. */
    private suspend fun exchange(dc: DeviceCodeResponse, verifier: String): Boolean = withContext(NonCancellable) {
        val body = try {
            http.submitForm(CarDataEndpoints.TOKEN_URL, parameters {
                append("client_id", config.clientId)
                append("device_code", dc.deviceCode)
                append("grant_type", CarDataEndpoints.GRANT_DEVICE_CODE)
                append("code_verifier", verifier)
            }).bodyAsText()
        } catch (e: Exception) {
            // Keep the code: someone may be entering it right now.
            logger.warn("BMW CarData: could not ask whether the approval was given: ${e.message}")
            return@withContext false
        }
        val token = parseTokenResponse(body) ?: when (errorOf(body)) {
            "expired_token" -> throw CarLoginException(CarFailure.approval_expired, "the code was not approved in time")
            "access_denied" -> throw CarLoginException(CarFailure.login_refused, "the approval was declined")
            else -> return@withContext false // not approved yet, or a passing problem
        }
        cache(token)
        tokenStore.save(
            config.clientId,
            token.refreshToken ?: error("CarData token had no refresh_token"),
            token.gcid,
        )
        loginRefused = false
        true
    }

    /** A valid ID token, refreshing proactively before it expires. */
    suspend fun currentIdToken(): String {
        val c = cached
        if (c != null && !needsRefresh(expiresAt, now(), REFRESH_MARGIN_SECONDS)) return c.idToken
        return refresh().idToken
    }

    /** The account id (GCID) used as the MQTT username; learned during authorization. */
    suspend fun gcid(): String =
        tokenStore.get(config.clientId)?.gcid ?: error("CarData GCID unknown (not authorized yet)")

    /** Not cancellable: once BMW answers, the old refresh token no longer works, so the new one must be stored. */
    private suspend fun refresh(): TokenResponse = withContext(NonCancellable) {
        val stored = tokenStore.get(config.clientId) ?: error("CarData not authorized")
        val response = http.submitForm(CarDataEndpoints.TOKEN_URL, parameters {
            append("grant_type", CarDataEndpoints.GRANT_REFRESH)
            append("refresh_token", stored.refreshToken)
            append("client_id", config.clientId)
        })
        val body = response.bodyAsText()
        val token = parseTokenResponse(body) ?: run {
            loginRefused = isLoginRefused(response.status.value, body)
            error("CarData token refresh failed: $body" + if (loginRefused) " — a new approval is needed" else "")
        }
        cache(token)
        // Persist a rotated refresh token if the response carried one; keep the known GCID otherwise.
        tokenStore.save(config.clientId, token.refreshToken ?: stored.refreshToken, token.gcid ?: stored.gcid)
        token
    }

    private fun cache(token: TokenResponse) {
        cached = token
        expiresAt = now().plusSeconds(token.expiresInSeconds.toLong())
    }

    companion object {
        const val REFRESH_MARGIN_SECONDS = 300L
    }
}
