package me.rerere.rikkahub.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.Model
import me.rerere.rikkahub.data.datastore.DEFAULT_ASSISTANT_ID
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findChatModelById
import me.rerere.rikkahub.data.datastore.resolveChatModel
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.kaithub.HYDROGEN_MODEL_ID
import me.rerere.rikkahub.data.kaithub.rhythmChatId
import me.rerere.rikkahub.data.kaithub.KAIT_HUB_AUTO_MODEL
import me.rerere.rikkahub.data.kaithub.effectiveReasoningLevel
import kotlin.uuid.Uuid

/**
 * 会话开始后固定在会话上的配置。
 *
 * 新会话没有这份配置，聊天页里的切换直接改助手；会话落库时从助手拍一份快照，
 * 之后的切换只影响当前会话，别处的改动不会打乱它的上下文和缓存。
 * 模式注入和 Lorebook 同样随会话固定，沿用 [Conversation.modeInjectionIds] 与 [Conversation.lorebookIds]。
 */
@Serializable
data class ConversationConfig(
    val chatModelId: Uuid? = null,
    val reasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
    val enableWebSearch: Boolean = false,
    val builtInSearch: Boolean = false, // 模型内置搜索，覆盖模型自身的开关
    val mcpServers: Set<Uuid> = emptySet(),
    val workspaceId: Uuid? = null,
    val enabledSkills: Set<String> = emptySet(),
    val workMode: Boolean = false,
    val manualSharedModel: Boolean = false,
    val allowSharedModelFallback: Boolean = false,
    val canvasMode: Boolean = false,
    @SerialName("moxySearchDisabled") val defaultSearchDisabled: Boolean = false,
)

internal val Conversation.usesDefaultWebSearch: Boolean
    get() = id == rhythmChatId || assistantId == DEFAULT_ASSISTANT_ID

internal enum class KaitHubChatMode {
    CHAT, WORK, CANVAS;

    val usesWorkTools: Boolean get() = this != CHAT
}

/** Older conversations have only workMode. Canvas also keeps workMode true for old clients. */
internal val ConversationConfig?.kaitHubMode: KaitHubChatMode
    get() = when {
        this?.canvasMode == true -> KaitHubChatMode.CANVAS
        this?.workMode == true -> KaitHubChatMode.WORK
        else -> KaitHubChatMode.CHAT
    }

internal fun Conversation.withKaitHubMode(settings: Settings, mode: KaitHubChatMode): Conversation {
    if (config.kaitHubMode == mode) return this
    val bound = bindConfig(settings)
    return bound.copy(config = checkNotNull(bound.config).copy(
        workMode = mode.usesWorkTools,
        canvasMode = mode == KaitHubChatMode.CANVAS,
    ))
}

// 内置搜索是模型的开关，不在助手上，由调用方另行填入
private fun Assistant.toConversationConfig() = ConversationConfig(
    chatModelId = chatModelId,
    reasoningLevel = reasoningLevel,
    enableWebSearch = enableWebSearch,
    mcpServers = mcpServers,
    workspaceId = workspaceId,
    enabledSkills = enabledSkills,
)

private fun Assistant.withConversationConfig(config: ConversationConfig) = copy(
    chatModelId = config.chatModelId,
    reasoningLevel = config.reasoningLevel,
    enableWebSearch = config.enableWebSearch,
    mcpServers = config.mcpServers,
    workspaceId = config.workspaceId,
    enabledSkills = config.enabledSkills,
)

/** 会话视角下的助手：会话开始后，会话持有的字段覆盖助手自身的值。 */
fun Assistant.withConversation(conversation: Conversation): Assistant {
    val config = conversation.config ?: return this
    return withConversationConfig(config).copy(
        modeInjectionIds = conversation.modeInjectionIds,
        lorebookIds = conversation.lorebookIds,
    )
}

/** 聊天页改动助手后留在会话上的部分，[updated] 是会话视角下改动后的助手。 */
fun Conversation.withAssistantUpdate(updated: Assistant, settings: Settings): Conversation {
    val previous = settings.getAssistantOf(this)
    val config = config
    val conversation = if (config == null) {
        this
    } else {
        copy(
            config = updated.toConversationConfig().copy(
                workMode = config.workMode,
                canvasMode = config.canvasMode,
                defaultSearchDisabled = config.defaultSearchDisabled,
                manualSharedModel = config.manualSharedModel,
                allowSharedModelFallback = config.allowSharedModelFallback,
                builtInSearch = if (updated.chatModelId == config.chatModelId) {
                    config.builtInSearch
                } else {
                    // 内置搜索是模型自身的能力，换模型后跟随新模型的开关
                    settings.findChatModelById(updated.chatModelId)?.tools?.contains(BuiltInTools.Search) == true
                }
            ),
            modeInjectionIds = updated.modeInjectionIds,
            lorebookIds = updated.lorebookIds,
        )
    }
    // 工作目录属于原来的工作区，换工作区后失效
    return if (updated.workspaceId != previous.workspaceId) conversation.copy(workspaceCwd = null) else conversation
}

