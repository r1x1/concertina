package io.github.r1x1.concertina

internal data class WorkspaceOrderParent(
    val server: ServerProfile,
    val session: String? = null,
    val tab: String? = null,
) {
    private val keys = WorkspaceOutlineKeys(server)

    fun rowKey(id: String) = when {
        session == null -> keys.session(id)
        tab == null -> keys.tab(session, id)
        else -> keys.pane(session, tab, id)
    }
}

internal class WorkspaceOrder(
    val parent: WorkspaceOrderParent,
    private val group: BrowserServerGroup,
    private val section: BrowserSessionGroup?,
    private val tab: BrowserTabGroup?,
) {
    val title = when {
        tab != null -> "Reorder panes"
        section != null -> "Reorder tabs"
        else -> "Reorder sessions"
    }
    val context = listOfNotNull(group.server.label, section?.target?.session?.label, tab?.label).joinToString(" / ")
    val idsByKey = when {
        tab != null -> tab.panes.map { it.pane.block }
        section != null -> section.tabs.map { it.id }
        else -> group.sessions.map { it.target.session.id }
    }.associateBy(parent::rowKey)

    /** Reveal siblings in the branch being edited while retaining other search results. */
    fun reveal(groups: List<BrowserServerGroup>, displayKeys: List<String>): List<BrowserServerGroup> {
        val displayIds = displayKeys.map(idsByKey::getValue)
        return groups.map { visible ->
            when {
                visible.server.id != parent.server.id || visible.server.endpoint != parent.server.endpoint -> visible
                section == null -> visible.copy(sessions = group.sessions.inOrder(displayIds) { it.target.session.id })
                else -> visible.copy(sessions = visible.sessions.map { visibleSection ->
                    when {
                        visibleSection.target.session.id != parent.session -> visibleSection
                        tab == null -> visibleSection.copy(tabs = section.tabs.inOrder(displayIds) { it.id })
                        else -> visibleSection.copy(tabs = visibleSection.tabs.map { visibleTab ->
                            if (visibleTab.id != parent.tab) visibleTab
                            else visibleTab.copy(panes = tab.panes.inOrder(displayIds) { it.pane.block })
                        })
                    }
                })
            }
        }
    }

    private fun <T> List<T>.inOrder(ids: List<String>, key: (T) -> String): List<T> {
        val byId = associateBy(key)
        return ids.map(byId::getValue)
    }
}

internal fun WorkspaceOrderParent.resolve(groups: List<BrowserServerGroup>): WorkspaceOrder? {
    val group = groups.firstOrNull { it.server.id == server.id && it.server.endpoint == server.endpoint } ?: return null
    val section = if (session == null) null else group.sessions.firstOrNull { it.target.session.id == session } ?: return null
    val tabGroup = if (tab == null) null else section?.tabs?.firstOrNull { it.id == tab } ?: return null
    return WorkspaceOrder(this, group, section, tabGroup)
}
