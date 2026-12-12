package com.deskdeck.app.net

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** PC performance numbers for the stats page. Anything the PC can't measure is null. */
data class PcStats(
    val cpuName: String?,
    val cpuLoad: Float?,
    val cpuThreads: Int?,
    val cpuMhz: Int?,
    val ramUsed: Long?,
    val ramTotal: Long?,
    val ram: Ram = Ram(),
    val topApps: List<App> = emptyList(),
    val gpus: List<Gpu>,
    val disks: List<Disk>,
    val netDown: Long?,
    val netUp: Long?,
    val uptimeSec: Long?,
) {
    /** Extra memory details. Anything the PC didn't report is null. */
    data class Ram(
        val available: Long? = null,
        val cached: Long? = null,
        val committed: Long? = null,
        val commitLimit: Long? = null,
        val processes: Int? = null,
        val type: String? = null,
        val speedMts: Int? = null,
        val sticks: Int? = null,
        val slots: Int? = null,
    )
    /** An app and the memory all of its processes use together. */
    data class App(val name: String, val bytes: Long)
    data class Gpu(val name: String, val load: Float?, val memUsed: Long?, val memTotal: Long?)
    data class Disk(val name: String, val used: Long, val total: Long)

    companion object {
        private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
        private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }

        fun parse(o: JsonObject): PcStats {
            val cpu = o["cpu"] as? JsonObject
            val ram = o["ram"] as? JsonObject
            val net = o["net"] as? JsonObject
            return PcStats(
                cpuName = cpu?.str("name"),
                cpuLoad = cpu?.num("load")?.toFloat()?.coerceIn(0f, 100f),
                cpuThreads = cpu?.long("threads")?.toInt(),
                cpuMhz = cpu?.long("mhz")?.toInt(),
                ramUsed = ram?.long("used"),
                ramTotal = ram?.long("total"),
                ram = Ram(
                    available = ram?.long("available"),
                    cached = ram?.long("cached"),
                    committed = ram?.long("committed"),
                    commitLimit = ram?.long("commitLimit"),
                    processes = ram?.long("processes")?.toInt(),
                    type = ram?.str("type")?.take(12),
                    speedMts = ram?.long("speed")?.toInt()?.takeIf { it in 1..20000 },
                    sticks = ram?.long("sticks")?.toInt()?.takeIf { it in 1..64 },
                    slots = ram?.long("slots")?.toInt()?.takeIf { it in 1..64 },
                ),
                topApps = (o["topApps"] as? JsonArray).orEmpty().mapNotNull { a ->
                    val j = a as? JsonObject ?: return@mapNotNull null
                    val b = j.long("bytes") ?: return@mapNotNull null
                    App((j.str("name") ?: return@mapNotNull null).take(40), b.coerceAtLeast(0))
                }.take(8),
                gpus = (o["gpus"] as? JsonArray).orEmpty().mapNotNull { g ->
                    (g as? JsonObject)?.let { Gpu(it.str("name") ?: "GPU", it.num("load")?.toFloat()?.coerceIn(0f, 100f), it.long("memUsed"), it.long("memTotal")) }
                }.take(4),
                disks = (o["disks"] as? JsonArray).orEmpty().mapNotNull { d ->
                    val j = d as? JsonObject ?: return@mapNotNull null
                    val total = j.long("total") ?: return@mapNotNull null
                    Disk(j.str("name") ?: "Disk", (j.long("used") ?: 0).coerceIn(0, total), total)
                }.take(4),
                netDown = net?.long("down"),
                netUp = net?.long("up"),
                uptimeSec = o.long("uptime"),
            )
        }
    }
}
