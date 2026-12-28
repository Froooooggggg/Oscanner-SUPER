package dev.olaf.oscanner.core.data

import android.content.Context
import android.os.Build
import android.os.PowerManager
import java.io.File

/** Last CPU is a point sample, not the distribution of time across cores. */
internal class CpuProbe(context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private var previous = emptyMap<String, Long>()
    private fun read(path: String) = runCatching { File(path).readText().trim() }.getOrNull()
    private fun frequency(core: Int, field: String) =
        read("/sys/devices/system/cpu/cpu$core/cpufreq/$field")?.toLongOrNull()?.div(1000)?.toString() ?: "?"

    fun sample(): String = runCatching {
        val current = mutableMapOf<String, Long>()
        val busy = mutableListOf<Pair<Int, Long>>()
        File("/proc/self/task").listFiles().orEmpty().forEach { thread ->
            val (cpu, time) = parse(read("${thread.path}/stat") ?: return@forEach) ?: return@forEach
            current[thread.name] = time
            val diff = time - (previous[thread.name] ?: time)
            if (diff > 0) busy.add(cpu to diff)
        }
        previous = current
        val cores = busy.sortedByDescending { it.second }.take(8).joinToString(",") { (cpu, ticks) ->
            "cpu$cpu:$ticks@${frequency(cpu,"scaling_cur_freq")}/${frequency(cpu,"cpuinfo_max_freq")}"
        }
        val thermal = if (Build.VERSION.SDK_INT >= 29) power?.currentThermalStatus else null
        val allowed = File("/proc/self/status").useLines { lines ->
            lines.firstOrNull { it.startsWith("Cpus_allowed_list:") }?.substringAfter(':')?.trim()
        }
        "threads=${current.size} processLeaderAllowed=$allowed hotThreads(lastCPU:ticks@MHz/max)=" +
            cores.ifBlank { "?" } + " thermal=${thermal ?: "?"} powerSave=${power?.isPowerSaveMode}"
    }.getOrDefault("cpu_sample_unavailable")

    companion object {
        fun parse(stat: String): Pair<Int, Long>? {
            val fields = stat.substringAfterLast(") ").split(' ')
            val cpu = fields.getOrNull(36)?.toIntOrNull() ?: return null
            return cpu to ((fields[11].toLongOrNull() ?: return null) + (fields[12].toLongOrNull() ?: return null))
        }
    }
}
