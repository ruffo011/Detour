package dev.detour.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryItemTest {
    @Test
    fun parsesTheStoriesBar() {
        val json = """{"ok":true,"items":[
            {"name":"Your story","img":"https://scontent.cdninstagram.com/a.jpg"},
            {"name":"jon_ruffolo","img":"https://scontent.cdninstagram.com/b.jpg"},
            {"name":"Ebennor","img":""}]}"""
        val items = StoryItem.parse(json)!!
        assertEquals(listOf("Your story", "jon_ruffolo", "ebennor"), items.map { it.name })
        assertTrue(items[0].isOwn)
    }

    @Test
    fun dropsAnythingThatIsntAUsername() {
        // Labels that aren't plain usernames (or Instagram's own section names) never become links.
        val json = """{"ok":true,"items":[{"name":"Live now!","img":""},{"name":"reels","img":""},{"name":"a.friend","img":""}]}"""
        assertEquals(listOf("a.friend"), StoryItem.parse(json)!!.map { it.name })
    }

    @Test
    fun notFoundOrBrokenMeansNothing() {
        assertNull(StoryItem.parse("""{"ok":false}"""))
        assertNull(StoryItem.parse("""{"ok":true,"items":[]}"""))
        assertNull(StoryItem.parse("not json"))
    }
}
