package io.github.r1x1.concertina

object NativeBridge {
    init { System.loadLibrary("concertina_android") }
    @JvmStatic fun tailStateChanged() = NetworkSettings.tailStateChanged()
    @JvmStatic fun networkPromptsChanged() = NetworkSettings.promptsChanged()
    @JvmStatic fun connectionKey(endpoint: String): String = NetworkSettings.connectionKey(endpoint)
    @JvmStatic external fun create(): Long
    @JvmStatic external fun command(handle: Long, request: String): String
    @JvmStatic external fun poll(handle: Long, after: Long): String
    @JvmStatic external fun awaitUpdate(handle: Long, after: Long, timeoutMs: Long): Long
    @JvmStatic external fun readUpdate(handle: Long, after: Long): ByteArray
    @JvmStatic external fun listDirectory(request: String): String
    @JvmStatic external fun inspectPane(request: String): String
    @JvmStatic external fun uploadBatchCreate(): Long
    @JvmStatic external fun uploadBatchDestroy(handle: Long)
    @JvmStatic external fun transferAwait(handle: Long,after: Long): String
    @JvmStatic external fun uploadCreate(request: String, fd: Int = -1): Long
    @JvmStatic external fun uploadPoll(handle: Long): String
    @JvmStatic external fun uploadDestroy(handle: Long)
    @JvmStatic external fun downloadCreate(request: String, fd: Int = -1): Long
    @JvmStatic external fun downloadPoll(handle: Long): String
    @JvmStatic external fun downloadDestroy(handle: Long)
    @JvmStatic external fun forwardCreate(request: String): Long
    @JvmStatic external fun forwardAwait(handle: Long,after: Long): String
    @JvmStatic external fun forwardPoll(handle: Long): String
    @JvmStatic external fun forwardDestroy(handle: Long)
    @JvmStatic external fun networkCommand(request: String): String
    @JvmStatic external fun createProbe(): Long
    @JvmStatic external fun cancelProbe(id: Long)
    @JvmStatic external fun probeServer(id: Long,endpoint: String, builtIn: Boolean, key: String): String
    @JvmStatic external fun destroy(handle: Long)
}
