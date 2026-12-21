package me.rerere.rikkahub.ui.pages.setting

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
import me.rerere.rikkahub.data.kaithub.KaitHubAccountApi
import me.rerere.rikkahub.data.kaithub.KaitHubHttpException
import me.rerere.rikkahub.data.kaithub.KaitHubSessionRepository
import me.rerere.rikkahub.data.kaithub.TelegramLoginAttempt
import me.rerere.rikkahub.data.kaithub.TelegramLoginResult
import okhttp3.HttpUrl

internal class KaitHubAccountVM(
    private val api: KaitHubAccountApi,
    private val sessions: KaitHubSessionRepository,
) : ViewModel() {
    data class UiState(
        val busy: Boolean = false,
        val waitingForTelegram: Boolean = false,
        val restored: Boolean = false,
        val error: Int? = null,
    )

    private val mutableState = MutableStateFlow(UiState())
    val state = mutableState.asStateFlow()
    val profile = sessions.profile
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
        val result = withTimeoutOrNull(remaining * 1000) { awaitTelegram(attempt) }
            ?: throw KaitHubHttpException(410)
        mutableState.update { it.copy(waitingForTelegram = false) }
        sessions.acceptVerifiedSession(result.session(), expectedUserId = result.userId)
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

    private suspend fun awaitTelegram(attempt: TelegramLoginAttempt): TelegramLoginResult {
        while (true) {
            delay(2_000)
            api.exchangeTelegramLogin(attempt)?.let { return it }
        }
    }

    private fun runOperation(failure: Int, block: suspend () -> Unit) {
        if (state.value.busy) return
        mutableState.update { it.copy(busy = true, error = null) }
        operation = viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = if (failure == R.string.kaithub_account_error_login) {
                    when ((error as? KaitHubHttpException)?.status) {
                        403 -> R.string.kaithub_account_error_denied
                        410 -> R.string.kaithub_account_error_expired
                        429 -> R.string.kaithub_account_error_rate_limit
                        else -> failure
                    }
                } else {
                    failure
                }
                mutableState.update { it.copy(error = message) }
            } finally {
                mutableState.update { it.copy(busy = false, waitingForTelegram = false) }
            }
        }
    }
}
