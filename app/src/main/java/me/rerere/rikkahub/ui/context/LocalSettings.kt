package me.rerere.rikkahub.ui.context

import androidx.compose.runtime.compositionLocalOf
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.kaithub.KaitHubAccount
import me.rerere.rikkahub.data.model.Avatar

val LocalSettings = compositionLocalOf<Settings> {
    error("No SettingsStore provided")
}

internal val LocalKaitHubProfile = compositionLocalOf<KaitHubAccount?> { null }

internal fun DisplaySetting.withKaitHubProfile(account: KaitHubAccount?): DisplaySetting {
    if (account == null) return this
    return copy(
        userNickname = userNickname.ifBlank { account.displayName.orEmpty() },
        userAvatar = if (userAvatar == Avatar.Dummy) {
            account.avatarUrl?.let { Avatar.Image(it) } ?: userAvatar
        } else {
            userAvatar
        },
    )
}
