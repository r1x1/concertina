package io.github.r1x1.concertina

internal fun swipeSessionPosition(sessions: List<SessionItem>, id: String): SwipeSession? {
    val index = sessions.indexOfFirst { it.id == id }
    return sessions.getOrNull(index)?.let { SwipeSession(it.id, it.label, index, sessions.size) }
}

/** Until attachment, use the same visible tab order that supplied the session edge. */
internal fun PaneCatalogSnapshot.swipeTabs(session: String): List<SwipeTab> {
    val entries = items.filter { it.session == session }
    val byTab = entries.filterNot { it.minimized }.distinctBy { it.block }.groupBy { it.tab }
    val catalogTabs = tabs.filter { it.session == session }.associateBy { it.id }
    val tabIds = (catalogTabs.keys + byTab.keys).filter { it in byTab }
    val minimized = entries.filter { it.minimized }.mapTo(hashSetOf()) { it.tab }
    val numbers = catalogTabs.keys.withIndex().associate { it.value to it.index + 1 }
    return tabIds.mapIndexed { index, id ->
        val panes = byTab.getValue(id).map { entry ->
            SwipePane(entry.block, entry.program.paneTitle(entry.label, entry.title), entry.program, entry.directory)
        }
        val singleTitle = panes.singleOrNull()?.title?.takeUnless { id in minimized }
        val label = ProgramIdentity.tabDisplayTitle(catalogTabs[id]?.label.orEmpty(), numbers[id] ?: (index + 1), singleTitle)
        SwipeTab(id, label, index, tabIds.size, panes)
    }
}

/** Resolve only from the active server's catalog. A partial catalog cannot establish that a missing session is empty. */
internal fun adjacentSessionPane(
    sessions: List<SessionItem>, current: String, catalog: PaneCatalogSnapshot?, step: Int,
    remembered: (String, String) -> String? = { _, _ -> null },
): SwipeNeighbor? {
    val origin = sessions.indexOfFirst { it.id == current }
    if (catalog == null || origin < 0 || step == 0) return null
    val direction = if (step > 0) 1 else -1
    val populated = catalog.items.asSequence().filterNot { it.minimized }.map { it.session }.toSet()
    var index = origin + direction
    while (index in sessions.indices) {
        val session = sessions[index]
        if (session.id in populated) {
            val tabs = catalog.swipeTabs(session.id)
            val tab = if (direction > 0) tabs.first() else tabs.last()
            val paneIndex = tab.focusIndex(remembered(session.id, tab.id))
            return SwipeNeighbor(tab.panes[paneIndex], tab, paneIndex, crossesTab = true,
                session = SwipeSession(session.id, session.label, index, sessions.size), crossesSession = true, sessionStep = direction)
        }
        if (catalog.partial || catalog.error) return null
        index += direction
    }
    return null
}
