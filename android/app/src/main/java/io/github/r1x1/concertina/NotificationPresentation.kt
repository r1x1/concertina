package io.github.r1x1.concertina

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import androidx.core.graphics.createBitmap

internal object NotificationAccents {
    const val AMBER = 0xFFD4A84E.toInt()
    const val RED = 0xFFE0786D.toInt()
    const val GREEN = 0xFF69AD6E.toInt()
    const val BLUE = 0xFF7B9DD9.toInt()
    const val NEUTRAL = 0xFF9EA6B2.toInt()
}

internal data class TaskAlertSpec(
    val channelId: String,
    val title: String,
    val subText: String,
    val collapsedText: String,
    val bigText: String,
    val publicTitle: String,
    val publicSubText: String,
    val publicText: String,
    val accentColor: Int,
    val category: String,
    val sortKey: String,
    val whenMillis: Long?,
    val copyActionLabel: String?,
    val markSeenOnSwipe: Boolean,
) {
    companion object {
        private val codexAttentionPrefix = Regex("^\\[[ .!]{1,8}]\\s*Action Required\\s*\\|\\s*")
        private val generatedWindow = Regex("(?i)window(?:[ \t_-]+)[0-9a-f]{6,}(?:-[0-9a-f]+)*")

        internal fun cleanTaskLabel(record: ActivityRecord): String {
            val raw = record.label.trim()
            val stripped = codexAttentionPrefix.replaceFirst(raw, "").trim()
            val candidate = stripped.ifBlank { raw }
            val displayProgram = record.program.label.trim()
            if (candidate.isBlank()) return displayProgram.ifBlank { "Task" }
            val matchesExecutable = candidate.equals(record.program.title, ignoreCase = true) ||
                (record.program.executable.isNotBlank() && candidate.equals(record.program.executable, ignoreCase = true))
            return if (matchesExecutable && displayProgram.isNotBlank() && !displayProgram.equals("Terminal", ignoreCase = true)) {
                displayProgram
            } else {
                candidate
            }
        }

        internal fun cleanWindowLabel(windowLabel: String): String {
            val trimmed = windowLabel.trim()
            return if (trimmed.isBlank() || generatedWindow.matches(trimmed)) "" else trimmed
        }

        fun from(profile: ServerProfile, record: ActivityRecord): TaskAlertSpec {
            val taskLabel = cleanTaskLabel(record)
            val title = "${record.stateLabel} · $taskLabel"
            val subText = listOf(profile.label, record.sessionLabel.ifBlank { record.session })
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            val window = cleanWindowLabel(record.windowLabel)
            val programName = record.program.label.takeIf { it.isNotBlank() && it != "Terminal" }
            val contextParts = buildList {
                if (window.isNotBlank()) add("Tab: $window")
                if (record.id.isNotBlank() && !record.progressOnly) add(record.id)
                if (programName != null && !programName.equals(taskLabel, ignoreCase = true)) add(programName)
            }
            val contextLine = contextParts.joinToString(" · ")
            val message = record.message.trim()
            val collapsedText = message.ifBlank { contextLine.ifBlank { subText } }
            val bigText = listOf(message, contextLine).filter { it.isNotBlank() }.joinToString("\n").ifBlank { subText }

            val (publicTitle, publicSubText, publicText) = when (record.state) {
                ActivityState.DONE -> Triple("Task finished", "Completed", "Unlock to read summary")
                ActivityState.ERROR -> Triple("Task failed", "Error", "Unlock to inspect error output")
                ActivityState.BLOCKED -> when (record.kind) {
                    "permission" -> Triple("Task needs approval", "Needs attention", "Unlock to view command and open terminal")
                    "question" -> Triple("Task waiting for input", "Needs attention", "Unlock to read question")
                    "auth" -> Triple("Sign-in required", "Needs attention", "Unlock to authenticate")
                    else -> Triple("Task needs your attention", "Needs attention", "Unlock to open terminal")
                }
                else -> Triple("Task update", "Update", "Unlock to view details")
            }

            val accent = when (record.state) {
                ActivityState.ERROR -> NotificationAccents.RED
                ActivityState.BLOCKED -> NotificationAccents.AMBER
                ActivityState.DONE -> NotificationAccents.GREEN
                else -> NotificationAccents.BLUE
            }

            val category = when (record.state) {
                ActivityState.ERROR -> Notification.CATEGORY_ERROR
                ActivityState.DONE -> Notification.CATEGORY_STATUS
                else -> Notification.CATEGORY_MESSAGE
            }

            val channelId = if (record.state == ActivityState.DONE) {
                BackgroundAlerts.COMPLETION_CHANNEL
            } else {
                BackgroundAlerts.ATTENTION_CHANNEL
            }

            val reverseTime = (Long.MAX_VALUE - record.timestamp.coerceAtLeast(0L)).toString().padStart(19, '0')
            val sortKey = "${record.state.priority}_$reverseTime"
            val copyLabel = when {
                message.isBlank() -> null
                record.state == ActivityState.ERROR -> "Copy error"
                record.state == ActivityState.DONE -> "Copy summary"
                else -> null
            }

            return TaskAlertSpec(
                channelId = channelId,
                title = title,
                subText = subText,
                collapsedText = collapsedText,
                bigText = bigText,
                publicTitle = publicTitle,
                publicSubText = publicSubText,
                publicText = publicText,
                accentColor = accent,
                category = category,
                sortKey = sortKey,
                whenMillis = record.timestamp.takeIf { it > 0L },
                copyActionLabel = copyLabel,
                markSeenOnSwipe = record.state == ActivityState.DONE,
            )
        }
    }
}

