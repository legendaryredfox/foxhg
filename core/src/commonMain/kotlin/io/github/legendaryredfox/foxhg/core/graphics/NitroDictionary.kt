package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.putAscii
import io.github.legendaryredfox.foxhg.core.putU16
import io.github.legendaryredfox.foxhg.core.u16
import io.github.legendaryredfox.foxhg.core.u8

/**
 * The name lists of the Nitro 3D files: an 8 byte head, a tree, the entry size, the entries and their names of 16 bytes. The game walks the
 * tree to find a name in a long list, so a list that is written needs the right one: a Patricia tree over the bits of the names (the name read as
 * one little-endian number), its nodes numbered from the root down, left before right.
 */
internal object NitroDictionary {
    private const val HEAD = 8
    private const val NAME = 16

    /** The names of the dictionary at [at] and where the entry of each starts. */
    fun read(b: ByteArray, at: Int): List<Pair<String, Int>> {
        val count = b.u8(at + 1)
        val unitAt = at + b.u16(at + 6)
        val unit = b.u16(unitAt)
        val names = unitAt + 4 + count * unit
        return (0 until count).map { i -> b.decodeToString(names + i * NAME, names + (i + 1) * NAME).substringBefore('\u0000') to unitAt + 4 + i * unit }
    }

    /** A dictionary of [names] with entries of [unit] bytes, which [entry] fills in: the number of the entry, the bytes and where to write. */
    fun write(names: List<String>, unit: Int, entry: (index: Int, out: ByteArray, at: Int) -> Unit): ByteArray {
        val entries = HEAD + 4 * (names.size + 1)
        val out = ByteArray(entries + 4 + names.size * (unit + NAME))
        out[1] = names.size.toByte()
        out.putU16(2, out.size)
        out.putU16(4, HEAD)
        out.putU16(6, entries)
        tree(names).copyInto(out, HEAD)
        out.putU16(entries, unit)
        out.putU16(entries + 2, 4 + names.size * unit)
        names.forEachIndexed { i, name ->
            entry(i, out, entries + 4 + i * unit)
            out.putAscii(entries + 4 + names.size * unit + i * NAME, name)
        }
        return out
    }

    /** A node of the tree: the bit it looks at, the entry it stands for, and where to go for a 0 and a 1. A link up (to a node with the same or a higher bit) ends the walk. */
    private class Node(val bit: Int, val entry: Int, val name: String) {
        var left: Node = this
        var right: Node = this
        var number = 0
    }

    private fun bit(name: String, bit: Int): Boolean = bit / 8 < name.length && name[bit / 8].code shr bit % 8 and 1 != 0

    private fun next(node: Node, name: String): Node = if (bit(name, node.bit)) node.right else node.left

    private fun tree(names: List<String>): ByteArray {
        val root = Node(127, 0, "")
        names.forEachIndexed { i, name -> insert(root, name, i) }
        val nodes = ArrayList<Node>()
        fun number(node: Node) {
            node.number = nodes.size
            nodes += node
            if (node.left.bit < node.bit) number(node.left)
            if (node !== root && node.right.bit < node.bit) number(node.right)
        }
        number(root)
        return ByteArray(nodes.size * 4) { i -> nodes[i / 4].let { listOf(it.bit, it.left.number, it.right.number, it.entry)[i % 4] }.toByte() }
    }

    private fun insert(root: Node, name: String, entry: Int) {
        var before = root
        var at = root.left
        while (before.bit > at.bit) { before = at; at = next(at, name) }
        // The highest bit in which the name differs from the one its walk ends at decides where the node goes.
        val differs = (126 downTo 0).firstOrNull { bit(name, it) != bit(at.name, it) } ?: return
        before = root
        at = root.left
        while (before.bit > at.bit && at.bit > differs) { before = at; at = next(at, name) }
        val node = Node(differs, entry, name)
        if (bit(name, differs)) node.left = at else node.right = at
        if (before !== root && bit(name, before.bit)) before.right = node else before.left = node
    }
}
