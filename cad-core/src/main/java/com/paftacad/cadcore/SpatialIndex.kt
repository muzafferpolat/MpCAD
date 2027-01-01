package com.paftacad.cadcore

/**
 * Spatial index interface enabling viewport culling on massive structural drawings.
 */
interface SpatialIndex {
  val totalEntities: Int
  val bounds: RectD
  val stats: QuadtreeStats
  fun query(viewport: RectD, into: MutableList<CadEntity> = mutableListOf()): List<CadEntity>
}

data class QuadtreeStats(
  val nodeCount: Int,
  val maxDepthReached: Int,
  val rootOverflowCount: Int,
)

/**
 * Iterative Quadtree designed for 20-meter structural CAD strips with wide aspect ratios
 * and mixed entity sizes (tiny stirrups alongside 20m continuous beams).
 */
class Quadtree(
  override val bounds: RectD,
  entities: List<CadEntity>,
  private val bucketCapacity: Int = 48,
  private val maxDepth: Int = 9,
) : SpatialIndex {

  private class Node(
    val bounds: RectD,
    val depth: Int,
  ) {
    val midX: Double = bounds.centerX
    val midY: Double = bounds.centerY
    var entities: ArrayList<CadEntity>? = null
    var children: Array<Node>? = null // 0: NW, 1: NE, 2: SW, 3: SE

    fun subdivide() {
      val nextDepth = depth + 1
      children = arrayOf(
        Node(RectD(bounds.minX, midY, midX, bounds.maxY), nextDepth),
        Node(RectD(midX, midY, bounds.maxX, bounds.maxY), nextDepth),
        Node(RectD(bounds.minX, bounds.minY, midX, midY), nextDepth),
        Node(RectD(midX, bounds.minY, bounds.maxX, midY), nextDepth),
      )
    }

    fun childIndexFor(rect: RectD): Int {
      val fitsWest = rect.maxX <= midX
      val fitsEast = rect.minX >= midX
      val fitsSouth = rect.maxY <= midY
      val fitsNorth = rect.minY >= midY
      return when {
        fitsWest && fitsNorth -> 0
        fitsEast && fitsNorth -> 1
        fitsWest && fitsSouth -> 2
        fitsEast && fitsSouth -> 3
        else -> -1
      }
    }
  }

  private val root: Node
  override val totalEntities: Int = entities.size
  override val stats: QuadtreeStats

  init {
    val safeBounds = if (bounds.isEmpty || bounds.width == 0.0 || bounds.height == 0.0) {
      RectD(
        minX = if (bounds.isEmpty) -1000.0 else bounds.minX - 10.0,
        minY = if (bounds.isEmpty) -1000.0 else bounds.minY - 10.0,
        maxX = if (bounds.isEmpty) 1000.0 else bounds.maxX + 10.0,
        maxY = if (bounds.isEmpty) 1000.0 else bounds.maxY + 10.0,
      )
    } else {
      bounds.expand(bounds.maxSpan() * 0.005)
    }

    root = Node(safeBounds, 0)
    var nodeCount = 1
    var maxDepthReached = 0

    for (entity in entities) {
      var current = root
      while (true) {
        if (current.depth > maxDepthReached) {
          maxDepthReached = current.depth
        }
        val existingChildren = current.children
        if (existingChildren != null) {
          val idx = current.childIndexFor(entity.bounds)
          if (idx >= 0) {
            current = existingChildren[idx]
            continue
          }
          addToNode(current, entity)
          break
        }

        val list = addToNode(current, entity)
        if (list.size > bucketCapacity && current.depth < maxDepth) {
          current.subdivide()
          nodeCount += 4
          val kids = current.children!!
          val retained = ArrayList<CadEntity>(list.size / 2)
          for (item in list) {
            val idx = current.childIndexFor(item.bounds)
            if (idx >= 0) {
              addToNode(kids[idx], item)
            } else {
              retained.add(item)
            }
          }
          current.entities = if (retained.isEmpty()) null else retained
        }
        break
      }
    }

    stats = QuadtreeStats(
      nodeCount = nodeCount,
      maxDepthReached = maxDepthReached,
      rootOverflowCount = root.entities?.size ?: 0,
    )
  }

  private fun addToNode(node: Node, entity: CadEntity): ArrayList<CadEntity> {
    var list = node.entities
    if (list == null) {
      list = ArrayList(bucketCapacity)
      node.entities = list
    }
    list.add(entity)
    return list
  }

  override fun query(viewport: RectD, into: MutableList<CadEntity>): List<CadEntity> {
    into.clear()
    val stack = ArrayList<Node>(64)
    stack.add(root)
    while (stack.isNotEmpty()) {
      val node = stack.removeAt(stack.size - 1)
      if (!node.bounds.intersects(viewport)) continue

      val nodeEntities = node.entities
      if (nodeEntities != null) {
        for (i in nodeEntities.indices) {
          val e = nodeEntities[i]
          if (e.bounds.intersects(viewport)) {
            into.add(e)
          }
        }
      }

      val kids = node.children
      if (kids != null) {
        for (k in kids) {
          if (k.bounds.intersects(viewport)) {
            stack.add(k)
          }
        }
      }
    }
    return into
  }
}
