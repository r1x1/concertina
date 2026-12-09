package io.github.r1x1.concertina

internal fun WindowItem.floatingPanes(minimizedOnly: Boolean=false): List<BlockItem> {
    val ids=layout.asSequence().filter {it.floating && (!minimizedOnly || it.minimized)}.map {it.id}.toSet()
    return if(ids.isEmpty()) emptyList() else blocks.filter {it.id in ids}
}
internal fun WindowItem.tiledPanes(): List<BlockItem> {
    val floating=floatingPanes().mapTo(hashSetOf()) {it.id}
    return blocks.filterNot {it.id in floating}
}
internal fun WindowItem.visiblePanes(): List<BlockItem> {
    if(layout.none {it.minimized}) return blocks
    val minimized=layout.asSequence().filter {it.minimized}.map {it.id}.toSet()
    return blocks.filterNot {it.id in minimized}
}
