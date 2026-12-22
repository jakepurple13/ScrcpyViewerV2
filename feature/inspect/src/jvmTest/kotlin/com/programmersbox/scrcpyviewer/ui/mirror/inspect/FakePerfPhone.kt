package com.programmersbox.scrcpyviewer.ui.mirror.inspect

/** A recorded API 31 output under /perf in the test resources. */
fun perfRes(name: String): String = checkNotNull(FakePerfPhone::class.java.getResource("/perf/$name")) { name }.readText()

/** framestats text with one frame per vsync in [vsyncs], each [ms] long, and "Total frames rendered: [total]". */
fun framestats(vsyncs: LongRange, ms: Long = 8, total: Int = vsyncs.count()) = buildString {
    append("Total frames rendered: $total\n---PROFILEDATA---\n")
    append("Flags,FrameTimelineVsyncId,IntendedVsync,Vsync,InputEventId,HandleInputStart,AnimationStart,PerformTraversalsStart,DrawStart,FrameDeadline,FrameInterval,FrameStartTime,SyncQueued,SyncStart,IssueDrawCommandsStart,SwapBuffers,FrameCompleted,\n")
    for (v in vsyncs) {
        val start = v * 16_666_666
        append("0,1,$v,$v,0,$start,0,0,0,0,8072517101932,16666666,0,0,0,0,${start + ms * 1_000_000},\n")
    }
    append("---PROFILEDATA---\n")
}

/** A fake phone: the app in front, its processes' jiffies, and what each dumpsys says. */
class FakePerfPhone {
    var pkg = "com.android.settings"
    val home = "com.google.android.apps.nexuslauncher"
    var gfx: (String) -> String = { perfRes("gfxinfo-api31.txt") }
    var total = 1_000L
    val pids = linkedMapOf(5512 to 100L)
    val deadStat = mutableSetOf<Int>()
    var failGfx = false
    var memoryMs = 0L
    val calls = mutableListOf<String>()

    /** What `cmd package resolve-activity` answers; swapped to make the launcher lookup fail. */
    var homeAnswer: () -> String = { "priority=0 preferredOrder=0\n$home/.NexusLauncherActivity\n" }

    /** What `dumpsys display` answers. */
    var displayDump = ""

    fun shell(cmd: String): String {
        calls += cmd
        return when {
            cmd.startsWith("cmd package") -> homeAnswer()
            cmd.startsWith("dumpsys display") -> displayDump
            cmd.startsWith("dumpsys activity") ->
                "    ResumedActivity: ActivityRecord{ce64417 u0 $pkg/.Main t34}\n@@SVWR@@\n  PID NAME\n" +
                    pids.keys.joinToString("\n") { "$it $pkg" } + "\n"
            cmd.startsWith("dumpsys gfxinfo") -> {
                if (failGfx) error("device offline")
                // adb's shell never closes stdin: a bare cat waits there until the read times out.
                if (Regex("""cat\s+2>""").containsMatchIn(cmd)) error("cat with no files blocks on stdin")
                gfx(pkg) + "\n@@SVWR@@\ncpu  $total 0 0\n" +
                    pids.filterKeys { it !in deadStat }.map { (p, j) -> "$p (x) S 0 0 0 0 0 0 0 0 0 0 $j 0 0 0" }.joinToString("\n")
            }
            cmd.startsWith("dumpsys meminfo") -> perfRes("meminfo-api31.txt")
            else -> ""
        }
    }
}

