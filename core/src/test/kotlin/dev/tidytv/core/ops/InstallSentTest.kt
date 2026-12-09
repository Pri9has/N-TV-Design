package dev.tidytv.core.ops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InstallSentTest {
    @Test fun quotesTheNameAndAlwaysRemovesTheCopy() {
        assertEquals(
            "cp '/sdcard/Download/NTVDesign/My app (2).apk' /data/local/tmp/ntv_install.apk && " +
                "pm install -r /data/local/tmp/ntv_install.apk; rm -f /data/local/tmp/ntv_install.apk",
            Commands.installSent("/sdcard/Download/NTVDesign/My app (2).apk"),
        )
    }

    @Test fun singleQuotesInTheNameStayInsideTheQuotes() {
        val cmd = Commands.installSent("/sdcard/Download/NTVDesign/it's.apk")
        assertEquals("cp '/sdcard/Download/NTVDesign/it'\\''s.apk' ", cmd.substringBefore("/data/local/tmp"))
    }

    @Test fun onlyApksInASendFolder() {
        assertThrows(IllegalArgumentException::class.java) { Commands.installSent("/sdcard/Download/NTVDesign/photo.jpg") }
        assertThrows(IllegalArgumentException::class.java) { Commands.installSent("/data/local/tmp/x.apk") }
    }
}
