package io.github.legendaryredfox.foxhg.core.data.mapheader

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.event.Warp
import io.github.legendaryredfox.foxhg.core.data.matrix.GameMatrix
import io.github.legendaryredfox.foxhg.core.foxErr
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.patch.PatchStatus
import io.github.legendaryredfox.foxhg.core.patch.dspre.DsprePatches
import io.github.legendaryredfox.foxhg.core.project.RomProject

/**
 * Adds a map: a header after the last one, which starts as a copy of another map with files of its own. Copied are the events, the scripts,
 * the level scripts, the text, the matrix and the map files, so no edit of the new map changes the old one. The wild Pokemon file, the area
 * and the music are only numbers in the header and stay the same. Script flags stay the same too: an item taken in one is taken in both.
 *
 * The headers must be files for this ([DsprePatches.dynamicHeaders]); the patch is applied when it is not there yet. Two archives hold one
 * file per header, Headbutt trees and Rock Smash items, and get one more.
 */
object NewMap {
    /** A warp to header 0xFFF means the door last used, so that is where the numbers for maps end. */
    const val MAX_HEADERS = Warp.NO_HEADER

    /** Whether [header] can be copied. A map whose matrix names the header of each cell, the overworld, is only a part of it. */
    fun canCopy(project: RomProject, header: Int): Boolean =
        (MapHeaderTable.load(project) as? FoxResult.Ok)?.value?.getOrNull(header)?.let { matrixOf(project, it) is FoxResult.Ok } ?: false

    /** Adds a copy of map header [source] and returns its number. */
    fun add(project: RomProject, source: Int): FoxResult<Int> = project.atomically {
        val headers = when (val h = MapHeaderTable.load(project)) { is FoxResult.Ok -> h.value; is FoxResult.Err -> return@atomically h }
        val old = headers.getOrNull(source) ?: return@atomically foxErr(FoxErrorCode.MAP_NONE_TO_COPY, source, headers.lastIndex)
        if (headers.size >= MAX_HEADERS) return@atomically foxErr(FoxErrorCode.MAP_HEADERS_FULL, MAX_HEADERS)
        val matrix = when (val m = matrixOf(project, old)) { is FoxResult.Ok -> m.value; is FoxResult.Err -> return@atomically m }
        val patch = DsprePatches.dynamicHeaders
        if (patch.status(project) != PatchStatus.Applied) (patch.apply(project) as? FoxResult.Err)?.let { return@atomically it }

        val layout = project.layout
        val files = Files(project)
        val cells = matrix.maps.toSet() - GameMatrix.EMPTY
        val maps = cells.associateWith { files.copy(layout.maps, it) ?: return@atomically files.failure }
        val room = GameMatrix(matrix.width, matrix.height, matrix.nameBytes, null, matrix.altitudes, IntArray(matrix.maps.size) { maps[matrix.maps[it]] ?: GameMatrix.EMPTY }, matrix.trailing)
        val new = old.copy(
            matrix = files.add(layout.matrices, room.toBytes()) ?: return@atomically files.failure,
            eventFile = files.copy(layout.events, old.eventFile) ?: return@atomically files.failure,
            script = files.copy(layout.scripts, old.script) ?: return@atomically files.failure,
            levelScript = files.copy(layout.scripts, old.levelScript) ?: return@atomically files.failure,
            textArchive = files.copy(layout.messages, old.textArchive) ?: return@atomically files.failure,
        )
        for (path in listOf(layout.headbutt, layout.rockSmash)) files.put(path, headers.size, source) ?: return@atomically files.failure
        when (val saved = files.save()) { is FoxResult.Ok -> {}; is FoxResult.Err -> return@atomically saved }
        when (val saved = MapHeaderTable.write(project, headers + new)) { is FoxResult.Ok -> FoxResult.Ok(headers.size); is FoxResult.Err -> saved }
    }

    private fun matrixOf(project: RomProject, header: MapHeader): FoxResult<GameMatrix> {
        val path = project.layout.matrices
        val file = project.read(path)?.let { (Narc.parse(it) as? FoxResult.Ok)?.value }?.files?.getOrNull(header.matrix) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, "$path/${header.matrix}")
        return when (val m = GameMatrix.parse(file)) {
            is FoxResult.Ok -> if (m.value.hasHeaders) foxErr(FoxErrorCode.MAP_PART_OF_LARGER) else m
            is FoxResult.Err -> m
        }
    }

    /** The archives while files are added to them; each is read and written once. */
    private class Files(private val project: RomProject) {
        private class Open(val files: MutableList<ByteArray>, val nameTable: ByteArray)

        private val open = LinkedHashMap<String, Open>()
        var failure: FoxResult.Err = FoxResult.Err("")
            private set

        private fun of(path: String): Open? = open[path] ?: run {
            val narc = project.read(path)?.let { (Narc.parse(it) as? FoxResult.Ok)?.value }
            if (narc == null) failure = foxErr(FoxErrorCode.ROM_HAS_NO, path)
            narc?.let { Open(it.files.toMutableList(), it.nameTable) }?.also { open[path] = it }
        }

        /** Adds [bytes] at the end of archive [path]; its number, or null with [failure] set. */
        fun add(path: String, bytes: ByteArray): Int? = of(path)?.let { it.files += bytes; it.files.lastIndex }

        fun copy(path: String, index: Int): Int? {
            val file = (of(path) ?: return null).files.getOrNull(index)
            if (file == null) { failure = foxErr(FoxErrorCode.ROM_HAS_NO, "$path/$index"); return null }
            return add(path, file.copyOf())
        }

        /** Makes file [at] of an archive with one file per header a copy of file [source]; files missing before it say there is nothing. */
        fun put(path: String, at: Int, source: Int): Unit? {
            val files = (of(path) ?: return null).files
            val file = files.getOrNull(source)?.copyOf() ?: ByteArray(4)
            while (files.size <= at) files += ByteArray(4)
            files[at] = file
            return Unit
        }

        fun save(): FoxResult<Unit> {
            for ((path, archive) in open) (project.write(path, Narc(archive.files, archive.nameTable).toBytes()) as? FoxResult.Err)?.let { return it }
            return FoxResult.Ok(Unit)
        }
    }
}
