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
    val gpus: List<Gpu>,
    val disks: List<Disk>,
    val netDown: Long?,
    val netUp: Long?,
    val uptimeSec: Long?,
) {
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
