package com.nuvio.tv.updater

import android.content.Context
import android.os.Build
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import java.io.File
import java.util.zip.ZipFile

/**
 * Works out whether an update fits on the device. The system installer screen first makes its own copy of the APK,
 * without asking Android to clear caches for it, and reports a full disk as "There was a problem parsing the package."
 * An install session makes no such copy, so it is the way in when space is short.
 */
internal object UpdateInstallSpace {
    /** Asked for when the system says there is too little space although the estimate here says it fits. */
    private const val MIN_SHORTFALL_BYTES = 100L * 1024 * 1024

    /**
     * @property free bytes that can be written right now
     * @property allocatable bytes Android can offer an install, with clearable caches counted and its reserve left out
     * @property installed bytes the new version takes beside the old one, which stays until the install is done
     */
    data class Space(val free: Long, val allocatable: Long, val apk: Long, val installed: Long) {
        val fitsSystemInstaller: Boolean get() = free >= apk && allocatable >= apk + installed
        val fitsSession: Boolean get() = allocatable >= installed
        val shortfall: Long get() = maxOf(installed - allocatable, MIN_SHORTFALL_BYTES)
    }

    /** Reads the disk and [apkFile], so call it off the main thread. */
    fun measure(context: Context, apkFile: File): Space {
        val free = context.filesDir.usableSpace
        val allocatable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val storage = context.getSystemService(StorageManager::class.java)
                storage.getAllocatableBytes(storage.getUuidForPath(context.filesDir))
            }.getOrDefault(free)
        } else {
            free
        }
        return Space(free, allocatable, apkFile.length(), installedSize(apkFile, Build.SUPPORTED_ABIS.toList()))
    }

    /** The APK, the native libraries Android unpacks from it for this device, and room for the compiled code. */
    fun installedSize(apkFile: File, supportedAbis: List<String>): Long {
        val unpacked = runCatching {
            ZipFile(apkFile).use { zip ->
                val entries = zip.entries().toList()
                val code = entries.filter { it.name.endsWith(".dex") }.sumOf { it.size }
                val libraries = supportedAbis.asSequence()
                    .map { abi -> entries.filter { it.name.startsWith("lib/$abi/") } }
                    .firstOrNull { it.isNotEmpty() }
                    .orEmpty()
                    .sumOf { it.size }
                code + libraries
            }
        }.getOrDefault(0L)
        return apkFile.length() + unpacked
    }

    /** Room for a download that ran out of space and for installing it: about four times the APK, going by our releases. */
    fun neededToDownload(apkBytes: Long?): Long = maxOf((apkBytes ?: 0L) * 4, MIN_SHORTFALL_BYTES)

    fun isDiskFull(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.any { it is ErrnoException && it.errno == OsConstants.ENOSPC }
}
