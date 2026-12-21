package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import org.json.JSONObject

internal const val ShellCreator = "com.superlogical.terminal"
internal const val ShellFlavor = "com.superlogical.terminal.shell"
internal const val FileBrowserFlavor = "com.superlogical.fs.browser"

internal fun String.rexLabel(limit: Int = 256) =
    filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }.take(limit)

/** The host record chooses the route. hostId only identifies a shared filesystem. */
data class BlockDetails(
    val creator: String = ShellCreator,
    val flavor: String = ShellFlavor,
    val owner: String = "",
    val host: String = "",
    val hostId: String = "",
    val hostLabel: String = "",
    val windows: Boolean = false,
    val ui: List<String> = emptyList(),
    val terminal: Boolean = true,
    val state: String = "",
    val reason: String = "",
    val message: String = "",
    val retryAt: String = "",
    val drag: Boolean = false,
    val drop: List<String> = emptyList(),
    val plugin: RexPlugin? = null,
) {
    val renderable get() = terminal && state.isEmpty()
    val shell get() = renderable && creator == ShellCreator
    val browser get() = flavor == FileBrowserFlavor
    val hostName get() = hostLabel.ifBlank { host }
    val route get() = if (host.isEmpty()) RexHost.Local else RexHost(host, hostName)
    val status get() = when {
        state == "starting" && reason.contains("restart") -> "Restarting"
        state == "starting" -> "Starting"
        state.isNotBlank() -> "Unavailable"
        !terminal -> "Unsupported pane"
        plugin?.updatePending == true -> "Update pending"
        browser -> "File browser"
        else -> ""
    }
    val explanation get() = when {
        message.isNotBlank() -> message
        reason.isNotBlank() -> reason.replace('_', ' ').replaceFirstChar { it.titlecase() }
        state == "starting" -> "Rex is starting this pane."
        state.isNotBlank() -> "Rex can’t reach this pane right now."
        else -> "Concertina can’t display this type of pane. It stays in the session."
    }
    val retryLabel get() = runCatching {
        OffsetDateTime.parse(retryAt).atZoneSameInstant(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT))
    }.getOrNull()

    fun subtitle(directory: String) = listOf(status, hostName, directory).filter(String::isNotBlank).joinToString(" · ")

    companion object {
        internal fun parse(value: JSONObject?, catalog: RexCatalog = RexCatalog()): BlockDetails {
            if (value == null) return BlockDetails()
            val availability = value.optJSONObject("availability")
            val creator = value.optString("creator").rexLabel()
            fun strings(key: String) = value.optJSONArray(key).objects { (it as? String)?.rexLabel(80) }.filterNotNull()
            return BlockDetails(
                creator = creator, flavor = value.optString("flavor").rexLabel(),
                owner = value.optString("owner"), host = value.optString("host"), hostId = value.optString("hostId"),
                hostLabel = catalog.hosts.find { it.id == value.optString("host") }?.label.orEmpty(),
                windows = value.optBoolean("windows"), ui = strings("ui"),
                terminal = value.optBoolean("terminal", creator == ShellCreator),
                state = availability?.optString("state")?.ifBlank { "unavailable" }.orEmpty(),
                reason = availability?.optString("reason").orEmpty().rexLabel(),
                message = availability?.optString("message").orEmpty().rexLabel(512),
                retryAt = availability?.optString("retry_at").orEmpty(),
                drag = value.optBoolean("drag"), drop = strings("drop"),
                plugin = catalog.pluginsByCreator[creator]?.takeIf { value.optString("host").isEmpty() },
            )
        }
    }
}

internal val AppState.activeBlock: BlockItem?
    get() = windows.firstNotNullOfOrNull { window -> window.blocks.find { it.id == selectedBlock } }

internal val AppState.panePresented: Boolean
    get() = screen != null || activeBlock?.details?.renderable == false

@Composable internal fun BlockPlaceholder(block: BlockItem, onRefresh: () -> Unit) {
    val details = block.details
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = colors.surface) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
            ChromeSymbol(ChromeIcon.INFO, Modifier.size(32.dp), colors.onSurfaceVariant)
            Text(details.status, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Text(details.explanation, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            val type = details.flavor.ifBlank { details.creator }
            Text(listOf(type, details.hostName).filter(String::isNotBlank).joinToString(" · "),
                style = SettingsType.detail, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
            details.plugin?.takeIf { it.updatePending }?.let {
                Text(it.description, style = SettingsType.detail, textAlign = TextAlign.Center)
            }
            details.retryLabel?.let {
                Text("Rex will retry at $it", style = SettingsType.detail, color = colors.onSurfaceVariant)
            }
            OutlinedButton(onClick = onRefresh) { Text("Refresh pane") }
        }
    }
}
