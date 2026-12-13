package com.gastos.feature.settings

import android.app.Activity
import android.content.Context
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayStoreListingTest {

    private val pkg = PlayStoreListing.PRODUCTION_PACKAGE

    @Test
    fun `activity context does not need a new task`() {
        assertFalse(PlayStoreListing.needsNewTask(mockk<Activity>()))
    }

    @Test
    fun `non activity context needs a new task`() {
        assertTrue(PlayStoreListing.needsNewTask(mockk<Context>()))
    }

    @Test
    fun `security exception falls back to the web listing`() {
        val attempts = mutableListOf<Pair<String, Boolean>>()

        val opened = PlayStoreListing.openWith(packageName = pkg, addNewTask = true) { url, newTask ->
            attempts += url to newTask
            if (url.startsWith("market://")) throw SecurityException("market blocked")
        }

        assertTrue(opened)
        assertEquals(2, attempts.size)
        assertEquals("market://details?id=$pkg", attempts[0].first)
        assertEquals("https://play.google.com/store/apps/details?id=$pkg", attempts[1].first)
        assertTrue(attempts.all { it.second })
    }

    @Test
    fun `no handler returns false after trying both urls`() {
        val attempts = mutableListOf<String>()

        val opened = PlayStoreListing.openWith(packageName = pkg, addNewTask = false) { url, _ ->
            attempts += url
            throw IllegalStateException("no handler")
        }

        assertFalse(opened)
        assertEquals(2, attempts.size)
    }

    @Test
    fun `market success does not open the web fallback`() {
        val attempts = mutableListOf<String>()

        val opened = PlayStoreListing.openWith(packageName = pkg, addNewTask = false) { url, _ ->
            attempts += url
        }

        assertTrue(opened)
        assertEquals(listOf("market://details?id=$pkg"), attempts)
    }
}