internal data class TaskGroupSummarySpec(
    val channelId: String,
    val title: String,
    val subText: String,
    val collapsedText: String,
    val lines: List<String>,
    val publicTitle: String,
    val publicText: String,
    val accentColor: Int,
) {
    companion object {
        fun from(items: List<Pair<ServerProfile, ActivityRecord>>): TaskGroupSummarySpec? {
            if (items.size < 2) return null
            val sorted = items.sortedWith(
                compareBy<Pair<ServerProfile, ActivityRecord>> { it.second.state.priority }
                    .thenByDescending { it.second.timestamp },
            )
            val urgent = sorted.count { it.second.state == ActivityState.BLOCKED || it.second.state == ActivityState.ERROR }
            val done = sorted.count { it.second.state == ActivityState.DONE }
            val servers = sorted.map { it.first.id }.distinct().size

            val title = when {
                urgent > 0 && done > 0 -> "$urgent ${if (urgent == 1) "needs" else "need"} attention · $done finished"
                urgent > 0 -> "$urgent ${if (urgent == 1) "task needs" else "tasks need"} attention"
                else -> "$done ${if (done == 1) "task" else "tasks"} finished"
            }
            val subText = if (servers > 1) "${sorted.size} updates · $servers servers" else "${sorted.size} updates"

            val lines = sorted.take(5).map { (profile, record) ->
                val preview = record.message.trim().ifBlank { TaskAlertSpec.cleanTaskLabel(record) }.take(72)
                "${record.stateLabel} · ${profile.label} · $preview"
            }
            val collapsedText = sorted.take(3).joinToString(" · ") { (_, record) ->
                "${record.stateLabel}: ${TaskAlertSpec.cleanTaskLabel(record)}"
            }
            val accent = when {
                sorted.any { it.second.state == ActivityState.BLOCKED } -> NotificationAccents.AMBER
                sorted.any { it.second.state == ActivityState.ERROR } -> NotificationAccents.RED
                else -> NotificationAccents.GREEN
            }
            return TaskGroupSummarySpec(
                channelId = if (urgent > 0) BackgroundAlerts.ATTENTION_CHANNEL else BackgroundAlerts.COMPLETION_CHANNEL,
                title = title,
                subText = subText,
                collapsedText = collapsedText,
                lines = lines,
                publicTitle = title,
                publicText = "Unlock to view details",
                accentColor = accent,
            )
        }
    }
}

internal fun monitorCanRetry(phase: String) = phase == "waiting" || phase == "offline" || phase == "error"

internal data class MonitorServerSnapshot(
    val label: String,
    val phase: String,
    val records: List<ActivityRecord>,
)

