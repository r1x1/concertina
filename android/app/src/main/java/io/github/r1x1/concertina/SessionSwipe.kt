package io.github.r1x1.concertina

internal fun swipeSessionPosition(sessions: List<SessionItem>, id: String): SwipeSession? {
    val index = sessions.indexOfFirst { it.id == id }
    return sessions.getOrNull(index)?.let { SwipeSession(it.id, it.label, index, sessions.size) }
}

/** Resolve only from the active server's catalog. A partial catalog cannot establish that a missing session is empty. */
internal fun adjacentSessionPane(
    sessions: List<SessionItem>, current: String, catalog: PaneCatalogSnapshot?, step: Int,
    remembered: (String, String) -> String? = { _, _ -> null },
): SwipeNeighbor? {
    val origin = sessions.indexOfFirst { it.id == current }
    if (catalog == null || origin < 0 || step == 0) return null
    val direction = if (step > 0) 1 else -1
    val populated = catalog.items.asSequence().filterNot { it.minimized }.groupBy { it.session }
    var index = origin + direction
    while (index in sessions.indices) {
        val session = sessions[index]
        val entries = populated[session.id].orEmpty()
        if (entries.isNotEmpty()) {
            val byTab = entries.distinctBy { it.block }.groupBy { it.tab }
            val catalogTabs = catalog.tabs.filter { it.session == session.id }.associateBy { it.id }
            val tabIds = (catalogTabs.keys + byTab.keys).filter { it in byTab }
            val tabIndex = if (direction > 0) 0 else tabIds.lastIndex
            val tabId = tabIds[tabIndex]
            val name = catalogTabs[tabId]?.label.orEmpty()
            val panes = byTab.getValue(tabId).map { entry ->
                SwipePane(entry.block, entry.program.paneTitle(entry.label, entry.title), entry.program, entry.directory)
            }
            val singleTitle = panes.singleOrNull()?.title?.takeUnless {
                catalog.items.any { it.session == session.id && it.tab == tabId && it.minimized }
            }
            val number = catalogTabs.keys.indexOf(tabId).takeIf { it >= 0 } ?: tabIndex
            val tab = SwipeTab(tabId, ProgramIdentity.tabDisplayTitle(name, number + 1, singleTitle),
                tabIndex, tabIds.size, panes)
            val paneIndex = tab.focusIndex(remembered(session.id, tabId))
            return SwipeNeighbor(panes[paneIndex], tab, paneIndex, crossesTab = true,
                session = SwipeSession(session.id, session.label, index, sessions.size), crossesSession = true, sessionStep = direction)
        }
        if (catalog.partial || catalog.error) return null
        index += direction
    }
    return null
}
