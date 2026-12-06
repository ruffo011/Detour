package dev.detour.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun yourStoryOpensYourStoryWhenThereIsOne() {
        val json = """{"ok":true,"items":[
            {"name":"Your story","img":"","owner":"peteruffolo","story":true,"watched":true},
            {"name":"jon_ruffolo","img":"","owner":"jon_ruffolo","story":true,"watched":false}]}"""
        val (own, friend) = StoryItem.parse(json)!!
        assertEquals("https://www.instagram.com/stories/peteruffolo/", own.openUrl)
        assertTrue(own.watched)
        assertEquals("https://www.instagram.com/stories/jon_ruffolo/", friend.openUrl)
        assertFalse(friend.watched)
    }

    @Test
    fun yourStoryOpensTheCameraWhenNothingIsPosted() {
        val json = """{"ok":true,"items":[{"name":"Your story","img":"","owner":"","story":false}]}"""
        val own = StoryItem.parse(json)!!.single()
        assertFalse(own.hasStory)
        assertEquals("https://www.instagram.com/create/story/", own.openUrl)
    }

    @Test
    fun aBadOwnerNameIsIgnored() {
        // Only a plain username ever goes into an address.
        val json = """{"ok":true,"items":[{"name":"Your story","img":"","owner":"../explore","story":true}]}"""
        assertEquals("https://www.instagram.com/create/story/", StoryItem.parse(json)!!.single().openUrl)
    }

    @Test
    fun notFoundOrBrokenMeansNothing() {
        assertNull(StoryItem.parse("""{"ok":false}"""))
        assertNull(StoryItem.parse("""{"ok":true,"items":[]}"""))
        assertNull(StoryItem.parse("not json"))
    }
}
