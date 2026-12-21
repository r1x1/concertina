package io.github.r1x1.concertina

import androidx.compose.runtime.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.json.JSONArray
import org.json.JSONObject

// Keep private questions, choices and answers out of AppState.toString() and
// saved state. Only a fresh snapshot from this connection can create a call.
class ClientRequest private constructor(
    internal val id: String,
    internal val content: RequestContent,
    internal val attempt: Long,
    internal val problem: String,
    internal val verified: Long,
) {
    companion object {
        internal fun parse(item: JSONObject): ClientRequest? {
            val id = (item.opt("callId") as? String)?.takeIf(String::isNotBlank) ?: return null
            val content = runCatching {
                when (item.optString("kind")) {
                    "prompt" -> RexPrompt.parse(item)
                    "open" -> RexOpen.parse(item)
                    else -> UnsupportedRequest
                }
            }.getOrDefault(UnsupportedRequest)
            return ClientRequest(id,content,item.optLong("attempt"),item.label("problem"),item.optLong("verified"))
        }
    }
}

internal sealed interface RequestContent {
    val title: String
    val category: String
}

internal object UnsupportedRequest: RequestContent {
    override val title = ""
    override val category = ""
}

private fun JSONObject.label(name: String, limit: Int = 512) =
    (opt(name) as? String)?.rexLabel(limit).orEmpty()

internal class PromptChoice(
    val id: String, val title: String, val subtitle: String, val detail: String, val icon: String, val selected: Boolean,
)

internal class RexPrompt(
    override val title: String, val action: String, val expiresAt: Long,
    val placeholder: String, val value: String, val confirm: String,
    val pick: Boolean, val multiple: Boolean, val allowOther: Boolean, val items: List<PromptChoice>,
) : RequestContent {
    override val category = "Rex prompt"

    fun filter(query: String): List<PromptChoice> {
        if (query.isBlank()) return items
        val terms = query.trim().split(Regex("\\s+"))
        return items.filter { item ->
            terms.all { term ->
                item.title.contains(term,true) || item.subtitle.contains(term,true) ||
                    item.detail.contains(term,true) || item.id.contains(term,true)
            }
        }
    }

    companion object {
        fun parse(request: JSONObject): RexPrompt {
            val prompt = request.getJSONObject("prompt")
            val pick = when (prompt.getString("kind")) {
                "input" -> false
                "pick" -> true
                else -> error("Unsupported prompt")
            }
            val title = prompt.label("title", 2048)
            val multiple = pick && prompt.optBoolean("multiple")
            val other = pick && prompt.optBoolean("allow_other")
            require(title.isNotBlank() && !(multiple && other))
            val seen = hashSetOf<String>()
            val items = if (!pick) emptyList() else prompt.optJSONArray("items").objects { raw ->
                val item = raw as JSONObject
                val id = item.getString("id")
                require(id.isNotEmpty() && seen.add(id) && seen.size <= 2000)
                val name = item.label("title").ifBlank { id.rexLabel() }.ifBlank { "Choice ${seen.size}" }
                PromptChoice(id,name,item.label("subtitle"),item.label("detail"),item.label("icon",32),
                    multiple && item.optBoolean("selected"))
            }
            return RexPrompt(title,request.label("action"),request.optLong("expiresAt"),
                prompt.label("placeholder"),(prompt.opt("value") as? String).orEmpty(),prompt.label("confirm",96),
                pick,multiple,other,items)
        }
    }
}

/** The draft survives an Activity recreation, but never a new control connection. */
internal class PromptDraft(val prompt: RexPrompt) {
    var field by mutableStateOf(TextFieldValue(prompt.value,TextRange(prompt.value.length)))
    var selected by mutableStateOf(prompt.items.filter { it.selected }.map { it.id }.toSet())
        private set
    fun toggle(id: String) {
        if (prompt.multiple && prompt.items.any { it.id == id })
            selected = if (id in selected) selected - id else selected + id
    }
    fun text(): JSONObject {
        require(!prompt.pick || prompt.allowOther)
        return JSONObject().put("text",field.text)
    }
    fun choice(id: String): JSONObject {
        require(prompt.pick && !prompt.multiple && prompt.items.any { it.id == id })
        return JSONObject().put("ids",JSONArray().put(id))
    }
    fun choices(): JSONObject {
        require(prompt.multiple)
        return JSONObject().put("ids",JSONArray(prompt.items.filter { it.id in selected }.map { it.id }))
    }
}

internal class LiveRequest(
    val server: ServerProfile, val client: RexConnection, val epoch: Long, initial: ClientRequest,
) {
    var call by mutableStateOf(initial)
        private set
    val draft = (initial.content as? RexPrompt)?.let(::PromptDraft)
    val opening = initial.content as? RexOpen
    var hidden by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")

    fun update(next: ClientRequest) {
        if (call.attempt != next.attempt) {
            busy = false
            error = ""
        }
        call = next
    }

    fun current(): Boolean {
        val state = client.state.value
        return state.connected && server.endpoint == client.savedEndpoint && state.connectionEpoch == epoch &&
            state.requests.any { it.id == call.id }
    }

    fun send(result: JSONObject? = null, refusal: String? = null, nonce: Long = 0): Boolean {
        if (busy || !current()) return false
        error = ""
        busy = client.respond(epoch,call.id,result,refusal,nonce)
        if (!busy) error = "Couldn’t send the response. Check the connection."
        return busy
    }
}

/** Keep several servers' calls distinct, even when both call IDs are "1". */
internal class RequestInbox(private val onFocusChange: () -> Unit) {
    var notice by mutableStateOf("")
    var entries by mutableStateOf<List<LiveRequest>>(emptyList())
        private set
    var selected by mutableStateOf<LiveRequest?>(null)
        private set
    val available get() = entries.filter { it.call.content != UnsupportedRequest }

    fun sync(server: ServerProfile, client: RexConnection, state: AppState) {
        val calls = if (state.connected && server.enabled && state.endpoint == server.endpoint)
            state.requests else emptyList()
        if (calls.isEmpty() && entries.none { it.client === client }) return
        val next = entries.filter { it.client !== client }.toMutableList()
        for (call in calls) {
            val previous = entries.find { it.client === client && it.epoch == state.connectionEpoch && it.call.id == call.id }
            val entry = previous?.also { it.update(call) } ?: LiveRequest(server,client,state.connectionEpoch,call)
            if (entry.call.content == UnsupportedRequest && previous == null) entry.send(refusal = "not_supported")
            next.add(entry)
        }
        // New arrivals cannot replace a dialog under a finger or a keyboard.
        replace(entries.filter { it in next } + next.filterNot { it in entries })
    }

    fun remove(serverId: String) = replace(entries.filterNot { it.server.id == serverId })
    fun clear() = replace(emptyList())
    private fun replace(next: List<LiveRequest>) {
        entries = next
        if (selected != null && selected !in next) {
            selected = null
            onFocusChange()
        }
    }

    fun review(item: LiveRequest) {
        if (item !in available || !item.current()) return
        item.hidden = true
        selected = item
        onFocusChange()
    }

    fun putAway() {
        selected = null
        onFocusChange()
    }
}
