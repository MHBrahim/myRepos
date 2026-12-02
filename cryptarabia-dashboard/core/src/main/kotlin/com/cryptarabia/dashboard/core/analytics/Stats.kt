package com.cryptarabia.dashboard.core.analytics

import kotlin.math.abs

internal fun List<Double>.median(): Double? {
    if (isEmpty()) return null
    val s = sorted()
    val m = s.size / 2
    return if (s.size % 2 == 0) (s[m - 1] + s[m]) / 2 else s[m]
}

internal fun List<Double>.percentile(p: Double): Double? {
    if (isEmpty()) return null
    val s = sorted()
    val idx = ((s.size - 1) * p).coerceIn(0.0, (s.size - 1).toDouble())
    val lo = idx.toInt()
    val hi = minOf(lo + 1, s.size - 1)
    return s[lo] + (s[hi] - s[lo]) * (idx - lo)
}

/** Relative change; null when the base is zero or missing. */
fun pctChange(current: Double, previous: Double?): Double? {
    if (previous == null || abs(previous) < 1e-9) return null
    return (current - previous) / abs(previous)
}

object Fmt {
    fun compact(v: Double?): String {
        if (v == null) return "—"
        val a = abs(v)
        return when {
            a >= 1_000_000 -> trim(v / 1_000_000) + " M"
            a >= 10_000 -> trim(v / 1_000, 0) + " k"
            a >= 1_000 -> trim(v / 1_000) + " k"
            a >= 100 || v == Math.floor(v) -> v.toLong().toString()
            else -> trim(v)
        }
    }

    fun pct(v: Double?, digits: Int = 1): String =
        if (v == null) "—" else String.format(java.util.Locale.FRANCE, "%.${digits}f %%", v * 100)

    fun signedPct(v: Double?): String =
        if (v == null) "—" else (if (v >= 0) "+" else "") + pct(v)

    fun duration(sec: Double?): String {
        if (sec == null) return "—"
        val s = sec.toLong()
        return when {
            s >= 3600 -> "${s / 3600} h ${(s % 3600) / 60} min"
            s >= 60 -> "${s / 60} min ${s % 60} s"
            else -> String.format(java.util.Locale.FRANCE, "%.1f s", sec)
        }
    }

    private fun trim(v: Double, digits: Int = 1): String =
        String.format(java.util.Locale.FRANCE, "%.${digits}f", v).removeSuffix(",0")
}
