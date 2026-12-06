package dev.detour.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilePickerTest {
    private val table = mapOf("jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "mp4" to "video/mp4", "heic" to "image/heic")
    private fun mimes(vararg accept: String) = FilePicker.mimeTypes(accept.toList()) { table[it] }

    @Test
    fun extensionsBecomeFileTypes() {
        // What Instagram's upload button asks for (the reason the picker never opened before).
        assertEquals(listOf("image/jpeg", "image/png", "video/mp4"), mimes(".jpg,.jpeg,.png,.mp4"))
    }

    @Test
    fun typesAndWildcardsStay() {
        assertEquals(listOf("image/*", "video/*"), mimes("image/*", "video/*"))
        assertEquals(listOf("image/jpeg", "image/heic"), mimes("image/jpeg", ".heic"))
    }

    @Test
    fun unknownOrEmptyMeansAnyFile() {
        assertEquals(emptyList<String>(), mimes(""))
        assertEquals(emptyList<String>(), mimes(".xyz"))
        assertEquals(emptyList<String>(), mimes())
    }

    @Test
    fun usernames() {
        assertTrue(SocialUrlPolicy.isUsername("peterruffolo"))
        assertTrue(SocialUrlPolicy.isUsername("some.friend_2"))
        assertFalse(SocialUrlPolicy.isUsername("reels"))
        assertFalse(SocialUrlPolicy.isUsername("direct"))
        assertFalse(SocialUrlPolicy.isUsername("not a name"))
    }
}
