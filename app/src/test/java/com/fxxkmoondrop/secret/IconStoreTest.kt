package com.fxxkmoondrop.secret

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class IconStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun smallAndLargeImagesAlwaysEncodeFreshOutput() {
        for (size in listOf(64, 127, 128, 4096)) {
            for (oldCache in listOf(false, true)) {
                val dir = temporary.newFolder()
                val cache = File(dir, "moondrop_custom_icon.png")
                if (oldCache) cache.writeText("stale image")
                val permanent = File(dir, IconStore.FILE_NAME)
                permanent.writeText("previous icon")
                val targets = mutableListOf<Int>()
                val fresh = "new $size".toByteArray()
                val png = IconStore.encodePng(size) { target ->
                    targets.add(target)
                    fresh
                }
                IconStore.replaceLocal(permanent, png)
                assertEquals(listOf(minOf(size, 512)), targets)
                assertArrayEquals(fresh, permanent.readBytes())
                assertEquals(if (oldCache) 2 else 1, dir.listFiles()!!.size)
                if (oldCache) assertEquals("stale image", cache.readText())
            }
        }
    }

    @Test fun oversizedEncodingRetriesWithSmallerTargets() {
        val targets = mutableListOf<Int>()
        val png = IconStore.encodePng(4096) {
            targets.add(it)
            if (targets.size < 3) ByteArray(IconStore.MAX_BYTES + 1) else byteArrayOf(42)
        }
        assertEquals(listOf(512, 384, 288), targets)
        assertArrayEquals(byteArrayOf(42), png)
    }

    @Test fun failedEncodingPreservesPermanentIcon() {
        val permanent = temporary.newFile(IconStore.FILE_NAME)
        permanent.writeText("previous icon")
        for (size in listOf(64, 127, 128, 4096)) {
            assertThrows(IOException::class.java) {
                val png = IconStore.encodePng(size) { ByteArray(IconStore.MAX_BYTES + 1) }
                IconStore.replaceLocal(permanent, png)
            }
            assertThrows(IOException::class.java) {
                val png = IconStore.encodePng(size) { byteArrayOf() }
                IconStore.replaceLocal(permanent, png)
            }
            assertEquals("previous icon", permanent.readText())
        }
        assertThrows(IllegalArgumentException::class.java) {
            IconStore.replaceLocal(permanent, byteArrayOf())
        }
        assertEquals("previous icon", permanent.readText())
        assertEquals(1, temporary.root.listFiles()!!.size)
    }

    @Test fun failedAtomicReplacementCleansTemporaryFile() {
        val destination = temporary.newFolder(IconStore.FILE_NAME)
        val existing = File(destination, "existing")
        existing.writeText("keep")
        assertThrows(IOException::class.java) {
            IconStore.replaceLocal(destination, byteArrayOf(42))
        }
        assertEquals("keep", existing.readText())
        assertEquals(listOf(destination), temporary.root.listFiles()!!.toList())
    }

    @Test fun trimAlphaBoundsFindsTightContentBoxAndIgnoresFaintPixels() {
        val alphas = IntArray(4 * 4)
        // Faint noise below threshold
        alphas[0] = 5
        alphas[15] = 11
        // Solid pixels at (1,1) and (2,2)
        alphas[1 * 4 + 1] = 12
        alphas[2 * 4 + 2] = 255
        val bounds = IconStore.trimAlphaBounds(4, 4, alphas, alphaThreshold = 12)
        assertEquals(IconStore.TrimBounds(1, 1, 3, 3), bounds)

        assertNull(IconStore.trimAlphaBounds(4, 4, IntArray(16) { 10 }, alphaThreshold = 12))
    }

    @Test fun fourSlotKeysUrisAndFallbackDrawablesAreMapped() {
        assertEquals(IconStore.Slot.MAIN, IconStore.slotForProviderKey("moondrop_icon"))
        assertEquals(IconStore.Slot.LEFT, IconStore.slotForProviderKey("moondrop_icon_left"))
        assertEquals(IconStore.Slot.RIGHT, IconStore.slotForProviderKey("moondrop_icon_right"))
        assertEquals(IconStore.Slot.CASE, IconStore.slotForProviderKey("moondrop_icon_case"))
        assertNull(IconStore.slotForProviderKey("other"))

        assertEquals(
            "content://com.fxxkmoondrop.secret.prefs/moondrop_icon_case?v=3",
            IconStore.uriForSlot(IconStore.Slot.CASE, 3),
        )
        assertEquals(R.drawable.ic_headphones, IconStore.resolveFallbackDrawableRes(IconStore.Slot.MAIN))
        assertEquals(R.drawable.ic_earbud_left, IconStore.resolveFallbackDrawableRes(IconStore.Slot.LEFT))
        assertEquals(R.drawable.ic_earbud_right, IconStore.resolveFallbackDrawableRes(IconStore.Slot.RIGHT))
        assertEquals(R.drawable.ic_earbud_case, IconStore.resolveFallbackDrawableRes(IconStore.Slot.CASE))
    }
}
