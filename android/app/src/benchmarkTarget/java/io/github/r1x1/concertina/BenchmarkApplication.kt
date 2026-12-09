package io.github.r1x1.concertina

/** The offline preview is available from the empty server list. */
class BenchmarkApplication : ConcertinaApplication() {
    override fun onCreate() {
        getSharedPreferences("rex", MODE_PRIVATE).edit()
            .putString("servers", "[]")
            .remove("active_server")
            .remove("connected_servers")
            .apply()
        getSharedPreferences("network", MODE_PRIVATE).edit()
            .putBoolean("tailscale_suspended", true)
            .apply()
        super.onCreate()
    }
}
