package io.github.r1x1.concertina

import org.json.JSONObject

data class PaneCatalogEntry(
    val session: String,
    val block: String,
    val label: String,
    val program: ProgramIdentity,
    val title: String,
    val directory: String,
    val tab: String = "",
    val minimized: Boolean = false,
    val details: BlockDetails = BlockDetails(),
)

data class PaneCatalogTab(val session: String, val id: String, val label: String)

data class PaneCatalogSnapshot(val items: List<PaneCatalogEntry>, val partial: Boolean, val error: Boolean, val tabs: List<PaneCatalogTab> = emptyList()) {
    companion object {
        internal fun parse(value: JSONObject, catalog: RexCatalog = RexCatalog()): PaneCatalogSnapshot {
            fun JSONObject.display(key: String, max: Int) =
                (opt(key) as? String).orEmpty().rexLabel(max)
            val items = value.optJSONArray("items").objects { it as? JSONObject }.mapNotNull { pane ->
                val session = pane?.optString("session").orEmpty()
                val block = pane?.optString("block").orEmpty()
                if (pane == null || session.isBlank() || block.isBlank()) return@mapNotNull null
                PaneCatalogEntry(
                    session, block, pane.display("label", 256),
                    ProgramIdentity.resolve(pane.optJSONArray("programs").objects { it as String }),
                    pane.display("title", 256), pane.display("directory", 1024), pane.optString("tab"), pane.optBoolean("minimized"),
                    BlockDetails.parse(pane.optJSONObject("details"), catalog),
                )
            }
            val tabs=value.optJSONArray("tabs").objects {it as? JSONObject}.mapNotNull {tab->
                val session=tab?.optString("session").orEmpty()
                val id=tab?.optString("id").orEmpty()
                if(tab==null || session.isBlank() || id.isBlank()) null else PaneCatalogTab(session,id,tab.display("label",256))
            }
            return PaneCatalogSnapshot(items, value.optBoolean("partial"), value.optBoolean("error"), tabs)
        }
    }
}

internal data class PaneCatalogTarget(
    val server: ServerProfile,
    val session: SessionItem,
    val pane: PaneCatalogEntry,
    val activity: ActivityState?,
) {
    val key = sessionKey(server.id, session.id).let { "${it.length}:$it${pane.block}" }
    val title: String get() = pane.program.paneTitle(pane.label, pane.title)
}

internal data class PaneCatalogSource(
    val server: ServerProfile,
    val panes: List<PaneCatalogTarget>,
    val loading: Boolean,
    val incomplete: Boolean,
    val tabs: List<PaneCatalogTab> = emptyList(),
    val connectionEpoch: Long = 0,
)

internal data class BrowserServerGroup(val server: ServerProfile,val sessions: List<BrowserSessionGroup>)
internal data class BrowserSessionGroup(val target: SessionTarget,val tabs: List<BrowserTabGroup>)
internal data class BrowserTabGroup(
    val id: String,
    val label: String,
    val panes: List<PaneCatalogTarget>,
    // The displayed title can follow the program. Only the Rex label belongs in Rename.
    val rexLabel: String = "",
) {
    fun menuWindow() = WindowItem(id, rexLabel, panes.map { BlockItem(it.pane.block, it.pane.label, it.pane.details) })
}

internal fun BrowserTabGroup.openTarget(selected: String?, remembered: String?): PaneCatalogTarget? {
    val visible = panes.filterNot { it.pane.minimized }
    return visible.firstOrNull { it.pane.block == selected }
        ?: visible.firstOrNull { it.pane.block == remembered }
        ?: visible.firstOrNull() ?: panes.firstOrNull()
}

/** Snapshot the destination before the drawer releases the catalog. Never reuse a same-ID local pane. */
internal fun PaneCatalogSource.pendingTerminal(session: String, block: String): SwipePane? {
    val target = panes.firstOrNull { it.session.id == session && it.pane.block == block } ?: return null
    val tab = tabs.firstOrNull { it.session == session && it.id == target.pane.tab }
    val title = tab?.label?.takeUnless(ProgramIdentity::genericTitle) ?: target.title
    return SwipePane(block, title, target.pane.program, target.pane.directory)
}