internal data class MonitorStatusSpec(
    val title: String,
    val subText: String,
    val collapsedText: String,
    val lines: List<String>,
    val summaryText: String?,
    val progress: Int?,
    val accentColor: Int,
    val showRetry: Boolean,
    val showWorkspaceAction: Boolean,
    val shortChip: String?,
) {
    companion object {
        private fun plural(count: Int, singular: String) = if (count == 1) singular else "${singular}s"

        fun from(snapshots: List<MonitorServerSnapshot>, networkOnline: Boolean): MonitorStatusSpec {
            val total = snapshots.size
            if (total == 0) {
                return MonitorStatusSpec(
                    title = "Connecting to your servers…",
                    subText = "Starting",
                    collapsedText = "Preparing background task monitoring",
                    lines = emptyList(),
                    summaryText = null,
                    progress = null,
                    accentColor = NotificationAccents.BLUE,
                    showRetry = false,
                    showWorkspaceAction = false,
                    shortChip = null,
                )
            }

            if (!networkOnline) {
                return MonitorStatusSpec(
                    title = "Waiting for network",
                    subText = "Offline",
                    collapsedText = "$total ${plural(total, "server")} paused",
                    lines = snapshots.take(6).map { "${it.label} — Waiting for network" },
                    summaryText = null,
                    progress = null,
                    accentColor = NotificationAccents.NEUTRAL,
                    showRetry = false,
                    showWorkspaceAction = false,
                    shortChip = null,
                )
            }

            val connected = snapshots.count { it.phase == "connected" }
            if (connected < total) {
                val disconnected = snapshots.filter { it.phase != "connected" }
                val canRetry = disconnected.any { monitorCanRetry(it.phase) }
                val lines = snapshots.take(6).map { snap ->
                    "${snap.label} — ${serverStatusLabel(snap.phase)}"
                }
                val title = when {
                    disconnected.size == 1 -> {
                        val server = disconnected.single()
                        val status = serverStatusLabel(server.phase).removeSuffix("…")
                        "$status · ${server.label}"
                    }
                    disconnected.all { it.phase == "offline" } -> "${disconnected.size} servers offline"
                    disconnected.all { it.phase == "waiting" } -> "Waiting to retry ${disconnected.size} servers"
                    canRetry -> "$connected of $total servers online"
                    connected == 0 && disconnected.all { it.phase == "connecting" } ->
                        "Connecting to $total ${plural(total, "server")}…"
                    else -> "Reconnecting ${disconnected.size} of $total servers"
                }
                val subText = "$connected of $total online"
                val onlineNames = snapshots.filter { it.phase == "connected" }.map { it.label }
                val collapsedText = when {
                    disconnected.size == 1 && disconnected.single().phase == "offline" -> "Automatic retries stopped"
                    canRetry -> lines.joinToString(" · ")
                    onlineNames.isNotEmpty() && disconnected.size == 1 ->
                        "${onlineNames.joinToString(", ")} online · retrying ${disconnected[0].label}…"
                    onlineNames.isNotEmpty() ->
                        "${onlineNames.joinToString(", ")} online · retrying ${disconnected.size} ${plural(disconnected.size, "server")}…"
                    else -> "Retrying ${disconnected.joinToString(", ") { it.label }}…"
                }
                val anyReconnecting = disconnected.any { it.phase != "connecting" }
                return MonitorStatusSpec(
                    title = title,
                    subText = subText,
                    collapsedText = collapsedText,
                    lines = lines,
                    summaryText = null,
                    progress = null,
                    accentColor = if (anyReconnecting) NotificationAccents.AMBER else NotificationAccents.BLUE,
                    showRetry = canRetry,
                    showWorkspaceAction = false,
                    shortChip = if (anyReconnecting) "$connected/$total" else null,
                )
            }

            val live = snapshots.flatMap { snap ->
                snap.records.filter {
                    it.state == ActivityState.WORKING || it.state == ActivityState.BLOCKED || it.state == ActivityState.ERROR
                }.map { snap.label to it }
            }.sortedWith(
                compareBy<Pair<String, ActivityRecord>> { it.second.state.priority }
                    .thenByDescending { it.second.timestamp },
            )

            if (live.isNotEmpty()) {
                val working = live.count { it.second.state == ActivityState.WORKING }
                val blocked = live.count { it.second.state == ActivityState.BLOCKED }
                val errors = live.count { it.second.state == ActivityState.ERROR }
                val parts = buildList {
                    if (working > 0) add(if (blocked == 0 && errors == 0) "$working ${plural(working, "task")} working" else "$working working")
                    if (blocked > 0) add(if (blocked == 1) "1 needs you" else "$blocked need you")
                    if (errors > 0) add("$errors failed")
                }
                val title = parts.joinToString(" · ")
                val subText = "$total ${plural(total, "server")} · live"
                val primaryProgress = live.firstOrNull { it.second.state == ActivityState.WORKING && it.second.progress != null }?.second?.progress
                val collapsedText = live.take(3).joinToString(" · ") { (server, rec) ->
                    val name = TaskAlertSpec.cleanTaskLabel(rec)
                    val suffix = when {
                        rec.progress != null -> " (${rec.progress}%)"
                        rec.state == ActivityState.BLOCKED -> " (${rec.stateLabel.lowercase()})"
                        rec.state == ActivityState.ERROR -> " (failed)"
                        else -> ""
                    }
                    if (total > 1) "$server: $name$suffix" else "$name$suffix"
                }
                val lines = live.take(5).map { (server, rec) ->
                    val name = TaskAlertSpec.cleanTaskLabel(rec)
                    val detail = when {
                        rec.progress != null -> "${rec.stateLabel} (${rec.progress}%)"
                        else -> rec.stateLabel
                    }
                    "$server — $name · $detail"
                }
                val accent = when {
                    blocked > 0 -> NotificationAccents.AMBER
                    errors > 0 && working == 0 -> NotificationAccents.RED
                    else -> NotificationAccents.BLUE
                }
                val chip = when {
                    primaryProgress != null -> "$primaryProgress%"
                    blocked > 0 -> "$blocked!"
                    working > 0 -> "$working"
                    else -> null
                }
                return MonitorStatusSpec(
                    title = title,
                    subText = subText,
                    collapsedText = collapsedText,
                    lines = lines,
                    summaryText = "Read-only background monitor",
                    progress = primaryProgress,
                    accentColor = accent,
                    showRetry = false,
                    showWorkspaceAction = true,
                    shortChip = chip,
                )
            }

            val names = if (total <= 3) snapshots.joinToString(", ") { it.label } else "$total servers"
            return MonitorStatusSpec(
                title = "All clear · $names",
                subText = "$total online",
                collapsedText = "Listening for task completions and attention requests",
                lines = snapshots.take(6).map { "${it.label} — Connected · idle" },
                summaryText = null,
                progress = null,
                accentColor = NotificationAccents.GREEN,
                showRetry = false,
                showWorkspaceAction = false,
                shortChip = null,
            )
        }
    }
}

