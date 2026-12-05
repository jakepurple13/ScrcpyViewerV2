import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlakyRetriesTest {
    private fun judge(failed: Int, mark: FlakyMark?, test: String = "loads[jvm]") =
        judgeRetries(mapOf(("a.B" to test) to failed)) { _, _ -> mark }

    @Test
    fun `a retry within the mark's budget passes and is logged`() {
        val result = judge(failed = 1, mark = FlakyMark(reason = "races the clock", retries = 1))
        assertEquals(emptyList(), result.overBudget)
        assertEquals(1, result.lines.size)
        assertTrue("races the clock" in result.lines.single())
    }

    @Test
    fun `more failures than the mark allows is over budget`() {
        val result = judge(failed = 2, mark = FlakyMark(reason = "races", retries = 1))
        assertEquals(listOf("a.B > loads[jvm]"), result.overBudget)
    }

    @Test
    fun `a test without a mark has no budget`() {
        val result = judge(failed = 1, mark = null)
        assertEquals(listOf("a.B > loads[jvm]"), result.overBudget)
        assertTrue("(no @Flaky found)" in result.lines.single())
    }

    @Test
    fun `a blank reason is over budget`() {
        val result = judge(failed = 1, mark = FlakyMark(reason = " ", retries = 3))
        assertEquals(listOf("a.B > loads[jvm]"), result.overBudget)
    }

    @Test
    fun `retries over the cap count as the cap`() {
        val result = judge(failed = FLAKY_MAX_RETRIES + 1, mark = FlakyMark(reason = "races", retries = 10))
        assertEquals(listOf("a.B > loads[jvm]"), result.overBudget)
    }

    @Test
    fun `the method is looked up without the jvm suffix`() {
        var asked: Pair<String, String>? = null
        judgeRetries(mapOf(("a.B" to "loads a file[jvm]") to 1)) { c, m -> asked = c to m; null }
        assertEquals("a.B" to "loads a file", asked)
    }

    @Test
    fun `no failures means nothing to judge`() {
        val result = judgeRetries(emptyMap()) { _, _ -> error("not asked") }
        assertEquals(emptyList(), result.overBudget)
        assertEquals(emptyList(), result.lines)
    }
}
