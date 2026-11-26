package com.sohamw03.mediasearch.sources

/**
 * One row of the sources tree.
 *
 * [tile] is null for a container the device actually has but that produced no tile of its own (a
 * parent of a MediaStore folder, for example). Containers can be expanded but cannot be toggled:
 * selection stays exact-folder, so there is nothing to switch on.
 */
internal data class FolderTreeNode(
  val key: String,
  val name: String,
  val volumeId: String,
  val relativePath: String,
  val depth: Int,
  val hereCount: Int,
  val belowCount: Int,
  val enabledBelow: Int,
  val pathLine: String?,
  val tile: FolderTile?,
  val children: List<FolderTreeNode>,
) {
  val canToggle: Boolean
    get() = tile != null

  val hasChildren: Boolean
    get() = children.isNotEmpty()
}

/**
 * Builds the expandable tree from the flat tile list.
 *
 * Missing ancestors are synthesized so a deep MediaStore folder is reachable even when its parents
 * have no direct files. Root folders sort by their subtree total (largest first); everything below
 * the root keeps the alphabetical order of the tile list, so a position does not move while the
 * user works through a branch.
 */
internal fun buildFolderTree(
  tiles: List<FolderTile>,
  enabledKeys: Set<String>,
): List<FolderTreeNode> {
  if (tiles.isEmpty()) return emptyList()
  val drafts = HashMap<String, Draft>()
  for (tile in tiles) {
    drafts[tile.key] = Draft(tile.key, tile.volumeId, tile.relativePath, tile.name, tile.pathLine, tile)
  }
  // A media folder MediaStore knows about can sit below parents that produced no tile of their own.
  for (tile in tiles) {
    var parentPath = tile.relativePath.substringBeforeLast('/', missingDelimiterValue = "")
    while (parentPath.isNotEmpty()) {
      val key = folderKey(tile.volumeId, parentPath)
      if (drafts.containsKey(key)) break
      drafts[key] =
        Draft(
          key = key,
          volumeId = tile.volumeId,
          relativePath = parentPath,
          name = parentPath.substringAfterLast('/'),
          pathLine = null,
          tile = null,
        )
      parentPath = parentPath.substringBeforeLast('/', missingDelimiterValue = "")
    }
  }
  val childrenByParent = HashMap<String, MutableList<Draft>>()
  val roots = mutableListOf<Draft>()
  for (draft in drafts.values) {
    if (!draft.relativePath.contains('/')) {
      roots += draft
      continue
    }
    val parentPath = draft.relativePath.substringBeforeLast('/', missingDelimiterValue = "")
    childrenByParent.getOrPut(folderKey(draft.volumeId, parentPath)) { mutableListOf() } += draft
  }
  fun node(draft: Draft, depth: Int): FolderTreeNode {
    val children =
      childrenByParent[draft.key]
        .orEmpty()
        .sortedWith(compareBy({ it.name.lowercase() }, { it.relativePath }))
        .map { child -> node(child, depth + 1) }
    val here =
      draft.tile?.let {
        it.imageCount + it.videoCount + it.audioCount + it.documentCount
      } ?: 0
    return FolderTreeNode(
      key = draft.key,
      name = draft.name,
      volumeId = draft.volumeId,
      relativePath = draft.relativePath,
      depth = depth,
      hereCount = here,
      belowCount = here + children.sumOf { it.belowCount },
      enabledBelow =
        (if (draft.key in enabledKeys && draft.tile != null) 1 else 0) +
          children.sumOf { it.enabledBelow },
      pathLine = draft.pathLine,
      tile = draft.tile,
      children = children,
    )
  }
  return roots
    .map { draft -> node(draft, 0) }
    .sortedWith(compareByDescending<FolderTreeNode> { it.belowCount }.thenBy { it.name.lowercase() })
}

private data class Draft(
  val key: String,
  val volumeId: String,
  val relativePath: String,
  val name: String,
  val pathLine: String?,
  val tile: FolderTile?,
)

/** Keys of every folder in the tree that can carry a switch. */
internal fun switchableFolderKeys(roots: List<FolderTreeNode>): List<String> {
  val keys = mutableListOf<String>()
  fun visit(node: FolderTreeNode) {
    if (node.canToggle) keys += node.key
    node.children.forEach(::visit)
  }
  roots.forEach(::visit)
  return keys
}

/** Keys of every switchable folder at or below [node], for branch selection. */
internal fun switchableFolderKeysInBranch(node: FolderTreeNode): List<String> {
  val keys = mutableListOf<String>()
  fun visit(current: FolderTreeNode) {
    if (current.canToggle) keys += current.key
    current.children.forEach(::visit)
  }
  visit(node)
  return keys
}