internal data class PortForwardNotificationSpec(
    val title: String,
    val subText: String,
    val collapsedText: String,
    val lines: List<String>,
    val summaryText: String,
    val accentColor: Int,
    val singleActive: PortForward?,
    val singleItem: PortForward?,
    val stopLabel: String,
    val shortChip: String?,
) {
    companion object {
        fun from(running: List<PortForward>): PortForwardNotificationSpec {
            if (running.isEmpty()) {
                return PortForwardNotificationSpec(
                    title = "Starting port forward…",
                    subText = "Connecting",
                    collapsedText = "Opening local phone listener",
                    lines = emptyList(),
                    summaryText = "Tap to manage port forwards",
                    accentColor = NotificationAccents.BLUE,
                    singleActive = null,
                    singleItem = null,
                    stopLabel = "Stop",
                    shortChip = null,
                )
            }

            if (running.size == 1) {
                val item = running.single()
                val localPort = item.boundPort.takeIf { it > 0 } ?: item.localPort
                val title = when {
                    localPort > 0 && localPort != item.port -> "Forwarding :$localPort → ${item.location} :${item.port}"
                    localPort > 0 -> "Forwarding :$localPort → ${item.location}"
                    else -> "Forwarding :${item.port} → ${item.location}"
                }
                val isActive = item.phase == "active" && item.address.isNotBlank()
                val subText = if (item.temporary) item.lifetime.label else when (item.phase) {
                    "active" -> "Phone listener open"
                    "reconnecting" -> "Reconnecting"
                    else -> "Connecting…"
                }
                val collapsedText = when {
                    isActive && item.temporary -> item.lifetime.limit
                    isActive -> "${item.url} · Active"
                    item.phase == "reconnecting" -> "${item.target} · Reconnecting…"
                    else -> "${item.target} · Starting…"
                }
                val lineAddress = item.address.ifBlank { if (localPort > 0) "127.0.0.1:$localPort" else "auto" }
                val accent = when (item.phase) {
                    "active" -> NotificationAccents.GREEN
                    "reconnecting" -> NotificationAccents.AMBER
                    else -> NotificationAccents.BLUE
                }
                return PortForwardNotificationSpec(
                    title = title,
                    subText = subText,
                    collapsedText = collapsedText,
                    lines = listOf("$lineAddress → ${item.location} (${item.target})"),
                    summaryText = "Reachable by apps on this phone · stop when finished",
                    accentColor = accent,
                    singleActive = item.takeIf { isActive && !item.temporary },
                    singleItem = item,
                    stopLabel = "Stop",
                    shortChip = if (localPort > 0) ":$localPort" else null,
                )
            }

            val active = running.count { it.phase == "active" }
            val reconnecting = running.count { it.phase == "reconnecting" }
            val connecting = running.count { it.phase == "connecting" }
            val title = when {
                reconnecting > 0 -> "$active active · $reconnecting reconnecting"
                connecting > 0 && active > 0 -> "$active active · $connecting starting"
                active == 0 -> "Starting ${running.size} port forwards…"
                else -> "$active active port forwards"
            }
            val subText = if (reconnecting > 0) "Reconnecting" else "${running.size} listeners open"
            val preview = running.take(4).joinToString(", ") { item ->
                val p = item.boundPort.takeIf { it > 0 } ?: item.port
                ":$p (${item.location})"
            } + if (running.size > 4) " +${running.size - 4} more" else ""
            val lines = running.take(6).map { item ->
                val p = item.boundPort.takeIf { it > 0 } ?: item.port
                val state = when (item.phase) {
                    "active" -> item.target
                    "reconnecting" -> "Reconnecting…"
                    else -> "Starting…"
                }
                ":$p → ${item.location} · $state"
            }
            val accent = if (reconnecting > 0) NotificationAccents.AMBER else NotificationAccents.GREEN
            val chip = if (reconnecting > 0) "$active/${running.size}" else "${running.size} ports"

            return PortForwardNotificationSpec(
                title = title,
                subText = subText,
                collapsedText = preview,
                lines = lines,
                summaryText = "Local phone ports open · tap to manage",
                accentColor = accent,
                singleActive = null,
                singleItem = null,
                stopLabel = "Stop all",
                shortChip = chip,
            )
        }
    }
}

