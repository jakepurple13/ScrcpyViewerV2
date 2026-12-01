package com.programmersbox.scrcpyviewer.capture

import java.net.InetAddress
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/**
 * One device's `address -> name` map, fed by the DNS answers its apps receive (design 5.2), so a later TCP or UDP flow
 * whose relay header has no name can be shown under the name the app looked up.
 *
 * Each A or AAAA answer maps its address to the name the app asked for (the head of a CNAME chain). An entry lives for
 * the record's TTL, at most [ttlCap] and at least [MinTtl] (a TTL of 0 still labels the connect that follows the
 * lookup). Several names can share an address (CDNs): the last name recorded wins. At most [maxEntries] are kept; past
 * that the entry recorded longest ago goes. Thread-safe.
 */
class NameMap(
    private val ttlCap: Duration = 1.hours,
    private val maxEntries: Int = 10_000,
    private val now: () -> Long = System::nanoTime,
) {
    private class Entry(val name: String, val expiresAt: Long)

    // Insertion order is recording order: re-recording an address moves it to the end.
    private val entries = LinkedHashMap<InetAddress, Entry>()

    val size: Int get() = synchronized(entries) { entries.size }

    /** Records the A and AAAA records of [answers] (one DNS answer section). */
    fun record(answers: List<DnsRecord>) {
        // CNAME target -> owner, to walk an address record back to the name that was asked for.
        val owners = answers.filter { it.type == 5 && it.target != null }.associate { key(it.target!!) to it.name }
        val t = now()
        synchronized(entries) {
            for (r in answers) {
                val address = r.address ?: continue
                val ttl = r.ttl.seconds.coerceIn(MinTtl, maxOf(MinTtl, ttlCap))
                entries.remove(address)
                entries[address] = Entry(head(r.name, owners), t + ttl.inWholeNanoseconds)
            }
            while (entries.size > maxEntries) entries.remove(entries.keys.first())
        }
    }

    /** The name [address] was last looked up under, while its TTL lasts; null otherwise. */
    fun nameFor(address: InetAddress): String? = synchronized(entries) {
        val e = entries[address] ?: return null
        if (now() - e.expiresAt >= 0) {
            entries.remove(address)
            return null
        }
        e.name
    }

    private fun head(name: String, owners: Map<String, String>): String {
        var n = name
        val seen = HashSet<String>()
        while (seen.add(key(n))) n = owners[key(n)] ?: break
        return n.trimEnd('.')
    }

    private fun key(name: String) = name.trimEnd('.').lowercase()

    companion object {
        /** Shortest time an entry is kept, whatever its TTL. */
        val MinTtl: Duration = 10.seconds
    }
}
