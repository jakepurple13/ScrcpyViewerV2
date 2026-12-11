package com.programmersbox.scrcpyviewer.runmany

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.ui.devices.LinkedDevice
import com.programmersbox.scrcpyviewer.ui.devices.deviceTitle
import com.programmersbox.scrcpyviewer.ui.devices.isEmulatorSerial
import com.programmersbox.scrcpyviewer.ui.devices.linkDevices
import com.programmersbox.scrcpyviewer.ui.navigation.RunManyRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Run on many without its UI: which phones are picked, and the current run. Lives for the app, so leaving the screen
 * neither stops a run nor forgets the picks.
 *
 * [devices] is adb's list; [hidden] the serials to leave out (emulators still booting, as on the Devices screen). A run
 * starts one coroutine per phone through [jobs], children of [scope]. [run] is published at most once per [frameMs]
 * while output streams in, so 20+ chatty phones don't flood the UI.
 */
class RunManyEngine(
    private val devices: StateFlow<List<Device>>,
    hidden: StateFlow<Set<String>>,
    private val jobs: PhoneJobs,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val frameMs: Long = 16,
) {
    private val lock = Any()

    private val _phones = MutableStateFlow(phoneList(devices.value, hidden.value))

    /**
     * One entry per phone (USB and Wi-Fi of one phone joined), booting emulators left out. Ready phones by group (USB,
     * Wi-Fi, emulators), adb order within a group, then the phones that are not ready. One by one runs in this order.
     */
    val phones: StateFlow<List<LinkedDevice>> = _phones.asStateFlow()

    private val _picks = MutableStateFlow(emptySet<String>())

    /** The picked phones' [LinkedDevice.key]s. */
    val picks: StateFlow<Set<String>> = _picks.asStateFlow()

    private val _gone = MutableStateFlow(emptyMap<String, LinkedDevice>())

    /**
     * Picked phones that disconnected, by key, as last seen: shown dimmed and unticked until [close] or they come
     * back.
     */
    val gone: StateFlow<Map<String, LinkedDevice>> = _gone.asStateFlow()

    private val _run = MutableStateFlow<RunState?>(null)

    /** The latest run, null before the first. */
    val run: StateFlow<RunState?> = _run.asStateFlow()

    private var opened = false
    private var pending: RunManyRequest? = null
    private var current: LiveRun? = null
    private var nextId = 1L
    private var publishScheduled = false

    /** True while a phone of the current run is waiting or running. */
    val running: Boolean get() = synchronized(lock) { current?.active == true }

    init {
        scope.launch { combine(devices, hidden, ::Pair).collect { (list, off) -> onDevices(list, off) } }
    }

    /** The screen opened: on the first open of the session, or when nothing is picked, picks every ready phone. */
    fun open() {
        synchronized(lock) {
            if (!opened || _picks.value.isEmpty()) _picks.value = readyKeys()
            opened = true
        }
    }

    /** The screen left: disconnected picks are forgotten. */
    fun close() {
        _gone.value = emptyMap()
    }

    /** Picks [keys] (ready phones only). False, changing nothing, while a run is in progress. */
    fun setPicked(keys: Set<String>): Boolean = synchronized(lock) {
        if (current?.active == true) return false
        _picks.value = keys intersect readyKeys()
        true
    }

    /** Ticks or unticks [key]. False while a run is in progress or when the phone is not ready. */
    fun toggle(key: String): Boolean = synchronized(lock) {
        if (current?.active == true || key !in readyKeys()) return false
        _picks.update { if (key in it) it - key else it + key }
        true
    }

    /** Picks the phones of [r]'s serials now, or once the current run ends. */
    fun request(r: RunManyRequest) {
        synchronized(lock) {
            if (current?.active == true) pending = r else apply(r)
        }
    }

    /** Runs [task] on the picked ready phones. False when a run is in progress or nothing is picked. */
    fun start(task: RunTask, label: String, order: RunOrder): Boolean = synchronized(lock) {
        if (current?.active == true) return false
        val targets = _phones.value.filter { it.ready && it.key in _picks.value }
        if (targets.isEmpty()) return false
        (current?.job as? CompletableJob)?.complete()
        val live = LiveRun(
            id = nextId++,
            task = task,
            label = label,
            order = order,
            phones = targets.map { LivePhone(it.key, it.primary.serial, deviceTitle(it.primary)) },
            job = SupervisorJob(scope.coroutineContext[Job]),
        )
        current = live
        launch(live, live.phones)
        publishNow()
        true
    }

    /** Stops every unfinished phone of the current run. */
    fun stop() {
        synchronized(lock) {
            val live = current ?: return
            live.phones.filter { it.unfinished }.forEach { end(it, PhoneStatus.Stopped) }
            live.job.cancelChildren()
            runEnded()
            publishNow()
        }
    }

    /** Reruns, in the same run, the phones that failed. Nothing while a run is in progress. */
    fun retryFailed() {
        synchronized(lock) {
            val live = current ?: return
            if (live.active) return
            val again = live.phones.filter { it.status is PhoneStatus.Failed && reconnect(it) }
            if (again.isEmpty()) return
            again.forEach { reset(it) }
            launch(live, again)
            publishNow()
        }
    }

    /** Reinstalls on the failed phone [key] with `-d`. Only for an Install run. */
    fun retryWithDowngrade(key: String) {
        synchronized(lock) {
            val live = current ?: return
            val install = live.task as? RunTask.Install ?: return
            val phone = live.phones.firstOrNull { it.key == key && it.status is PhoneStatus.Failed } ?: return
            if (!reconnect(phone)) return
            phone.task = install.copy(flags = install.flags + InstallFlag.Downgrade)
            reset(phone)
            launch(live, listOf(phone))
            publishNow()
        }
    }

    private val LinkedDevice.ready: Boolean get() = primary.state == DeviceState.Device

    private fun readyKeys(): Set<String> = _phones.value.filter { it.ready }.mapTo(LinkedHashSet()) { it.key }

    private fun phoneList(devices: List<Device>, hidden: Set<String>): List<LinkedDevice> {
        val (ready, notReady) = linkDevices(devices.filter { it.serial !in hidden }).partition { it.ready }
        // sortedBy is stable: adb order stays within a group. One phone listed twice over Wi-Fi (mDNS plus ip:port)
        // links to two entries with one key: keep the first, which is the ready one when there is one.
        return (ready.sortedBy { it.group } + notReady).distinctBy { it.key }
    }

    /** The phone list's group: 0 USB (a USB + Wi-Fi phone too), 1 Wi-Fi only, 2 emulator. */
    private val LinkedDevice.group: Int
        get() {
            val usb = usb ?: return 1
            return if (isEmulatorSerial(usb.serial)) 2 else 0
        }

    private fun apply(r: RunManyRequest) {
        _picks.value = _phones.value.filter { phone -> phone.ready && r.serials.any { phone.has(it) } }.mapTo(LinkedHashSet()) { it.key }
        opened = true
    }

    private fun onDevices(list: List<Device>, hidden: Set<String>) {
        synchronized(lock) {
            val before = _phones.value
            val linked = phoneList(list, hidden)
            _phones.value = linked
            val keys = linked.mapTo(HashSet()) { it.key }
            // A Wi-Fi phone's key changes when its info loads (ip:port, then its hardware serial): move the pick.
            val renamed = HashMap<String, String>()
            (_picks.value - keys).forEach { old ->
                val oldPhone = before.firstOrNull { it.key == old } ?: return@forEach
                val now = linked.firstOrNull { new -> oldPhone.serials.any { new.has(it) } } ?: return@forEach
                renamed[old] = now.key
            }
            if (renamed.isNotEmpty()) {
                _picks.update { picks -> picks.mapTo(LinkedHashSet()) { renamed[it] ?: it } }
            }
            val lost = _picks.value - keys
            if (lost.isNotEmpty()) {
                _picks.update { it - lost }
                _gone.update { gone -> gone + before.filter { it.key in lost }.associateBy { it.key } }
            }
            if (_gone.value.keys.any { it in keys }) _gone.update { gone -> gone.filterKeys { it !in keys } }

            val live = current ?: return
            val serials = list.mapTo(HashSet()) { it.serial }
            val dropped = live.phones.filter { it.unfinished && it.serial !in serials }
            if (dropped.isEmpty()) return
            dropped.forEach {
                end(it, PhoneStatus.Failed("Disconnected"))
                it.job?.cancel()
            }
            if (!live.active) runEnded()
            markDirty()
        }
    }

    /** True while adb lists any of [phone]'s serials (its USB or Wi-Fi link), whatever their state. */
    private fun connected(phone: LivePhone): Boolean {
        val link = _phones.value.firstOrNull { it.key == phone.key }
        val serials = setOfNotNull(phone.serial, link?.usb?.serial, link?.wifi?.serial)
        return devices.value.any { it.serial in serials }
    }

    /** Points [phone] at its phone's current ready link; false when that phone is not connected and ready. */
    private fun reconnect(phone: LivePhone): Boolean {
        val link = _phones.value.firstOrNull { it.key == phone.key && it.ready }
            ?: _phones.value.firstOrNull { it.ready && it.has(phone.serial) } // its key changed when its info loaded
            ?: return false
        // Another row of this run already holds that key (the phone ran as two rows): never make a duplicate.
        if (link.key != phone.key && current?.phones?.any { it !== phone && it.key == link.key } == true) return false
        phone.key = link.key
        phone.serial = link.primary.serial
        phone.name = deviceTitle(link.primary)
        return true
    }

    private fun reset(phone: LivePhone) {
        phone.status = PhoneStatus.Waiting
        phone.lines.clear()
        phone.partial.setLength(0)
        phone.dropped = false
        phone.linesSnapshot = null
        phone.startedAt = null
        phone.endedAt = null
    }

    /** Starts [phones] of [live]: all now, or one after another. */
    private fun launch(live: LiveRun, phones: List<LivePhone>) {
        when (live.order) {
            RunOrder.AllAtOnce -> phones.forEach { launchPhone(live, it) }
            RunOrder.OneByOne -> scope.launch(live.job) {
                for (phone in phones) {
                    val job = synchronized(lock) { if (phone.status == PhoneStatus.Waiting) launchPhone(live, phone) else null }
                    job?.join()
                }
            }
        }
    }

    private fun launchPhone(live: LiveRun, phone: LivePhone): Job {
        val attempt = ++phone.attempt
        phone.status = PhoneStatus.Running()
        phone.startedAt = clock()
        val task = phone.task ?: live.task
        val serial = phone.serial
        markDirty()
        return scope.launch(live.job) {
            try {
                jobs.start(task, serial)
                    .transformWhile { emit(it); it !is JobEvent.Exit && it !is JobEvent.Failure }
                    .collect { event -> synchronized(lock) { if (phone.attempt == attempt) onEvent(live, phone, event) } }
                synchronized(lock) {
                    if (phone.attempt == attempt) finish(live, phone, PhoneStatus.Failed("Ended without an exit code"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                synchronized(lock) {
                    if (phone.attempt == attempt) finish(live, phone, PhoneStatus.Failed(e.message ?: e::class.simpleName.orEmpty()))
                }
            }
        }.also { phone.job = it }
    }

    private fun onEvent(live: LiveRun, phone: LivePhone, event: JobEvent) {
        if (phone.status !is PhoneStatus.Running) return
        when (event) {
            is JobEvent.Output -> phone.append(event.text)
            is JobEvent.Progressed -> phone.status = PhoneStatus.Running(event.progress)
            is JobEvent.Exit -> finish(
                live, phone,
                when (event.code) {
                    // A user's Stop ends the phone before its job does, so a job ending with no code was not stopped:
                    // the phone went away, or the command ended the shell itself (`exit 3`).
                    null -> PhoneStatus.Failed(if (connected(phone)) "Ended without an exit code" else "Disconnected")
                    0 -> PhoneStatus.Ok
                    else -> PhoneStatus.ExitNonZero(event.code)
                },
            )
            is JobEvent.Failure -> finish(live, phone, PhoneStatus.Failed(event.reason, event.fix))
        }
        markDirty()
    }

    private fun finish(live: LiveRun, phone: LivePhone, status: PhoneStatus) {
        if (phone.status !is PhoneStatus.Running) return
        end(phone, status)
        if (current === live && !live.active) runEnded()
        markDirty()
    }

    private fun end(phone: LivePhone, status: PhoneStatus) {
        phone.flush()
        phone.status = status
        phone.endedAt = clock()
        phone.attempt++ // the job's late events no longer count
    }

    private fun runEnded() {
        pending?.let {
            pending = null
            apply(it)
        }
    }

    private fun markDirty() {
        if (publishScheduled) return
        publishScheduled = true
        scope.launch {
            delay(frameMs)
            synchronized(lock) {
                publishScheduled = false
                publishNow()
            }
        }
    }

    private fun publishNow() {
        val live = current ?: return
        val now = clock()
        _run.value = RunState(live.id, live.task, live.label, live.order, live.phones.map { it.snapshot(now) })
    }

    private class LiveRun(
        val id: Long,
        val task: RunTask,
        val label: String,
        val order: RunOrder,
        val phones: List<LivePhone>,
        val job: Job,
    ) {
        val active: Boolean get() = phones.any { it.unfinished }
    }

    private class LivePhone(var key: String, var serial: String, var name: String) {
        var status: PhoneStatus = PhoneStatus.Waiting
        var task: RunTask? = null // this phone's own task (a retry with downgrade), else the run's
        var attempt = 0
        var job: Job? = null
        var startedAt: Long? = null
        var endedAt: Long? = null
        val lines = ArrayDeque<String>()
        val partial = StringBuilder()
        var dropped = false
        var linesSnapshot: List<String>? = null

        val unfinished: Boolean get() = status is PhoneStatus.Waiting || status is PhoneStatus.Running

        /** Adds [text]'s whole lines; a last line without its newline waits for the next chunk or the end. */
        fun append(text: String) {
            var from = 0
            while (true) {
                val newline = text.indexOf('\n', from)
                if (newline < 0) break
                partial.append(text, from, newline)
                addLine()
                from = newline + 1
            }
            partial.append(text, from, text.length)
            // A line that never ends (binary, \r-only progress) would grow without bound: cut it into lines.
            if (partial.length > MAX_PARTIAL) addLine()
        }

        fun flush() {
            if (partial.isNotEmpty()) addLine()
        }

        private fun addLine() {
            val line = partial.toString().removeSuffix("\r")
            lines.addLast(if (line.length > MAX_LINE) line.take(MAX_LINE) + "…" else line)
            partial.setLength(0)
            if (lines.size > MAX_LINES) {
                lines.removeFirst()
                dropped = true
            }
            linesSnapshot = null
        }

        fun snapshot(now: Long): PhoneRun {
            val shown = linesSnapshot ?: lines.toList().also { linesSnapshot = it }
            val millis = startedAt?.let { (endedAt ?: now) - it } ?: 0L
            return PhoneRun(key, serial, name, status, shown, dropped, millis)
        }
    }

    private companion object {
        /** Output lines kept per phone, as the mirror window's shell console. */
        const val MAX_LINES = 5_000
        const val MAX_PARTIAL = 64 * 1024
        const val MAX_LINE = 8_192
    }
}
