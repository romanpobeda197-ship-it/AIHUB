package me.rerere.rikkahub.di

import android.content.Context
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.files.ChatDraftStore
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.WorkspaceStorageFactory
import me.rerere.rikkahub.data.kaithub.AndroidKaitHubSessionStore
import me.rerere.rikkahub.data.kaithub.AccountLocalStores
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

val repositoryModule = module {
    single { KaitHubAccountApi() }
    single { AccountLocalStores(get(), KAIT_HUB_CORE_ORIGIN) }
    single {
        KaitHubSessionRepository(
            api = get<KaitHubAccountApi>(),
            store = AndroidKaitHubSessionStore(get()),
            accountStorage = get<AccountLocalStores>(),
        )
    }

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
        MediaCreationRepository(context = get(), database = get(), dao = get(), json = get())
    }

    single {
        FilesRepository(get())
    }

    single {
        FavoriteRepository(get())
    }

    single {
        val context: Context = get()
        WorkspaceStorageFactory.create(context)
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
        FilesManager(get(), get(), appScope = get<AppScope>())
    }

    single {
        ChatDraftStore(get(), get())
    }

    single {
        SkillManager(get(), get())
    }

    single {
        DeepSeekMigrator(get(), get(), get(), get())
    }
}
