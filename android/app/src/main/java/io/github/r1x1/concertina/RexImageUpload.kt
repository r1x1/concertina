package io.github.r1x1.concertina

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.util.UUID

internal data class RexUploadResult(val phase: String,val error: String)
internal fun interface RexUploadBackend {
    fun beginSelection(): RexUploadBackend=this
    fun endSelection() {}
    suspend fun upload(target: ImageTarget,image: PreparedUpload,onProgress: (String,Long,Long)->Unit): RexUploadResult
}
internal suspend fun awaitTransfer(handle: Long,revision: Long,destroy: (Long)->Unit): JSONObject =
    suspendCancellableCoroutine { continuation->
        continuation.invokeOnCancellation {destroy(handle)}
        Dispatchers.IO.dispatch(continuation.context,Runnable {
            continuation.resumeWith(runCatching {JSONObject(NativeBridge.transferAwait(handle,revision))})
        })
    }

internal class RexImageUpload(private val batch: Long=0): RexUploadBackend {
    override fun beginSelection(): RexUploadBackend {
        val handle=NativeBridge.uploadBatchCreate()
        check(handle!=0L) {"Could not start file selection"}
        return RexImageUpload(handle)
    }
    override fun endSelection() {if(batch!=0L) NativeBridge.uploadBatchDestroy(batch)}
    override suspend fun upload(target: ImageTarget,image: PreparedUpload,onProgress: (String,Long,Long)->Unit): RexUploadResult {
        val request=JSONObject().put("endpoint",target.endpoint).put("session",target.session).put("block",target.block).put("route",target.route.id)
            .put("name",image.name).put("ref","upload:${UUID.randomUUID()}")
        val handle=image.source.start(request.put("batch",batch),NativeBridge::uploadCreate)
        check(handle!=0L) {"Could not start file upload"}
        try {
            var revision=0L
            while(true) {
                currentCoroutineContext().ensureActive()
                val status=awaitTransfer(handle,revision,NativeBridge::uploadDestroy)
                revision=status.optLong("revision");val phase=status.getString("phase")
                if(phase in listOf("done","unsupported","failed","uncertain","canceled")) return RexUploadResult(phase,status.optString("error"))
                onProgress(phase,status.optLong("sent"),status.optLong("total"))
            }
        } catch(error: CancellationException) {throw error}
        catch(error: Exception) {return RexUploadResult("uncertain","Could not confirm the file upload. Check the original terminal before trying again.")}
        finally {NativeBridge.uploadDestroy(handle)}
    }
}
