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
    suspend fun upload(target: ImageTarget,image: StagedImage,onProgress: (String,Float)->Unit): RexUploadResult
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
    override suspend fun upload(target: ImageTarget,image: StagedImage,onProgress: (String,Float)->Unit): RexUploadResult {
        val request=JSONObject().put("endpoint",target.endpoint).put("session",target.session).put("block",target.block)
            .put("path",image.file.absolutePath).put("name",image.name).put("ref","upload:${UUID.randomUUID()}")
        val handle=NativeBridge.uploadCreate(request.put("batch",batch).toString())
        check(handle!=0L) {"Could not start file upload"}
        try {
            var revision=0L
            while(true) {
                currentCoroutineContext().ensureActive()
                val status=awaitTransfer(handle,revision,NativeBridge::uploadDestroy)
                revision=status.optLong("revision");val phase=status.getString("phase")
                if(phase in listOf("done","unsupported","failed","uncertain","canceled")) return RexUploadResult(phase,status.optString("error"))
                val total=status.optLong("total");val sent=status.optLong("sent")
                onProgress(phase,if(total>0) (sent.toDouble()/total).toFloat().coerceIn(0f,1f) else 0f)
            }
        } catch(error: CancellationException) {throw error}
        catch(error: Exception) {return RexUploadResult("uncertain","Could not confirm the file upload. Check the original terminal before trying again.")}
        finally {NativeBridge.uploadDestroy(handle)}
    }
}
