package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.domain.DocIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP4 §3 (JVM CONTROL): the pure document-id math behind the journal volume
 * class and the tree flow — volume prefix, folder of a file, and the
 * «tree contains the file» check (including the same-prefix-folder trap).
 */
class DocIdsTest {

    @Test
    fun volumeClassFromPrefixOnly() {
        assertEquals("primary", DocIds.volumeClass("primary:Music/x.mp3"))
        assertEquals("primary", DocIds.volumeClass("primary:x.mp3"))
        assertEquals("non-primary", DocIds.volumeClass("1234-5678:Music/x.mp3"))
        assertEquals("non-primary", DocIds.volumeClass("1234-5678:x.mp3"))
        // No colon at all: the whole id is not "primary" → non-primary.
        assertEquals("non-primary", DocIds.volumeClass("whatever"))
    }

    @Test
    fun folderDropsLastPathSegment() {
        assertEquals("primary:Music", DocIds.folderDocId("primary:Music/x.mp3"))
        assertEquals("primary:Music/a/b", DocIds.folderDocId("primary:Music/a/b/x.mp3"))
        assertEquals("1234-5678:Music", DocIds.folderDocId("1234-5678:Music/x.mp3"))
        // A file at the volume root: the folder is the volume root id.
        assertEquals("primary:", DocIds.folderDocId("primary:x.mp3"))
        assertEquals("1234-5678:", DocIds.folderDocId("1234-5678:x.mp3"))
    }

    @Test
    fun containsRespectsTreeBoundaries() {
        // Root tree covers the whole volume.
        assertTrue(DocIds.contains("primary:Music/x.mp3", "primary:"))
        assertTrue(DocIds.contains("1234-5678:Music/x.mp3", "1234-5678:"))
        // Exact tree id and nested folders.
        assertTrue(DocIds.contains("primary:Music", "primary:Music"))
        assertTrue(DocIds.contains("primary:Music/a/b/x.mp3", "primary:Music"))
        assertTrue(DocIds.contains("primary:Music:sub/x.mp3", "primary:Music"))
        // A different folder sharing the prefix must NOT match.
        assertFalse(DocIds.contains("primary:Music2/x.mp3", "primary:Music"))
        assertFalse(DocIds.contains("primary:Musician/x.mp3", "primary:Music"))
        // Other volumes never match.
        assertFalse(DocIds.contains("1234-5678:Music/x.mp3", "primary:"))
        assertFalse(DocIds.contains("primary:Music/x.mp3", "1234-5678:"))
    }
}