internal object NotificationIcons {
    fun renderProgramBadge(context: Context, program: ProgramIdentity, accentColor: Int): Bitmap {
        val density = context.resources.displayMetrics.density
        val size = (48f * density).toInt().coerceAtLeast(48)
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val radius = 14f * density

        val baseR = 0x22; val baseG = 0x25; val baseB = 0x2B
        val accR = (accentColor shr 16) and 0xFF
        val accG = (accentColor shr 8) and 0xFF
        val accB = accentColor and 0xFF
        val mixR = (baseR * 82 + accR * 18) / 100
        val mixG = (baseG * 82 + accG * 18) / 100
        val mixB = (baseB * 82 + accB * 18) / 100
        val bgColor = (0xFF shl 24) or (mixR shl 16) or (mixG shl 8) or mixB
        val borderColor = (accentColor and 0x00FFFFFF) or (0x88 shl 24)
        val pad = 1.5f * density
        val rect = RectF(pad, pad, size - pad, size - pad)

        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bgColor
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(rect, radius, radius, fill)

        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = borderColor
            style = Paint.Style.STROKE
            strokeWidth = 1.25f * density
        }
        canvas.drawRoundRect(rect, radius, radius, border)

        val drawableRes = when (program.kind) {
            ProgramKind.CLAUDE -> R.drawable.ic_program_claude
            ProgramKind.CODEX -> R.drawable.ic_program_openai
            ProgramKind.VIM -> R.drawable.ic_program_vim
            ProgramKind.GIT -> R.drawable.ic_program_git
            ProgramKind.PYTHON -> R.drawable.ic_program_python
            ProgramKind.NODE -> R.drawable.ic_program_nodedotjs
            ProgramKind.CLOUDFLARE -> R.drawable.ic_program_cloudflare
            else -> null
        }
        val iconTint = when (program.kind) {
            ProgramKind.CLAUDE -> 0xFFE6A28A.toInt()
            ProgramKind.VIM -> 0xFF81BE79.toInt()
            ProgramKind.GIT -> 0xFFF2876C.toInt()
            ProgramKind.PYTHON -> 0xFF8CBDE5.toInt()
            ProgramKind.NODE -> 0xFF8BC77A.toInt()
            ProgramKind.CLOUDFLARE -> 0xFFFFB85C.toInt()
            else -> 0xFFE8ECF2.toInt()
        }

