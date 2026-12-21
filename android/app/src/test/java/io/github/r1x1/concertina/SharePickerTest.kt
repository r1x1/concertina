package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class SharePickerTest {
    private val studio = ServerProfile("studio", "Studio", "https://studio.example")
    private val lab = ServerProfile("lab", "Lab", "https://lab.example")
    private val claude = ProgramIdentity.resolve(listOf("claude"))
    private val shell = BlockDetails(creator = ShellCreator)

    private fun pane(server: ServerProfile, block: String, title: String, program: ProgramIdentity = ProgramIdentity.Terminal,
        details: BlockDetails = shell) = PaneCatalogTarget(server, SessionItem("s", "Main"),
        PaneCatalogEntry("s", block, title, program, title, "~/src/$block", details = details), null)
    private fun source(server: ServerProfile, vararg panes: PaneCatalogTarget) =
        PaneCatalogSource(server, panes.toList(), loading = false, incomplete = false)
    private fun report(block: String, timestamp: Long) = ActivityRecord("s", "Main", "w", "Tab", block, "", "", "Task", "",
        ActivityState.DONE, "", null, java.time.Instant.ofEpochSecond(timestamp).toString(), claude)
    private fun reports(server: ServerProfile, vararg items: ActivityRecord) =
        ActivitySource(server, true, false, "", false, items.toList())

    private val panes = listOf(source(studio, pane(studio, "a", "Totals", claude), pane(studio, "b", "Notes")),
        source(lab, pane(lab, "a", "Migrations", claude), pane(lab, "c", "Idle agent", claude)))
    private val activity = listOf(reports(studio, report("a", 10), report("b", 99)), reports(lab, report("a", 20)))

    private fun titles(files: Boolean = false, query: String = "", sources: List<PaneCatalogSource> = panes) =
        shareGroups(sources, activity, files, query).map { group -> group.title to group.panes.map { it.pane.label } }

    @Test fun agentsWithTheLatestReportsComeFirstAndAppearOnce() {
        assertEquals(listOf("Recent" to listOf("Migrations", "Totals"), "Studio" to listOf("Notes"), "Lab" to listOf("Idle agent")), titles())
    }

    @Test fun searchMatchesServersAndFolders() {
        assertEquals(listOf("Recent" to listOf("Migrations"), "Lab" to listOf("Idle agent")), titles(query = "lab"))
        assertEquals(listOf("Studio" to listOf("Notes")), titles(query = "src/b"))
        assertTrue(titles(query = "missing").isEmpty())
    }

    @Test fun onlyShellsAreOfferedForFiles() {
        val sources = listOf(source(studio, pane(studio, "b", "Notes"), pane(studio, "x", "Plugin", details = BlockDetails(creator = "other"))))
        assertEquals(listOf("Studio" to listOf("Notes", "Plugin")), titles(sources = sources))
        assertEquals(listOf("Studio" to listOf("Notes")), titles(files = true, sources = sources))
    }

    @Test fun anotherAppCannotShareConcertinasOwnFiles() {
        val app = "io.github.r1x1.concertina"
        assertTrue(acceptsSharedFile("content", "media", app))
        assertTrue(acceptsSharedFile("content", "${app}x.files", app))
        assertFalse(acceptsSharedFile("content", "$app.clipboard", app))
        assertFalse(acceptsSharedFile("content", "10@$app.clipboard", app))
        assertFalse(acceptsSharedFile("file", null, app))
        assertFalse(acceptsSharedFile("content", null, app))
    }
}
