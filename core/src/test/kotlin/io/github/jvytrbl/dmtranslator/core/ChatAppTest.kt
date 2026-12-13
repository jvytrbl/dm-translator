package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.incoming.ChatApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ChatAppTest {
    @Test fun `only Instagram and TikTok are recognised`() {
        assertEquals(ChatApp.INSTAGRAM, ChatApp.from("com.instagram.android"))
        assertEquals(ChatApp.TIKTOK, ChatApp.from("com.zhiliaoapp.musically"))
        assertEquals(ChatApp.TIKTOK, ChatApp.from("com.ss.android.ugc.trill"))
        listOf("com.whatsapp", "com.instagram.barcelona", "com.android.chrome", "", null).forEach { assertNull(it, ChatApp.from(it)) }
    }

    @Test fun `TikTok is chats only with no reply ideas`() {
        assertFalse(ChatApp.TIKTOK.browse)
        assertFalse(ChatApp.TIKTOK.suggest)
        assertTrue(ChatApp.INSTAGRAM.browse && ChatApp.INSTAGRAM.suggest)
    }

    @Test fun `the accessibility config lists exactly these packages`() {
        val xml = File("../app/src/main/res/xml/accessibility_service_config.xml").readText()
        val listed = Regex("""android:packageNames="([^"]*)"""").find(xml)!!.groupValues[1].split(',').map { it.trim() }.toSet()
        assertEquals(ChatApp.allPackages, listed)
    }
}