internal object PaneCatalog {
    fun collect(server: ServerProfile, state: AppState, previous: PaneCatalogSource? = null): PaneCatalogSource {
        val sessions = state.sessions.associateBy { it.id }
        val retained=previous?.takeIf {state.connected && it.server.id==server.id && it.server.endpoint==server.endpoint &&
            it.connectionEpoch==state.connectionEpoch}
        val snapshot = state.paneCatalog ?: retained?.let {
            PaneCatalogSnapshot(it.panes.map {target->target.pane},it.incomplete,false,it.tabs)
        }
        val cached = snapshot?.items.orEmpty().filter { it.session == state.selectedSession }.associateBy { it.block }
        val live = state.windows.flatMap { window ->
            val minimized = window.layout.filter { it.minimized }.mapTo(hashSetOf()) { it.id }
            window.blocks.map { block ->
                val fallback = cached[block.id]
                PaneCatalogEntry(
                    state.selectedSession, block.id, block.label,
                    state.programs[block.id]?.takeUnless { it.pending } ?: fallback?.program ?: ProgramIdentity.Terminal,
                    state.titles[block.id].orEmpty().ifBlank { fallback?.title.orEmpty() },
                    state.directories[block.id].orEmpty().ifBlank { fallback?.directory.orEmpty() }, window.id,
                    minimized = block.id in minimized, details = block.details,
                )
            }
        }
        val entries = snapshot?.items.orEmpty().filterNot { it.session == state.selectedSession } + live
        val activity = state.activity.groupBy { it.session to it.block }
        val panes = entries.distinctBy { it.session to it.block }.mapNotNull { entry ->
            val session = sessions[entry.session] ?: return@mapNotNull null
            val status = activity[entry.session to entry.block]?.minByOrNull { it.state.priority }
            val working = entry.session == state.selectedSession && entry.block in state.workingBlocks
            val indicator = if (working && (status?.state?.priority ?: Int.MAX_VALUE) >= ActivityState.WORKING.priority)
                ActivityState.WORKING else status?.state
            val pane = if (status != null) entry.copy(
                program = if (entry.program == ProgramIdentity.Terminal) status.program else entry.program,
                title = entry.title.ifBlank { status.title },
            ) else entry
            PaneCatalogTarget(server, session, pane, indicator)
        }.groupBy { it.session.id }
        return PaneCatalogSource(
            server, state.sessions.flatMap { panes[it.id].orEmpty() },
            snapshot == null || state.paneCatalogLoading || (state.paneCatalog==null && retained?.loading==true),
            snapshot?.partial == true || snapshot?.error == true,
            snapshot?.tabs.orEmpty().filter {it.session!=state.selectedSession && it.session in sessions} +
                state.windows.map {PaneCatalogTab(state.selectedSession,it.id,it.label)},
            state.connectionEpoch,
        )
    }

    private fun paneFields(target: PaneCatalogTarget)=with(target.pane) {
        listOf(target.title,label,title,directory,program.title,program.label,program.executable,
            details.flavor, details.creator, details.hostName, details.status)
    }

    fun groups(sources: List<PaneCatalogSource>,sessions: List<SessionTarget>,query: String): List<BrowserServerGroup> {
        val terms=query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        fun remaining(words: List<String>,fields: List<String>)=words.filterNot {word->fields.any {it.contains(word,true)}}
        val sourcesByServer=sources.associateBy {it.server.id}
        val sessionsByServer=sessions.groupBy {it.server.id}
        return (sources.map {it.server}+sessions.map {it.server}).distinctBy {it.id}.mapNotNull {server->
            val source=sourcesByServer[server.id]
            val serverTerms=remaining(terms,listOf(server.label,server.endpoint))
            val panesBySession=source?.panes.orEmpty().groupBy {it.session.id}
            val tabsBySession=source?.tabs.orEmpty().groupBy {it.session}
            val targets=sessionsByServer[server.id].orEmpty().filter {it.server.endpoint==server.endpoint}
            val groups=targets.mapNotNull {target->
                val sessionTerms=remaining(serverTerms,listOf(target.session.label))
                val panes=panesBySession[target.session.id].orEmpty().groupBy {it.pane.tab}
                val tabs=tabsBySession[target.session.id].orEmpty().associateBy {it.id}
                val summary=if(source!=null && !source.loading && !source.incomplete && (tabs.isNotEmpty() || panes.isEmpty()))
                    target.copy(detail=SessionDetail(target.detail?.attachment.orEmpty(),tabs.size,panesBySession[target.session.id].orEmpty().size))
                    else target
                val tabGroups=(tabs.keys+panes.keys).mapIndexedNotNull {index,id->
                    val raw=tabs[id]?.label.orEmpty()
                    val single = panes[id]?.singleOrNull()
                    val label = if (id.isEmpty() && single == null) "Panes"
                        else ProgramIdentity.tabDisplayTitle(raw, index + 1, single?.title)
                    val tabTerms=remaining(sessionTerms,listOf(label,raw))
                    val matches=if(tabTerms.isEmpty()) panes[id].orEmpty() else
                        panes[id].orEmpty().filter {remaining(tabTerms,paneFields(it)).isEmpty()}
                    if(tabTerms.isEmpty() || matches.isNotEmpty()) BrowserTabGroup(id,label,matches,raw) else null
                }
                if(sessionTerms.isEmpty() || tabGroups.isNotEmpty()) BrowserSessionGroup(summary,tabGroups) else null
            }
            if(serverTerms.isEmpty() || groups.isNotEmpty()) BrowserServerGroup(server,groups) else null
        }
    }
}
