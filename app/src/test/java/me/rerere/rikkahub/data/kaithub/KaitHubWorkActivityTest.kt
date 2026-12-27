package me.rerere.rikkahub.data.kaithub

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.message.MessagePartBlock
import me.rerere.rikkahub.ui.components.message.ThinkingStep
import me.rerere.rikkahub.ui.components.message.groupMessageParts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Instant

class KaitHubWorkActivityTest {
    private val now = Instant.fromEpochSeconds(100)
    private val read = UIMessagePart.Tool("read", "read_work_document", "{}")
    private val save = UIMessagePart.Tool("save", "create_work_canvas", "{}")

    @Test
    fun showsOnlyTheToolThatHasStarted() {
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(read, save))
        assertNull(message.runningWorkAction())
        val reading = read.copy(startedAt = now)
        assertEquals(
            R.string.kaithub_work_activity_read_source,
            message.copy(parts = listOf(reading, save)).runningWorkAction(),
        )
        val finished = reading.copy(finishedAt = now, output = listOf(UIMessagePart.Text("source")))
        val waiting = save.copy(approvalState = ToolApprovalState.Pending)
        assertNull(message.copy(parts = listOf(finished, waiting)).runningWorkAction())
        assertEquals(
            R.string.kaithub_work_activity_save_canvas,
            message.copy(parts = listOf(finished, save.copy(startedAt = now))).runningWorkAction(),
        )
    }

    @Test
    fun groupsWorkDetailsWithoutHidingContentOrDroppingApprovals() {
        val note = UIMessagePart.Text("Reviewing the document")
        val answer = UIMessagePart.Text("The revision is ready")
        val waiting = save.copy(approvalState = ToolApprovalState.Pending)
        val parts = listOf(read, note, waiting, answer)

        assertEquals(2, parts.groupMessageParts().filterIsInstance<MessagePartBlock.ThinkingBlock>().size)
        val blocks = parts.groupMessageParts(compactWorkDetails = true)
        assertEquals(listOf(note, answer), blocks.filterIsInstance<MessagePartBlock.ContentBlock>().map { it.part })
        assertEquals(
            MessagePartBlock.ThinkingBlock(listOf(ThinkingStep.ToolStep(read), ThinkingStep.ToolStep(waiting))),
            blocks.last(),
        )
    }
}
