package io.github.r1x1.concertina

/** Estimate retained objects and UTF-16 storage before growing a document index.
 * Leave room for the original file, sorting, rendering and the active terminal. */
internal class PreviewBudget(bytes: Long=capacity) {
    private var remaining=bytes
    fun reserve(bytes: Long): Boolean {
        if(bytes !in 0..remaining) return false
        remaining-=bytes
        return true
    }
    fun charge(bytes: Long)=require(reserve(bytes)) {"Document too complex to preview"}

    companion object {
        val capacity=(Runtime.getRuntime().maxMemory()/8).coerceIn(8L shl 20,48L shl 20)
    }
}
