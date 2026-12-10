package dev.tidytv.core.ops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WallsTest {
    @Test fun newestSortsFirst() {
        val older = Walls.newName(1_700_000_000_000L, "Beach.JPG")
        val newer = Walls.newName(1_800_000_000_000L, "Mountains at dawn.png")
        assertTrue(newer < older)
        assertEquals(listOf(newer, older, "01-snow-peaks.jpg"), Walls.parse("$older\n01-snow-peaks.jpg\n$newer\nok\n"))
        assertTrue(newer.endsWith("-mountains-at-dawn.jpg"))
    }

    @Test fun unlockOnlyTouchesTheLock() {
        val conf = Walls.unlockConf(42L).lines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(listOf("lock=off", "ntv.stamp=42"), conf)
    }

    @Test fun onlySafePictureNames() {
        assertEquals(listOf("a.jpg"), Walls.parse("a.jpg\nnotes.txt\nbad name.jpg\n\$(rm).jpg\nok"))
        assertThrows(IllegalArgumentException::class.java) { Walls.delete("../../x.jpg") }
        assertThrows(IllegalArgumentException::class.java) { Walls.delete("x.sh") }
    }
}
