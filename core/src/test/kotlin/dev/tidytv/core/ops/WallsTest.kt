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

    @Test fun slideshowSettingsRoundTrip() {
        val conf = Walls.conf(42L, "2h", listOf("00-1-a.jpg", "b.png"))
        assertEquals(Walls.Show("2h", listOf("00-1-a.jpg", "b.png")), Walls.parseShow(conf))
        assertEquals(Walls.Show(), Walls.parseShow(Walls.conf(42L)))
        assertEquals(Walls.Show("off", listOf("a.jpg")), Walls.parseShow("rotate=\$(x)\nwallpaper.pick=a.jpg, ../b.jpg,c.txt\n"))
        assertThrows(IllegalArgumentException::class.java) { Walls.conf(1L, "2h; rm", emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { Walls.conf(1L, "2h", listOf("x y.jpg")) }
    }

    @Test fun screenSizeFromWm() {
        assertEquals(3840 to 2160, Walls.parseSize("Physical size: 3840x2160\nend"))
        assertEquals(1280 to 720, Walls.parseSize("Physical size: 3840x2160\nOverride size: 1280x720\nend"))
        assertEquals(null, Walls.parseSize("nothing here\nend"))
    }

    @Test fun onlySafePictureNames() {
        assertEquals(listOf("a.jpg"), Walls.parse("a.jpg\nnotes.txt\nbad name.jpg\n\$(rm).jpg\nok"))
        assertThrows(IllegalArgumentException::class.java) { Walls.delete("../../x.jpg") }
        assertThrows(IllegalArgumentException::class.java) { Walls.delete("x.sh") }
    }
}