        val inset = (11f * density).toInt()
        val drawable: Drawable? = drawableRes?.let { context.getDrawable(it)?.mutate() }
        if (drawable != null) {
            drawable.setTint(iconTint)
            drawable.setBounds(inset, inset, size - inset, size - inset)
            drawable.draw(canvas)
        } else {
            val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = iconTint
                style = Paint.Style.STROKE
                strokeWidth = 2.1f * density
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val u = (size - inset * 2) / 24f
            val ox = inset.toFloat()
            val oy = inset.toFloat()
            fun lx(x: Float) = ox + x * u
            fun ly(y: Float) = oy + y * u
            when (program.kind) {
                ProgramKind.TMUX -> {
                    canvas.drawRoundRect(RectF(lx(2f), ly(3f), lx(22f), ly(21f)), 2f * u, 2f * u, stroke)
                    canvas.drawLine(lx(12f), ly(3f), lx(12f), ly(21f), stroke)
                    canvas.drawLine(lx(12f), ly(12f), lx(22f), ly(12f), stroke)
                }
                ProgramKind.MONITOR -> {
                    canvas.drawLine(lx(3f), ly(20f), lx(3f), ly(12f), stroke)
                    canvas.drawLine(lx(9f), ly(20f), lx(9f), ly(4f), stroke)
                    canvas.drawLine(lx(15f), ly(20f), lx(15f), ly(9f), stroke)
                    canvas.drawLine(lx(21f), ly(20f), lx(21f), ly(2f), stroke)
                }
                ProgramKind.SSH -> {
                    canvas.drawRoundRect(RectF(lx(8f), ly(10f), lx(21f), ly(21f)), 2f * u, 2f * u, stroke)
                    canvas.drawArc(RectF(lx(11f), ly(3f), lx(18f), ly(15f)), 180f, 180f, false, stroke)
                    canvas.drawLine(lx(3f), ly(5f), lx(6f), ly(8f), stroke)
                    canvas.drawLine(lx(6f), ly(8f), lx(3f), ly(11f), stroke)
                }
                else -> {
                    canvas.drawLine(lx(3f), ly(5f), lx(9f), ly(11f), stroke)
                    canvas.drawLine(lx(9f), ly(11f), lx(3f), ly(17f), stroke)
                    canvas.drawLine(lx(12f), ly(18f), lx(21f), ly(18f), stroke)
                }
            }
        }

        // Semantic status pip in bottom-right corner
        val pipRadius = 5f * density
        val pipCx = size - pipRadius - 2f * density
        val pipCy = size - pipRadius - 2f * density
        val pipRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF202328.toInt()
            style = Paint.Style.FILL
        }
        canvas.drawCircle(pipCx, pipCy, pipRadius + 1.5f * density, pipRing)
        val pipFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            style = Paint.Style.FILL
        }
        canvas.drawCircle(pipCx, pipCy, pipRadius, pipFill)

        return bitmap
    }
}
