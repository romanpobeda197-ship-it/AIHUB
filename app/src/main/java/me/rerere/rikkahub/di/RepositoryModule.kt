package me.rerere.rikkahub.di

import android.content.Context
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.files.ChatDraftStore
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.WorkspaceStorageFactory
import me.rerere.rikkahub.data.kaithub.ACCOUNT_FILES_DIRECTORY
import me.rerere.rikkahub.data.kaithub.AndroidKaitHubSessionStore
import me.rerere.rikkahub.data.kaithub.AccountLocalStores
import me.rerere.rikkahub.data.kaithub.AccountLocalStore
import me.rerere.rikkahub.data.kaithub.KAIT_HUB_CORE_ORIGIN
import me.rerere.rikkahub.data.kaithub.KaitHubAccountApi
import me.rerere.rikkahub.data.kaithub.KaitHubSessionRepository
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FavoriteRepository
import me.rerere.rikkahub.data.repository.FilesRepository
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.data.repository.GenMediaRepository
import me.rerere.rikkahub.data.repository.MediaCreationRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.TranslationHistoryRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.sync.importer.DeepSeekMigrator
import me.rerere.workspace.RootfsInstaller
import me.rerere.workspace.WorkspaceManager
import me.rerere.workspace.ssh.SshConnectionPool
import org.koin.dsl.module
import org.koin.dsl.onClose

internal val kaitHubAuthModule = module {
    single { KaitHubAccountApi() }
    single { AccountLocalStores(get(), KAIT_HUB_CORE_ORIGIN) }
    single {
        KaitHubSessionRepository(
            api = get<KaitHubAccountApi>(),
            store = AndroidKaitHubSessionStore(get()),
            accountStorage = get<AccountLocalStores>(),
        )
    }
}

internal fun repositoryModule(account: AccountLocalStore? = null) = module {
    single {
        ConversationRepository(get(), get(), get(), get(), get(), get())
    }

    single {
        FolderRepository(get(), get())
    }

    single {
        MemoryRepository(get())
    }

    single {
        TranslationHistoryRepository(get())
    }

    single {
        GenMediaRepository(get())
    }

    single {
        val context: Context = get()
        MediaCreationRepository(
            database = get(),
            dao = get(),
            json = get(),
            filesRoot = account?.filesRoot ?: context.filesDir,
            excludedDirectory = ACCOUNT_FILES_DIRECTORY.takeIf { account == null },
        )
    }

    single {
        FilesRepository(get())
    }

    single {
        FavoriteRepository(get())
    }

    single {
        val context: Context = get()
        account?.workspaceManager ?: WorkspaceStorageFactory.create(context)
    }

    single {
        RootfsInstaller(get())
    }

    single {
        SshConnectionPool()
    } onClose { it?.close() }

    single {
        WorkspaceRepository(get(), get(), get(), get(), get())
    }

    single {
        account?.filesManager ?: FilesManager(get(), get(), appScope = get<AppScope>())
    }

    single {
        account?.chatDraftStore ?: ChatDraftStore(get(), get())
    }

    single {
        val context: Context = get()
        SkillManager(context, get(), account?.filesRoot ?: context.filesDir)
    }

    single {
        DeepSeekMigrator(get(), get(), get(), get())
    }
}