/** 聊天页改动助手后写回助手设置的部分：会话持有的字段保持 [stored] 的原值。 */
fun Assistant.withoutConversationFields(conversation: Conversation, stored: Assistant): Assistant =
    if (conversation.config == null) {
        this
    } else {
        withConversationConfig(stored.toConversationConfig()).copy(
            modeInjectionIds = stored.modeInjectionIds,
            lorebookIds = stored.lorebookIds,
        )
    }

/** 会话所属助手自身的设置，不含会话上固定的配置；助手被删除后退回当前助手。 */
fun Settings.getStoredAssistantOf(conversation: Conversation): Assistant =
    getAssistantById(conversation.assistantId) ?: getCurrentAssistant()

/** 会话所属的助手（会话视角）。 */
fun Settings.getAssistantOf(conversation: Conversation): Assistant {
    val stored = getStoredAssistantOf(conversation).withConversation(conversation)
    val assistant = if (conversation.usesDefaultWebSearch) {
        stored.copy(enableWebSearch = conversation.config?.defaultSearchDisabled != true)
    } else stored
    if (conversation.config == null) return assistant
    // 助手自身的失效引用在读取设置时已清理，会话上固定的这份在这里滤掉
    return assistant.copy(
        mcpServers = assistant.mcpServers.filterTo(mutableSetOf()) { id -> mcpServers.any { it.id == id } },
        modeInjectionIds = assistant.modeInjectionIds
            .filterTo(mutableSetOf()) { id -> modeInjections.any { it.id == id } },
        lorebookIds = assistant.lorebookIds.filterTo(mutableSetOf()) { id -> lorebooks.any { it.id == id } },
    )
}

/** 会话使用的聊天模型；会话开始后内置搜索以会话上固定的开关为准。 */
fun Settings.getChatModelOf(conversation: Conversation): Model? {
    val rhythmModel = if (conversation.id == rhythmChatId) {
        sharedChatProvider?.models?.firstOrNull { it.modelId == HYDROGEN_MODEL_ID }
    } else null
    val assistantModel = rhythmModel ?: resolveChatModel(getStoredAssistantOf(conversation).chatModelId)
    val config = conversation.config ?: return assistantModel
    // 固定的模型被删除后退回助手当前的模型，内置搜索也跟随该模型自身的开关
    val model = findChatModelById(config.chatModelId)
        ?: return if (config.manualSharedModel) null else assistantModel
    return model.copy(
        tools = if (config.builtInSearch) model.tools + BuiltInTools.Search else model.tools - BuiltInTools.Search
    )
}

internal fun Conversation.withModelSelection(model: Model, settings: Settings): Conversation {
    val bound = bindConfig(settings)
    val existing = requireNotNull(bound.config)
    if (model.id == existing.chatModelId) return bound
    return bound.copy(config = existing.copy(
        chatModelId = model.id,
        reasoningLevel = model.effectiveReasoningLevel(existing.reasoningLevel),
        builtInSearch = BuiltInTools.Search in model.tools,
        manualSharedModel = settings.isManualSharedModel(model),
        allowSharedModelFallback = false,
    ))
}

private fun Settings.isManualSharedModel(model: Model?): Boolean =
    model != null && model.modelId != KAIT_HUB_AUTO_MODEL && sharedChatProvider?.models?.any { it.id == model.id } == true

/**
 * 把助手当前的配置固定到会话上。已经固定过的会话原样返回，
 * 只有固定的模型被删除时才改为固定助手当前的模型，之后不再跟着助手变。
 */
fun Conversation.bindConfig(settings: Settings): Conversation {
    val model = settings.getChatModelOf(this)
    val builtInSearch = model != null && BuiltInTools.Search in model.tools
    val config = config
    val manual = settings.isManualSharedModel(model)
    if (config != null) {
        if (model == null || (model.id == config.chatModelId && manual == config.manualSharedModel)) return this
        // The account catalog can still be loading when a stored conversation is opened.
        if (config.chatModelId != null && settings.sharedChatProvider == null &&
            settings.findChatModelById(config.chatModelId) == null
        ) return this
        return copy(config = config.copy(
            chatModelId = model.id, builtInSearch = builtInSearch, manualSharedModel = manual,
        ))
    }
    val assistant = settings.getAssistantOf(this)
    return copy(
        config = assistant.toConversationConfig().copy(
            chatModelId = model?.id, builtInSearch = builtInSearch, manualSharedModel = manual,
        ),
        // 旧版本允许会话单独绑定注入，这类会话保留自己的绑定
        modeInjectionIds = modeInjectionIds.ifEmpty { assistant.modeInjectionIds },
        lorebookIds = lorebookIds.ifEmpty { assistant.lorebookIds },
    )
}
