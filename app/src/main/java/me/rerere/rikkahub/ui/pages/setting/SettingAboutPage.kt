package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Code
import me.rerere.hugeicons.stroke.File02
import me.rerere.hugeicons.stroke.Github
import me.rerere.rikkahub.BuildConfig
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.nav.KaitHubScaffold
import me.rerere.rikkahub.ui.components.nav.KaitHubTopBar
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.openUrl
import me.rerere.rikkahub.utils.plus

private const val KaitHubSource = "https://github.com/romanpobeda197-ship-it/AIHUB"

@Composable
fun SettingAboutPage() {
    val context = LocalContext.current
    val navController = LocalNavController.current
    KaitHubScaffold(
        topBar = {
            KaitHubTopBar(
                title = { Text(stringResource(R.string.about_page_title)) },
                navigationIcon = { BackButton() },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Image(
                        painter = painterResource(R.drawable.kaithub_launcher),
                        contentDescription = null,
                        modifier = Modifier.size(104.dp),
                    )
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
                }
            }
            item {
                CardGroup {
                    item(
                        modifier = if (BuildConfig.DEBUG) {
                            Modifier.combinedClickable(
                                onClick = {},
                                onLongClick = { navController.navigate(Screen.Debug) },
                            )
                        } else Modifier,
                        leadingContent = { CardGroupIcon(HugeIcons.Code) },
                        headlineContent = { Text(stringResource(R.string.about_page_version)) },
                        supportingContent = { Text("${BuildConfig.VERSION_NAME} / ${BuildConfig.VERSION_CODE}") },
                    )
                    item(
                        onClick = { context.openUrl(KaitHubSource) },
                        leadingContent = { CardGroupIcon(HugeIcons.Github) },
                        headlineContent = { Text(stringResource(R.string.about_page_github)) },
                    )
                    item(
                        onClick = { context.openUrl("$KaitHubSource/blob/codex/kaithub-v05/LICENSE") },
                        leadingContent = { CardGroupIcon(HugeIcons.File02) },
                        headlineContent = { Text(stringResource(R.string.about_page_license)) },
                        supportingContent = { Text(stringResource(R.string.kaithub_license_attribution)) },
                    )
                }
            }
        }
    }
}
