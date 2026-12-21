package me.rerere.rikkahub.ui.components.message.tools

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.MagicWand01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.kaithub.KAIT_HUB_IMAGE_TOOL

internal object KaitHubImageToolUI : ToolUIRenderer {
    override val toolName: String = KAIT_HUB_IMAGE_TOOL

    override fun icon(context: ToolUIContext) = HugeIcons.MagicWand01

    @Composable
    override fun title(context: ToolUIContext): String =
        stringResource(R.string.kaithub_chat_image_generate)

    override fun hasSummary(context: ToolUIContext): Boolean = context.tool.isPending

    @Composable
    override fun Summary(context: ToolUIContext) {
        if (context.tool.isPending) {
            Text(
                text = stringResource(R.string.kaithub_chat_image_charge_notice),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
