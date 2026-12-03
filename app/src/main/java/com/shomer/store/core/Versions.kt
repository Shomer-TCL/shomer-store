package com.shomer.store.core

/** Compares dotted version names numerically ("1.10.0" > "1.9.2"); non-numeric parts compare as text. */
object Versions : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        val pa = split(a)
        val pb = split(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { "0" }
            val y = pb.getOrElse(i) { "0" }
            val nx = x.toLongOrNull()
            val ny = y.toLongOrNull()
            val c = if (nx != null && ny != null) nx.compareTo(ny) else x.compareTo(y)
            if (c != 0) return c
        }
        return 0
    }

    private fun split(v: String): List<String> =
        v.trim().removePrefix("v").split('.', '-', '_', '+').filter { it.isNotEmpty() }
}
