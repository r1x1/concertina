package io.github.r1x1.concertina

import android.app.Application
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/** Called only by the positive button. The caller owns the coroutine for the
 * lifetime of this one confirmation. Cancellation never queues a later launch. */
internal suspend fun acceptOpen(
    model: RexModel, entry: LiveRequest, resumed: () -> Boolean, browser: (String) -> Boolean,
) {
    val open = entry.opening ?: return
    val inbox = model.requests
    val app = model.getApplication<Application>()
    val held = mutableListOf<PortForward>()
    var dispatched = false
    var pendingFile: FileDownloadTarget? = null

    fun current() = model.foreground && inbox.selected === entry && !entry.busy && entry.current() &&
        model.servers.any { it.id == entry.server.id && it.enabled && it.endpoint == entry.server.endpoint }

    fun decline(message: String, code: String = "internal") {
        inbox.notice = message
        if (current()) entry.send(refusal = code)
    }

    suspend fun verify(): Long? {
        if (!current()) return null
        val nonce = entry.client.verifyOpen(entry.epoch,entry.call.id)
        return nonce?.takeIf { current() && resumed() }
    }

    try {
        withTimeout(9_500) {
            val first = verify() ?: return@withTimeout decline("The request changed or ended. Nothing was opened.","refused")
            val state = entry.client.state.value
            val route = open.source.route(state.catalog)
            // These transitional revisions accept host IDs but omit them from
            // session views. A dependent operation could reach the wrong host.
            if (open.needsNetwork && state.serverInfo.negotiatedRevision in 45L..47L)
                return@withTimeout decline("Rex can’t identify this pane’s host. Update the server to open this link.","not_supported")
            suspend fun reserve(port: RequestedPort, lifetime: ForwardLifetime): PortForward {
                val item = PortForwards.reserve(entry.server,open.source.session,route,port.host,port.port,lifetime)
                held.add(item)
                return item
            }
            open.callback?.let { reserve(it,ForwardLifetime.CALLBACK) }
            val local = open.local?.let { reserve(it,ForwardLifetime.BROWSER) }
            // The server may have ended the request while the service was
            // binding a socket or attaching its helper to the session.
            val nonce = if (held.isEmpty()) first else verify()
            if (nonce==null || !current() || !resumed())
                return@withTimeout decline("The request changed or ended. Nothing was opened.","refused")
            if (held.any { PortForwards.current(it.id) != it })
                return@withTimeout decline("The temporary forward stopped. Nothing was opened.")

            if (open.file!=null) {
                val target = open.download(entry.server,state)
                pendingFile = target
                when (model.downloads.openRequested(target)) {
                    PreviewDispatch.OPENED -> Unit
                    PreviewDispatch.BUSY -> return@withTimeout decline("Finish the current download first.","refused")
                    PreviewDispatch.CANCELED -> return@withTimeout decline("The file preview was closed.","refused")
                    PreviewDispatch.UNSUPPORTED, PreviewDispatch.FAILED -> {
                        val code = if (model.downloads.failure?.received == true) "not_supported" else "internal"
                        entry.send(refusal = code)
                        return@withTimeout
                    }
                }
            } else if (!browser(open.browserUrl(local?.boundPort))) {
                return@withTimeout decline("No browser is available to open this link.")
            }
            dispatched = true
            if (!entry.send(nonce = nonce)) {
                // The browser/viewer has already opened. Never offer it again.
                entry.busy = true
                if (inbox.selected === entry) inbox.putAway()
                inbox.notice = "Opened, but Rex couldn’t receive the response."
            }
        }
    } catch (_: TimeoutCancellationException) {
        decline("The request timed out before it could open.")
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: ForwardUnavailable) {
        decline(error.message.orEmpty())
    } catch (_: Exception) {
        decline("Couldn’t open the request. Check the server and try again.")
    } finally {
        if (!dispatched) {
            for (item in held) if (PortForwards.current(item.id) != null) PortForwards.stop(app,item.id)
            if (pendingFile != null && model.downloads.viewing === pendingFile) model.downloads.cancel()
        }
    }
}
