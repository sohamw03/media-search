package com.sohamw03.mediasearch.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderTreeTest {

  @Test
  fun `roots sort by subtree total and children stay alphabetical`() {
    val tree =
      buildFolderTree(
        tiles =
          listOf(
            tile("primary:DCIM", "DCIM", "DCIM", images = 1),
            tile("primary:DCIM/Camera", "Camera", "DCIM/Camera", images = 10),
            tile("primary:Download", "Download", "Download", images = 4),
            tile("primary:Zoo", "Zoo", "Zoo", images = 2),
          ),
        enabledKeys = emptySet(),
      )

    assertEquals(listOf("DCIM", "Download", "Zoo"), tree.map { it.name })
    assertEquals(11, tree.first().belowCount)
    assertEquals(listOf("Camera"), tree.first().children.map { it.name })
  }

  @Test
  fun `deep media folders get synthetic containers and route counts upward`() {
    val tree =
      buildFolderTree(
        tiles =
          listOf(
            tile(
              key = "primary:Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images",
              name = "WhatsApp Images",
              relativePath = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images",
              images = 3,
            ),
          ),
        enabledKeys = emptySet(),
      )

    val android = tree.single()
    assertEquals("Android", android.name)
    assertEquals(3, android.belowCount)
    assertFalse(android.canToggle)
    assertEquals(0, android.hereCount)
    var node = android
    val names = mutableListOf<String>()
    while (node.children.isNotEmpty()) {
      node = node.children.single()
      names += node.name
    }
    assertEquals(
      listOf("media", "com.whatsapp", "WhatsApp", "Media", "WhatsApp Images"),
      names,
    )
    assertEquals(3, node.hereCount)
    assertTrue(node.canToggle)
  }

  @Test
  fun `enabled folders are counted for every branch above them`() {
    val tree =
      buildFolderTree(
        tiles =
          listOf(
            tile("primary:DCIM", "DCIM", "DCIM", images = 1),
            tile("primary:DCIM/Camera", "Camera", "DCIM/Camera", images = 2),
            tile("primary:Pictures/Screenshots", "Screenshots", "Pictures/Screenshots", images = 5),
          ),
        enabledKeys = setOf("primary:DCIM/Camera", "primary:Pictures/Screenshots"),
      )

    val dcim = tree.single { it.name == "DCIM" }
    val pictures = tree.single { it.name == "Pictures" }
    assertEquals(1, dcim.enabledBelow)
    assertEquals(1, dcim.children.single().enabledBelow)
    assertEquals(1, pictures.enabledBelow)
  }

  @Test
  fun `loose files stay a root row`() {
    val tree =
      buildFolderTree(
        tiles = listOf(tile("primary:", "Loose files", "", images = 2)),
        enabledKeys = setOf("primary:"),
      )

    assertEquals("Loose files", tree.single().name)
    assertEquals(2, tree.single().belowCount)
    assertEquals(1, tree.single().enabledBelow)
  }

  @Test
  fun `synthetic containers cannot be toggled and keep the collision path`() {
    val tree =
      buildFolderTree(
        tiles =
          listOf(
            tile(
              key = "primary:Backup/Phone",
              name = "Phone",
              relativePath = "Backup/Phone",
              images = 1,
              pathLine = "Backup/Phone",
            ),
          ),
        enabledKeys = emptySet(),
      )

    val backup = tree.single()
    assertNull(backup.tile)
    assertFalse(backup.canToggle)
    assertEquals("Backup/Phone", backup.children.single().pathLine)
    assertTrue(backup.children.single().canToggle)
  }

  @Test
  fun `branch selection covers every switchable folder below a container`() {
    val tree =
      buildFolderTree(
        tiles =
          listOf(
            tile(
              "primary:Android/media/com.example/Media",
              "Media",
              "Android/media/com.example/Media",
              images = 1,
            ),
            tile(
              "primary:Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images",
              "WhatsApp Images",
              "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images",
              images = 2,
            ),
            tile(
              "primary:Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent",
              "Sent",
              "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent",
              images = 3,
            ),
          ),
        enabledKeys = emptySet(),
      )

    val android = tree.single()
    val branch = switchableFolderKeysInBranch(android)
    assertEquals(3, branch.size)
    assertTrue("primary:Android/media/com.example/Media" in branch)
    assertTrue("primary:Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images" in branch)
    assertTrue("primary:Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent" in branch)
    // Synthetic containers are not switchable, so they never enter a selection.
    assertFalse("primary:Android" in branch)
    assertEquals(3, switchableFolderKeys(tree).size)
  }

  private fun tile(
    key: String,
    name: String,
    relativePath: String,
    images: Int = 0,
    pathLine: String? = null,
  ): FolderTile =
    FolderTile(
      key = key,
      volumeId = "primary",
      relativePath = relativePath,
      name = name,
      pathLine = pathLine,
      imageCount = images,
    )
}
