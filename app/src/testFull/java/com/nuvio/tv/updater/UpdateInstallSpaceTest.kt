package com.nuvio.tv.updater

import com.nuvio.tv.updater.UpdateInstallSpace.Space
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateInstallSpaceTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val mb = 1024L * 1024

    // About what the 32-bit release measures.
    private fun space(free: Long, allocatable: Long) =
        Space(free = free * mb, allocatable = allocatable * mb, apk = 119 * mb, installed = 312 * mb)

    @Test
    fun `plenty of space leaves the system installer in use`() {
        assertTrue(space(free = 4_000, allocatable = 3_500).fitsSystemInstaller)
    }

    @Test
    fun `no room for the installer's own copy still leaves the direct install`() {
        val space = space(free = 800, allocatable = 500)
        assertFalse(space.fitsSystemInstaller)
        assertTrue(space.fitsSession)
    }

    @Test
    fun `space held by caches helps only the direct install`() {
        // The system installer's copy does not make Android clear caches, an install session does.
        val space = space(free = 60, allocatable = 900)
        assertFalse(space.fitsSystemInstaller)
        assertTrue(space.fitsSession)
    }

    @Test
    fun `too little space for either says how much is missing`() {
        val space = space(free = 150, allocatable = 100)
        assertFalse(space.fitsSystemInstaller)
        assertFalse(space.fitsSession)
        assertEquals(331 * mb, space.shortfall)
    }

    @Test
    fun `an install Android refused although it seemed to fit still asks for a useful amount`() {
        assertEquals(100 * mb, space(free = 1_100, allocatable = 800).shortfall)
    }

    @Test
    fun `installed size counts the libraries of this device only`() {
        val apk = apk("lib/arm64-v8a/libmpv.so" to 50_000, "lib/armeabi-v7a/libmpv.so" to 30_000, "classes.dex" to 7_000)
        assertEquals(apk.length() + 37_000, UpdateInstallSpace.installedSize(apk, listOf("armeabi-v7a", "armeabi")))
        assertEquals(apk.length() + 57_000, UpdateInstallSpace.installedSize(apk, listOf("arm64-v8a", "armeabi-v7a")))
    }

    @Test
    fun `a file that is not an APK counts as its own size`() {
        val file = folder.newFile("broken.apk").apply { writeBytes(ByteArray(500)) }
        assertEquals(500L, UpdateInstallSpace.installedSize(file, listOf("arm64-v8a")))
    }

    private fun apk(vararg entries: Pair<String, Int>): File = folder.newFile("update.apk").also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, size) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(ByteArray(size))
                zip.closeEntry()
            }
        }
    }
}
