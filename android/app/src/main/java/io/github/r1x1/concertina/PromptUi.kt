package io.github.r1x1.concertina

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONObject

@Composable internal fun ClientRequestUi(model: RexModel, withNetwork: (() -> Unit,() -> Unit) -> Unit) {
    if (!model.foreground) return
    val inbox = model.requests
    MessageNotice(inbox.notice, error = true) { inbox.notice = "" }
    val selected = inbox.selected
    if (selected == null) {
        val next = inbox.available.firstOrNull { it.opening!=null && !it.hidden && !it.busy }
            ?: inbox.available.firstOrNull { !it.hidden && !it.busy } ?: return
        if (model.activityOpen && model.inspection == null && next.opening==null) return
        val content = next.call.content
        FloatingNotice(next,timeout = null,onDismiss = { next.hidden = true }) {
            NoticeLine("${content.category} · ${next.server.label}", detail = content.title.take(96)) {
                if (next.opening!=null) NoticeAction("Decline") { next.send(refusal="refused") }
                else NoticeAction("Later", description = "Keep request in Activity") { next.hidden = true }
                NoticeAction("Review", primary = true) { inbox.review(next) }
            }
        }
        return
    }
    key(selected) {
        selected.opening?.let { ReviewOpen(model,selected,it,withNetwork) }
        val draft = selected.draft
        if (draft != null) SettingsDrawer("Rex prompt","Keep prompt in Activity",inbox::putAway,
            subtitle = selected.server.label) {
            PromptContent(draft,selected.busy,selected.error.ifBlank { selected.call.problem }) {
                selected.send(result = it)
            }
        }
    }
}

@Composable internal fun RequestRow(item: LiveRequest, review: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val content = item.call.content
    Row(Modifier.fillMaxWidth().clickable(enabled = !item.busy, onClickLabel = "Review request",onClick = review)
        .padding(horizontal = 16.dp,vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        val icon = when {
            item.opening==null -> R.drawable.lucide_circle_question_mark
            item.opening.file!=null -> R.drawable.lucide_file
            else -> R.drawable.lucide_link
        }
        Icon(painterResource(icon),null,Modifier.size(20.dp),tint = colors.primary)
        Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("${content.category} · ${item.server.label}", style = SettingsType.detail,
                maxLines = 1,overflow = TextOverflow.Ellipsis,color = colors.primary)
            Text(content.title,style = SettingsType.paneTitle,maxLines = 2,overflow = TextOverflow.Ellipsis)
        }
        ChromeSymbol(ChromeIcon.RIGHT,Modifier.size(18.dp),colors.onSurfaceVariant)
    }
}

