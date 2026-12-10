package com.photobackup.app

import com.photobackup.app.backup.Naming
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class NamingTest {

    private val t = LocalDateTime.of(2026, 12, 10, 14, 32, 5)

    @Test
    fun extension() {
        assertEquals("jpg", Naming.extension("IMG_20261210_143205.JPG", "image/jpeg"))
        assertEquals("mp4", Naming.extension("VID_1.mp4", null))
        assertEquals("heic", Naming.extension("no-extension", "image/heic"))
        assertEquals("jpg", Naming.extension("weird.name with space", "image/jpeg"))
        assertEquals("bin", Naming.extension("x", null))
    }

    @Test
    fun fileNamesWithoutCollisions() {
        val names = Naming.fileNames(listOf(t to "jpg", t.plusSeconds(1) to "jpg"))
        assertEquals(listOf("2026-12-10_14-32-05.jpg", "2026-12-10_14-32-06.jpg"), names)
    }

    @Test
    fun fileNamesWithCollisions() {
        val names = Naming.fileNames(listOf(t to "jpg", t to "jpg", t to "mp4", t to "jpg"))
        assertEquals(
            listOf("2026-12-10_14-32-05.jpg", "2026-12-10_14-32-05_2.jpg", "2026-12-10_14-32-05.mp4", "2026-12-10_14-32-05_3.jpg"),
            names,
        )
    }

    @Test
    fun zipBaseName() {
        val day = LocalDate.of(2026, 12, 10)
        assertEquals("2026-12-10", Naming.zipBaseName(day, day))
        assertEquals("2026-12-01 עד 2026-12-10", Naming.zipBaseName(LocalDate.of(2026, 12, 1), day))
        assertEquals("2026-12-01 עד 2026-12-10", Naming.zipBaseName(day, LocalDate.of(2026, 12, 1)))
    }

    @Test
    fun partName() {
        assertEquals("2026-12-10.zip", Naming.partName("2026-12-10", 1, 1))
        assertEquals("2026-12-10 חלק 2 מתוך 3.zip", Naming.partName("2026-12-10", 2, 3))
    }

    @Test
    fun splitBySize() {
        val sizes = listOf(40L, 50L, 30L, 100L, 10L)
        val parts = Naming.splitBySize(sizes, { it }, 100L)
        assertEquals(listOf(listOf(40L, 50L), listOf(30L), listOf(100L), listOf(10L)), parts)
        assertEquals(emptyList<List<Long>>(), Naming.splitBySize(emptyList<Long>(), { it }, 100L))
        // פריט גדול מהמקסימום מקבל חלק משלו
        assertEquals(listOf(listOf(10L), listOf(500L), listOf(10L)), Naming.splitBySize(listOf(10L, 500L, 10L), { it }, 100L))
    }
}
