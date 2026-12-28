package me.rerere.rikkahub.data.kaithub

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler
import me.rerere.rikkahub.data.ai.mcp.McpManager
import me.rerere.rikkahub.di.appModule
import me.rerere.rikkahub.di.dataSourceModule
import me.rerere.rikkahub.di.repositoryModule
import me.rerere.rikkahub.di.viewModelModule
import me.rerere.rikkahub.service.BackgroundShellManager
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.service.MediaCreationService
import me.rerere.rikkahub.service.subscribeToRhythmResults
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceTerminalSessionManager
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** One signed-in runtime. The process-wide Android components still use the guest graph. */
internal class AccountChatGraph(
    context: Context,
    store: AccountLocalStore,
    sessions: KaitHubSessionRepository,
    api: KaitHubAccountApi,
    session: KaitHubSession?,
) {
    val application: KoinApplication = koinApplication {
        androidContext(context.applicationContext)
        modules(
            appModule(forAccount = true),
            viewModelModule(forAccount = true),
            dataSourceModule(store),
            repositoryModule(store),
            module {
                single { sessions }
                single { api }
                if (session != null) {
                    single { KaitHubCoreMemory(api, session) }
                    single {
                        KaitHubMoxyTaskInfo(api, session) {
                            subscribeToRhythmResults(context.applicationContext)
                        }
                    }
                    single { KaitHubSharedChat(api, session, context.applicationContext) }
                    single { KaitHubWorkFiles(api, session) }
                }
            },
        )
    }

    private val koin = application.koin
    private val scope = koin.get<AppScope>()

    private val historyJob = session?.let { activeSession ->
        scope.launch(Dispatchers.IO) {
            val sync = KaitHubHistorySync(store, api, activeSession, koin.get<ChatService>())
            try {
                ProcessLifecycleOwner.get().lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    sync.run()
                }
            } finally {
                api.clearHistoryStatus(store.userId)
            }
        }
    }

    init {
        koin.getOrNull<KaitHubSharedChat>()?.let { sharedChat ->
            scope.launch {
                ProcessLifecycleOwner.get().lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    api.catalogUpdates.collect {
                        sharedChat.refresh(store.settingsStore)
                        val settings = store.settingsStore.settingsFlow.value
                        if (settings.sharedChatProvider != null && settings.coreAutoMemorySince.isNotEmpty()) {
                            koin.get<MemoryConsolidationScheduler>().resumePending()
                        }
                    }
                }
            }
        }
        scope.launch(Dispatchers.IO) {
            koin.get<MediaCreationService>().resumePending()
            koin.get<MemoryConsolidationScheduler>().resumePending()
        }
        scope.launch {
            val scheduler = koin.get<MemoryConsolidationScheduler>()
            ProcessLifecycleOwner.get().lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    awaitCancellation()
                } finally {
                    if (scope.coroutineContext.job.isActive) scheduler.onAppHidden()
                }
            }
        }
    }

    suspend fun shutdown() {
        historyJob?.cancelAndJoin()
        // Stop network calls that can hold a chat job open during cancellation.
        val client = koin.get<OkHttpClient>()
        client.dispatcher.cancelAll()
        koin.getOrNull<KaitHubCoreMemory>()?.close()
        koin.getOrNull<KaitHubSharedChat>()?.close()
        koin.get<McpManager>().shutdown()
        koin.get<ChatService>().shutdown()
        koin.get<MemoryConsolidationScheduler>().shutdown()
        scope.coroutineContext.job.cancelAndJoin()
        koin.get<WorkspaceTerminalSessionManager>().shutdown()
        koin.get<BackgroundShellManager>().shutdown()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
        application.close()
    }
}
