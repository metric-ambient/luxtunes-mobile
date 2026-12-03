package io.github.metricambient.luxtunes.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Playlist folders going back to LuxTunes in changes.json (made-up names only). */
class FoldersTest {
    @Test
    fun foldersAndMovedPlaylistsGoToLuxTunes() {
        val made = PlaylistEdit("00000000000000C1", "create", "Road Trip", folder = "0A0B0C0D0E0F1011", moved = true)
        val renamed = PlaylistEdit("00000000000000C2", "update", "Harbor Lights", folder = "0A0B0C0D0E0F1011", moved = false)
        val toTop = PlaylistEdit("00000000000000C3", "update", "Lantern Valley", folder = null, moved = true)
        val text = ChangesJson.build(
            emptyList(), "ABCDEF0123456789",
            listOf(made, renamed, toTop).map { ChangesJson.playlistEntry(it, folders = true) },
            folders = listOf(
                ChangesJson.folderEntry(FolderEdit("0A0B0C0D0E0F1011", "create", "Road", null)),
                ChangesJson.folderEntry(FolderEdit("1B2C3D4E5F607182", "update", "Moods", "0A0B0C0D0E0F1011")),
                ChangesJson.folderEntry(FolderEdit("2C3D4E5F60718293", "delete")),
            ),
        )
        val json = JSONObject(text)
        val folders = json.getJSONArray("folders")
        assertEquals(3, folders.length())
        assertEquals("Road", folders.getJSONObject(0).getString("name"))
        assertTrue(folders.getJSONObject(0).isNull("parent"))
        assertEquals("0A0B0C0D0E0F1011", folders.getJSONObject(1).getString("parent"))
        assertEquals("delete", folders.getJSONObject(2).getString("action"))
        assertFalse(folders.getJSONObject(2).has("name"))

        val playlists = json.getJSONArray("playlists")
        assertEquals("0A0B0C0D0E0F1011", playlists.getJSONObject(0).getString("folder"))
        assertFalse(playlists.getJSONObject(1).has("folder"))      // it did not move
        assertTrue(playlists.getJSONObject(2).isNull("folder"))    // to the top level

        // Without folders (an older LuxTunes), no folder anywhere.
        assertFalse(ChangesJson.playlistEntry(made).contains("folder"))
        assertFalse(ChangesJson.build(emptyList(), null, emptyList()).contains("folders"))

        // A folder LuxTunes left in the file has not arrived yet.
        val left = Remainder.parse("""{"tracks": [], "folders": [{"id": "0a0b0c0d0e0f1011", "action": "create"}]}""")!!
        assertTrue("0A0B0C0D0E0F1011" in left.folders)
    }
}
