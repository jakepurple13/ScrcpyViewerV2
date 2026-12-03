package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Reply
import com.programmersbox.scrcpyviewer.agent.toCallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class ImageReplyTest {
    private val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 0, 1, 2, 3)

    @Test
    fun imageReplyIsBase64ImageContent() {
        val result = Reply.Image(png, "image/png", "serial · 2x2").toCallToolResult()
        val image = result.content.single() as ImageContent
        assertEquals("image/png", image.mimeType)
        assertEquals(Base64.getEncoder().encodeToString(png), image.data)
        assertNotEquals(true, result.isError)
    }

    @Test
    fun captionFollowsTheImage() {
        val result = Reply.Image(png, "image/png", "s", caption = "Scaled to 2x2").toCallToolResult()
        assertEquals(2, result.content.size)
        assertEquals("Scaled to 2x2", (result.content[1] as TextContent).text)
    }
}
