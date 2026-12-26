package me.rerere.rikkahub.ui.pages.setting

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.withCoreAutoMemory
import me.rerere.rikkahub.data.kaithub.KaitHubAccountApi
import me.rerere.rikkahub.data.kaithub.KaitHubHttpException
import me.rerere.rikkahub.data.kaithub.KaitHubLocalSessionException
import me.rerere.rikkahub.data.kaithub.KaitHubModelCatalogEdit
import me.rerere.rikkahub.data.kaithub.KaitHubSession
import me.rerere.rikkahub.data.kaithub.KaitHubSessionRepository
import me.rerere.rikkahub.data.kaithub.TelegramLoginAttempt
import me.rerere.rikkahub.data.kaithub.TelegramLoginResult
import okhttp3.HttpUrl
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal class KaitHubAccountVM(
    private val api: KaitHubAccountApi,
    private val sessions: KaitHubSessionRepository,
    private val settingsStore: SettingsStore,
) : ViewModel() {
    data class UiState(
        val busy: Boolean = false,
        val waitingForTelegram: Boolean = false,
        val restored: Boolean = false,
        val error: Int? = null,
        val httpStatus: Int? = null,
    )

    private val mutableState = MutableStateFlow(UiState())
    val state = mutableState.asStateFlow()
    val profile = sessions.profile
    internal val historyStatus = api.historyStatus
    private val browser = Channel<HttpUrl>(Channel.CONFLATED)
    val browserRequests = browser.receiveAsFlow()
    private var operation: Job? = null

    init {
        restore()
    }

    fun restore() = runOperation(R.string.kaithub_account_error_restore) {
        sessions.restore()
        mutableState.update { it.copy(restored = true) }
    }

    fun signIn() = runOperation(R.string.kaithub_account_error_login) {
        val attempt = api.startTelegramLogin()
        val remaining = (attempt.expiresAt - System.currentTimeMillis() / 1000).coerceIn(0, 300)
        if (remaining == 0L) throw KaitHubHttpException(410)
        val url = attempt.authorizationUrl
        mutableState.update { it.copy(waitingForTelegram = true) }
        browser.send(url)
        val result = loginStep(R.string.kaithub_account_error_exchange) {
            withTimeoutOrNull(remaining * 1000) { awaitTelegram(attempt) }
                ?: throw KaitHubHttpException(410)
        }
        mutableState.update { it.copy(waitingForTelegram = false) }
        loginStep(R.string.kaithub_account_error_profile) {
            acceptVerifiedAfterTelegram(result)
        }
    }

    fun cancelLogin(browserUnavailable: Boolean = false) {
        if (!state.value.waitingForTelegram) return
        operation?.cancel()
        mutableState.update {
            it.copy(
                waitingForTelegram = false,
                error = if (browserUnavailable) R.string.kaithub_account_error_browser else null,
            )
        }
    }

    fun signOut() = runOperation(R.string.kaithub_account_error_logout_server) {
        sessions.signOut(api::revokeSession)
        mutableState.update { it.copy(restored = true) }
    }

    fun signOutLocally() = runOperation(R.string.kaithub_account_error_logout) {
        sessions.clearLocalSession()
        mutableState.update { it.copy(restored = true) }
    }

    fun setCoreAutoMemory(userId: String, enabled: Boolean) = runOperation(R.string.kaithub_core_auto_memory_error) {
        if (sessions.sessionFor(userId) == null) throw KaitHubHttpException(401)
        settingsStore.update { it.withCoreAutoMemory(enabled, System.currentTimeMillis()) }
    }

    suspend fun adminModelCatalog(userId: String) =
        api.modelCatalog(requireAdminSession(userId), admin = true)

    suspend fun updateAdminCatalog(userId: String, expectedRevision: Long, edit: KaitHubModelCatalogEdit) =
        api.updateModelCatalog(requireAdminSession(userId), expectedRevision, edit)

    private suspend fun requireAdminSession(userId: String): KaitHubSession {
        val account = profile.value?.account
        if (account == null || account.userId != userId || account.role != "admin") throw KaitHubHttpException(403)
        return sessions.sessionFor(userId) ?: throw KaitHubHttpException(401)
    }

    private suspend fun acceptVerifiedAfterTelegram(result: TelegramLoginResult) {
        val session = result.session()
        repeat(3) { attempt ->
            try {
                sessions.acceptVerifiedSession(session, expectedUserId = result.userId)
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (attempt == 2 || !error.isTemporaryPollFailure()) throw error
                // Telegram confirmation has already consumed the one-time poll token.
                // Retry the account profile check with the same verified session.
                delay(2_000L * (attempt + 1))
            }
        }
    }

    private suspend fun awaitTelegram(attempt: TelegramLoginAttempt): TelegramLoginResult {
        var connectionInterrupted = false
        while (true) {
            // The outer login deadline still limits the whole attempt to Telegram's TTL.
            delay(if (connectionInterrupted) 10_000L else 2_000L)
            val result = try {
                api.exchangeTelegramLogin(attempt).also { connectionInterrupted = false }
            } catch (error: Exception) {
                if (!error.isTemporaryPollFailure()) throw error
                // Mobile networks can drop during the browser hand-off. Keep the
                // one-time login attempt alive, but back off while offline.
                connectionInterrupted = true
                continue
            }
            if (result != null) return result
        }
    }

    private fun Exception.isTemporaryPollFailure(): Boolean = when (this) {
        is KaitHubHttpException -> status in listOf(408, 502, 503, 504)
        is ConnectException, is SocketTimeoutException, is SocketException, is UnknownHostException -> true
        else -> false
    }

    private class LoginStepFailure(val messageId: Int, val failure: Exception) : Exception(failure)

    private suspend fun <T> loginStep(messageId: Int, block: suspend () -> T): T = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: KaitHubLocalSessionException) {
        throw LoginStepFailure(R.string.kaithub_account_error_local_session, error)
    } catch (error: Exception) {
        throw LoginStepFailure(messageId, error)
    }

    private fun runOperation(failure: Int, block: suspend () -> Unit) {
        if (state.value.busy) return
        mutableState.update { it.copy(busy = true, error = null, httpStatus = null) }
        operation = viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val step = error as? LoginStepFailure
                val cause = step?.failure ?: error
                val status = (cause as? KaitHubHttpException)?.status
                val message = if (failure == R.string.kaithub_account_error_login) {
                    when (status) {
                        403 -> R.string.kaithub_account_error_denied
                        410 -> R.string.kaithub_account_error_expired
                        429 -> R.string.kaithub_account_error_rate_limit
                        else -> step?.messageId ?: failure
                    }
                } else {
                    failure
                }
                // Do not log exception messages, response bodies, URLs or credentials.
                Log.w("KaitHubAccount", "Operation failed. messageId=$message http=$status type=${cause.javaClass.simpleName}")
                mutableState.update { it.copy(error = message, httpStatus = status) }
            } finally {
                mutableState.update { it.copy(busy = false, waitingForTelegram = false) }
            }
        }
    }
}
