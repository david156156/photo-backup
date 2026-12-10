package com.photobackup.app

import com.photobackup.app.telegram.ChannelLinks
import com.photobackup.app.telegram.ChannelQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChannelLinksTest {

    @Test
    fun inviteLinks() {
        val expected = ChannelQuery.InviteLink("https://t.me/+AbC_12-x")
        assertEquals(expected, ChannelLinks.parse("https://t.me/+AbC_12-x"))
        assertEquals(expected, ChannelLinks.parse(" t.me/+AbC_12-x/ "))
        assertEquals(expected, ChannelLinks.parse("https://t.me/joinchat/AbC_12-x"))
        assertEquals(expected, ChannelLinks.parse("https://telegram.me/+AbC_12-x"))
        assertEquals(expected, ChannelLinks.parse("tg://join?invite=AbC_12-x"))
    }

    @Test
    fun usernames() {
        assertEquals(ChannelQuery.Username("my_channel"), ChannelLinks.parse("@my_channel"))
        assertEquals(ChannelQuery.Username("my_channel"), ChannelLinks.parse("https://t.me/my_channel"))
    }

    @Test
    fun titles() {
        assertEquals(ChannelQuery.Title("גיבוי תמונות"), ChannelLinks.parse("  גיבוי תמונות "))
        assertEquals(ChannelQuery.Title("@ab"), ChannelLinks.parse("@ab"))
        assertNull(ChannelLinks.parse("   "))
    }
}