@Composable private fun PromptExpiry(expiresAt: Long) {
    if (expiresAt <= 0L) return
    var now by remember(expiresAt) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(expiresAt) {
        while (now < expiresAt) { delay(1_000); now = System.currentTimeMillis() }
    }
    val seconds = ((expiresAt - now + 999) / 1000).coerceAtLeast(0)
    val label = when {
        seconds == 0L -> "Expired"
        seconds <= 60L -> "${seconds}s left"
        else -> "${(seconds + 59) / 60}m left"
    }
    Text(label,style = SettingsType.detail,color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable internal fun PromptContent(
    draft: PromptDraft, busy: Boolean, error: String, answer: (JSONObject) -> Unit,
) {
    val prompt = draft.prompt
    val colors = MaterialTheme.colorScheme
    var confirmCancel by remember { mutableStateOf(false) }
    val text = draft.field.text
    val keyboard = LocalSoftwareKeyboardController.current
    val filtered = remember(prompt,text) { prompt.filter(text) }
    val list = rememberLazyListState()
    LaunchedEffect(text) { if (prompt.pick) list.scrollToItem(0) }
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        val compact = maxHeight < 220.dp
        val actions: @Composable () -> Unit = {
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp,vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp,Alignment.End),
                itemVerticalAlignment = Alignment.CenterVertically) {
                TextButton({ confirmCancel = true },enabled = !busy) { Text("Cancel prompt") }
                when {
                    prompt.multiple -> Button({ answer(draft.choices()) },enabled = !busy) {
                        Text("${prompt.confirm.ifBlank { "Confirm" }} (${draft.selected.size})")
                    }
                    !prompt.pick -> Button({ answer(draft.text()) },enabled = !busy) {
                        Text(prompt.confirm.ifBlank { "Submit" })
                    }
                    prompt.allowOther -> Button({ answer(draft.text()) },enabled = !busy) { Text("Use typed text") }
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotBlank()) Text(error,Modifier.padding(horizontal = 16.dp,vertical = 4.dp),
                style = SettingsType.detail,color = colors.error)
            LazyColumn(Modifier.weight(1f).fillMaxWidth(),state = list,
                contentPadding = PaddingValues(top = 16.dp,bottom = 12.dp)) {
                item {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(prompt.action.ifBlank { "Rex action" },Modifier.weight(1f),style = SettingsType.detail,
                                color = colors.onSurfaceVariant,maxLines = 2,overflow = TextOverflow.Ellipsis)
                            PromptExpiry(prompt.expiresAt)
                        }
                        Text(prompt.title,style = SettingsType.title)
                        OutlinedTextField(draft.field, { draft.field = it },Modifier.fillMaxWidth(),
                            label = { Text(if (prompt.pick) "Filter choices" else "Your answer") },
                            placeholder = { Text(prompt.placeholder) },
                            enabled = !busy, singleLine = true,
                            trailingIcon = if (text.isNotEmpty()) ({
                                ChromeButton(ChromeIcon.CLOSE,"Clear text",enabled = !busy) {
                                    draft.field = TextFieldValue()
                                }
                            }) else null,
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false,imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }))
                        if (prompt.pick) Text(
                            if (prompt.multiple) "${draft.selected.size} selected · ${filtered.size} shown"
                            else if (filtered.isEmpty()) "No matches" else "Choose one",
                            style = SettingsType.detail,color = colors.onSurfaceVariant)
                        HorizontalDivider(color = colors.outlineVariant)
                    }
                }
                items(filtered, key = { it.id }) { choice ->
                    PromptRow(choice,prompt.multiple,choice.id in draft.selected,!busy) {
                        if (prompt.multiple) draft.toggle(choice.id) else answer(draft.choice(choice.id))
                    }
                }
                if (compact) item { actions() }
            }
            if (!compact) {
                HorizontalDivider(color = colors.outlineVariant)
                actions()
            }
        }
    }
    if (confirmCancel) AlertDialog(
        onDismissRequest = { confirmCancel = false },
        title = { Text("Cancel on every device?") },
        text = { Text("This ends the Rex prompt for everyone. To answer later, close this screen and find it in Activity.") },
        confirmButton = { TextButton({
            confirmCancel = false
            answer(JSONObject().put("cancelled",true))
        },enabled = !busy) { Text("Cancel for everyone") } },
        dismissButton = { TextButton({ confirmCancel = false }) { Text("Keep open") } },
    )
}

@Composable private fun PromptRow(
    item: PromptChoice, multiple: Boolean, selected: Boolean, enabled: Boolean, choose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val icon = when (item.icon) {
        "document" -> R.drawable.lucide_file
        "folder" -> R.drawable.lucide_folder
        "branch" -> R.drawable.lucide_git_branch
        "database" -> R.drawable.lucide_database
        "package" -> R.drawable.lucide_package
        "link" -> R.drawable.lucide_link
        "person" -> R.drawable.lucide_user
        "tag" -> R.drawable.lucide_tag
        "star" -> R.drawable.lucide_star
        "terminal" -> R.drawable.lucide_terminal
        "code" -> R.drawable.lucide_code_xml
        "server" -> R.drawable.lucide_server
        "globe" -> R.drawable.lucide_globe
        "clock" -> R.drawable.lucide_clock
        "gear" -> R.drawable.lucide_settings
        "plus" -> R.drawable.lucide_plus
        else -> null
    }
    val action = if (multiple) Modifier.toggleable(selected,enabled,Role.Checkbox) { choose() }
        else Modifier.clickable(enabled = enabled,onClickLabel = "Choose",onClick = choose)
    Row(Modifier.fillMaxWidth().then(action).heightIn(min = 52.dp).padding(horizontal = 16.dp,vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),verticalAlignment = Alignment.CenterVertically) {
        if (multiple) Checkbox(selected,onCheckedChange = null,enabled = enabled)
        if (icon != null) Icon(painterResource(icon),null,Modifier.size(18.dp),tint = colors.onSurfaceVariant)
        Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.title,style = SettingsType.paneTitle)
            if (item.subtitle.isNotBlank()) Text(item.subtitle,style = SettingsType.detail,color = colors.onSurfaceVariant)
            if (item.detail.isNotBlank()) Text(item.detail,style = SettingsType.detail,color = colors.primary)
        }
        if (!multiple) ChromeSymbol(ChromeIcon.RIGHT,Modifier.size(18.dp),colors.onSurfaceVariant)
    }
}
