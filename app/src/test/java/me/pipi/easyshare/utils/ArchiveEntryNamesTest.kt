package me.pipi.easyshare.utils

import java.util.zip.ZipException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ArchiveEntryNamesTest {
    @Test
    fun acceptsNestedAllianceEntryAndReturnsOnlyFileName() {
        assertEquals("photo.jpg", ArchiveEntryNames.safeFileName("0/photos/photo.jpg"))
        ArchiveEntryNames.validate("0/photos/")
    }

    @Test
    fun rejectsTraversalAndAbsolutePaths() {
        listOf("../secret", "folder/../../secret", "/absolute/file", "C:/absolute/file").forEach {
            assertThrows(IllegalArgumentException::class.java) {
                ArchiveEntryNames.safeFileName(it)
            }
        }
    }

    @Test
    fun legacyRootPrefixOnlyReturnsTheLeaf() {
        assertEquals("照片.jpg", ArchiveEntryNames.safeFileName("/0/DCIM/照片.jpg", true))
        assertEquals("a.txt", ArchiveEntryNames.safeFileName("/a.txt", true))
        listOf("/../a", "/dir\\..\\a", "//server/a", "/C:/a", "/.", "/", "/a\u0000b").forEach {
            assertThrows(IllegalArgumentException::class.java) {
                ArchiveEntryNames.safeFileName(it, true)
            }
        }
    }

    @Test
    fun platformCallbackRestoresStrictValidationAfterFailedLegacyHeader() {
        val callback = ZipPathValidatorCallback
        assertThrows(ZipException::class.java) {
            callback.readLegacyHeader {
                callback.onZipEntryAccess("/../file")
            }
        }
        assertThrows(ZipException::class.java) { callback.onZipEntryAccess("/file") }
        callback.readLegacyHeader { callback.onZipEntryAccess("/file") }
        assertThrows(ZipException::class.java) { callback.onZipEntryAccess("/file") }
    }

    @Test
    fun treatsBackslashesAsPathSeparators() {
        assertEquals("file.txt", ArchiveEntryNames.safeFileName("folder\\file.txt"))
        assertThrows(IllegalArgumentException::class.java) {
            ArchiveEntryNames.safeFileName("..\\secret")
        }
    }
}
