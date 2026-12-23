package com.nuvio.tv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.nuvio.tv.updater.ApkInstaller
import com.nuvio.tv.updater.UpdateInstallResultReceiver
import com.nuvio.tv.updater.UpdateInstallSpace
import java.io.File
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking

/** The same choice as UpdateViewModel.installUpdateOrRequestPermission, around the app's own installer files. */
class MainActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        thread(isDaemon = true) {
            runBlocking {
                UpdateInstallResultReceiver.outOfSpace.collect {
                    log("MESSAGE not enough space, free up ${UpdateInstallSpace.measure(this@MainActivity, it).shortfall shr 20} MB (from Android's answer)")
                }
            }
        }
        run(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        run(intent)
    }

    private fun run(intent: Intent) {
        val mode = intent.getStringExtra("mode") ?: return
        thread {
            val apk = File(filesDir, "updates/update.apk")
            val space = UpdateInstallSpace.measure(this, apk)
            log("mode=$mode free=${space.free shr 20} allocatable=${space.allocatable shr 20} apk=${space.apk shr 20} installed=${space.installed shr 20} fitsSystem=${space.fitsSystemInstaller} fitsSession=${space.fitsSession}")
            if (mode == "system" || (mode == "auto" && space.fitsSystemInstaller)) {
                log("ROUTE system installer")
                ApkInstaller.launchSystemInstaller(this, apk)
                return@thread
            }
            log("ROUTE direct")
            runCatching { ApkInstaller.install(this, apk, background = false) }.onFailure {
                val now = UpdateInstallSpace.measure(this, apk)
                if (!now.fitsSession) log("MESSAGE not enough space, free up ${now.shortfall shr 20} MB ($it)")
                else { log("FALLBACK to the system installer ($it)"); ApkInstaller.launchSystemInstaller(this, apk) }
            }
        }
    }

    private fun log(text: String) { Log.i("ONNCHECK", text) }
}
