package com.openlotus.app.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.Collections

class SequencePlayerTest {

    private fun rgb(frame: ByteArray): Triple<Int, Int, Int> =
        Triple(frame[4].toInt() and 0xFF, frame[5].toInt() and 0xFF, frame[6].toInt() and 0xFF)

    private val red = SequenceStep(0xFF0000, 20)
    private val green = SequenceStep(0x00FF00, 20)
    private val blue = SequenceStep(0x0000FF, 20)

    @Test
    fun playsStepsInOrderThenWraps() = runBlocking {
        val sent = Collections.synchronizedList(mutableListOf<ByteArray>())
        val player = SequencePlayer { sent.add(it) }
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            player.start(scope, listOf(red, green, blue))
            withTimeout(2_000) {
                while (sent.size < 5) delay(5)
            }
            player.stop()
            assertEquals(Triple(255, 0, 0), rgb(sent[0]))
            assertEquals(Triple(0, 255, 0), rgb(sent[1]))
            assertEquals(Triple(0, 0, 255), rgb(sent[2]))
            assertEquals(Triple(255, 0, 0), rgb(sent[3]))
            assertEquals(Triple(0, 255, 0), rgb(sent[4]))
        } finally {
            player.stop()
        }
    }

    @Test
    fun startCanResumeFromAnIndex() = runBlocking {
        val sent = Collections.synchronizedList(mutableListOf<ByteArray>())
        val player = SequencePlayer { sent.add(it) }
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            player.start(scope, listOf(red, green, blue), startIndex = 2)
            withTimeout(2_000) {
                while (sent.size < 3) delay(5)
            }
            player.stop()
            assertEquals(Triple(0, 0, 255), rgb(sent[0]))
            assertEquals(Triple(255, 0, 0), rgb(sent[1]))
            assertEquals(Triple(0, 255, 0), rgb(sent[2]))
        } finally {
            player.stop()
        }
    }

    @Test
    fun startWithNoStepsDoesNothing() {
        val player = SequencePlayer { }
        player.start(CoroutineScope(Dispatchers.Default), emptyList())
        assertFalse(player.playing)
        assertEquals(-1, player.currentIndex)
    }

    @Test
    fun stopResetsState() = runBlocking {
        val sent = Collections.synchronizedList(mutableListOf<ByteArray>())
        val player = SequencePlayer { sent.add(it) }
        val scope = CoroutineScope(Dispatchers.Default)
        player.start(scope, listOf(red))
        withTimeout(1_000) {
            while (sent.isEmpty()) delay(5)
        }
        player.stop()
        assertFalse(player.playing)
        assertEquals(-1, player.currentIndex)
    }

    @Test
    fun fadeSendsInBetweenColors() = runBlocking {
        val sent = Collections.synchronizedList(mutableListOf<ByteArray>())
        val player = SequencePlayer { sent.add(it) }
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            player.start(scope, listOf(red, green), fadeMs = 200)
            withTimeout(2_000) {
                while (sent.toList().none { frame ->
                        val (r, g, _) = rgb(frame)
                        r in 1..254 && g in 1..254
                    }
                ) {
                    delay(5)
                }
            }
        } finally {
            player.stop()
        }
    }

    @Test
    fun toggleStopsWhenPlaying() = runBlocking {
        val sent = Collections.synchronizedList(mutableListOf<ByteArray>())
        val player = SequencePlayer { sent.add(it) }
        val scope = CoroutineScope(Dispatchers.Default)
        player.toggle(scope, listOf(red, green))
        withTimeout(1_000) {
            while (sent.isEmpty()) delay(5)
        }
        player.toggle(scope, listOf(red, green))
        assertFalse(player.playing)
    }
}
