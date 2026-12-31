package io.github.legendaryredfox.foxhg.core.project

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.foxErr
import io.github.legendaryredfox.foxhg.core.game.GameLayout
import io.github.legendaryredfox.foxhg.core.game.GameLayouts
import io.github.legendaryredfox.foxhg.core.game.HgssEnglishLayout
import io.github.legendaryredfox.foxhg.core.arm9.Arm9
import io.github.legendaryredfox.foxhg.core.compression.Blz
import io.github.legendaryredfox.foxhg.core.game.GameNames
import io.github.legendaryredfox.foxhg.core.game.GameText
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.nds.Banner
import io.github.legendaryredfox.foxhg.core.nds.NdsBuilder
import io.github.legendaryredfox.foxhg.core.nds.NdsRom
import io.github.legendaryredfox.foxhg.core.nds.RomEdits
import io.github.legendaryredfox.foxhg.core.nds.RomSink
import io.github.legendaryredfox.foxhg.core.nds.RomSource
import kotlin.time.TimeSource

/** A piece of the ROM an edit can change; what an undo step reports it touched. */
sealed interface EditTarget {
    val label: String

    data class File(val path: String) : EditTarget {
        override val label: String get() = path
    }

    data object Arm9 : EditTarget {
        override val label: String get() = "ARM9"
    }

    data class Overlay(val id: Int) : EditTarget {
        override val label: String get() = "overlay $id"
    }

    data object Banner : EditTarget {
        override val label: String get() = "banner"
    }
}

/**
 * An opened ROM plus the files the user has changed. The ROM is never modified: edits live in [edits] (keyed by
 * file path) and are applied by [build]. Editors read through [read], so they see their own unsaved changes.
 *
 * Every change is journaled, so [undo] and [redo] step back and forth through them. Successive writes to the same
 * target within [COALESCE_MILLIS] (typing in a field) count as one step. The journal holds what changed, not the files, and
 * drops its oldest steps beyond [MAX_STEPS] or [maxHistoryBytes].
 */
class RomProject(
    val rom: NdsRom,
    private val source: RomSource,
    initialEdits: Map<String, ByteArray> = emptyMap(),
    initialArm9: ByteArray? = null,
    initialOverlays: Map<Int, ByteArray> = emptyMap(),
    initialBanner: ByteArray? = null,
) {
    /** Where this ROM's game and language keep their data. A ROM with no layout opens read-only and has no editors, so it gets the English HGSS one only to have something. */
    val layout: GameLayout = GameLayouts.of(rom.header.profile) ?: HgssEnglishLayout

    private val edits = LinkedHashMap<String, ByteArray>(initialEdits)
    private var arm9Edit: ByteArray? = initialArm9
    private val overlayEdits = LinkedHashMap<Int, ByteArray>(initialOverlays)
    private var bannerEdit: ByteArray? = initialBanner
    private val originalOverlays = HashMap<Int, FoxResult<ByteArray>>()
    private val originalArm9: FoxResult<ByteArray> by lazy { Arm9.decompressed(rom) }

    private class Step(val changes: List<UndoChange>, val at: Long) {
        val size: Long = changes.sumOf { it.size }
    }

    private val undoSteps = ArrayList<Step>()
    private val redoSteps = ArrayList<Step>()

    /** The newest step while more writes can still join it, and what its target held before it. */
    private var openStep: Step? = null
    private var openStepBefore = ByteArray(0)

    /** What the [atomically] that is running has written so far: it becomes one step at its end. */
    private var group: LinkedHashSet<EditTarget>? = null

    /** The most data the journal holds. The newest step stays whatever its size, so the last edit can always be undone. */
    internal var maxHistoryBytes: Long = MAX_HISTORY_BYTES
    private val clockOrigin = TimeSource.Monotonic.markNow()

    /** Milliseconds for the journal's coalescing; tests replace it with a manual clock. */
    var clock: () -> Long = { clockOrigin.elapsedNow().inWholeMilliseconds }

    /** Counts every change of the journal, so a saver can tell whether the history on disk is behind. */
    var historyVersion: Int = 0
        private set
    private var historySavedVersion = 0

    /** True when the journal changed since it was last marked saved. */
    val historyDirty: Boolean get() = historyVersion != historySavedVersion

    fun markHistorySaved() { historySavedVersion = historyVersion }

    /** The journal as data for `history.bin`, at most [maxBytes] of it. */
    @kotlin.jvm.Synchronized
    fun historySnapshot(maxBytes: Long = MAX_HISTORY_BYTES): UndoSnapshot =
        UndoSnapshot(undoSteps.map { it.changes }, redoSteps.map { it.changes }, emptyList()).trimmed(maxBytes).let { kept ->
            val targets = (kept.undo + kept.redo).flatten().mapTo(LinkedHashSet()) { it.target }
            UndoSnapshot(kept.undo, kept.redo, targets.map { undoState(it) })
        }

    /**
     * Puts a saved journal back after the project was loaded. It is only taken when every file it touches holds what it did
     * when the journal was saved, in the project and in the ROM; otherwise the project was changed outside foxhg (or points
     * at another ROM) and the history is dropped. Returns whether it was taken.
     */
    @kotlin.jvm.Synchronized
    fun restoreHistory(snapshot: UndoSnapshot): Boolean {
        if (snapshot.undo.isEmpty() && snapshot.redo.isEmpty()) return false
        if (snapshot.states.any { undoState(it.target) != it }) return false
        val known = snapshot.states.mapTo(HashSet()) { it.target }
        if ((snapshot.undo + snapshot.redo).any { step -> step.any { it.target !in known } }) return false
        undoSteps.clear(); redoSteps.clear()
        // Restored steps are old: a new edit must not merge into them.
        openStep = null
        snapshot.undo.mapTo(undoSteps) { Step(it, 0) }
        snapshot.redo.mapTo(redoSteps) { Step(it, 0) }
        historySavedVersion = historyVersion
        return true
    }

    private fun undoState(target: EditTarget): UndoState {
        val edit = stateOf(target)
        val original = Crc32.compute(originalOf(target))
        return UndoState(target, edit != null, if (edit == null) original else Crc32.compute(edit), original)
    }

    val canUndo: Boolean get() = undoSteps.isNotEmpty()
    val canRedo: Boolean get() = redoSteps.isNotEmpty()

    /** What the next [undo] would change, or empty. */
    val undoTargets: List<EditTarget> get() = undoSteps.lastOrNull()?.changes?.map { it.target } ?: emptyList()

    /** What the next [redo] would change, or empty. */
    val redoTargets: List<EditTarget> get() = redoSteps.lastOrNull()?.changes?.map { it.target } ?: emptyList()

    /** Reverts the latest step; returns what it touched, or null when there is nothing to undo. */
    @kotlin.jvm.Synchronized
    fun undo(): List<EditTarget>? {
        val step = undoSteps.removeLastOrNull() ?: return null
        historyVersion++
        step.changes.asReversed().forEach { setRaw(it.target, if (it.editedBefore) it.delta.backward(contentOf(it.target)) else null) }
        redoSteps += step
        return step.changes.map { it.target }
    }

    /** Re-applies the step the last [undo] reverted; returns what it touched, or null when there is nothing to redo. */
    @kotlin.jvm.Synchronized
    fun redo(): List<EditTarget>? {
        val step = redoSteps.removeLastOrNull() ?: return null
        historyVersion++
        step.changes.forEach { setRaw(it.target, if (it.editedAfter) it.delta.forward(contentOf(it.target)) else null) }
        undoSteps += step
        return step.changes.map { it.target }
    }

    /**
     * Runs [block], a save that writes more than one file. When it returns an error, every write it made is taken back (files,
     * ARM9, overlays and the undo journal), also when it throws, so a save that fails half way leaves the project as it was. When it succeeds, all its
     * writes are one undo step.
     */
    @kotlin.jvm.Synchronized
    fun <T> atomically(block: () -> FoxResult<T>): FoxResult<T> {
        val savedEdits = LinkedHashMap(edits)
        val savedArm9 = arm9Edit
        val savedOverlays = LinkedHashMap(overlayEdits)
        val savedBanner = bannerEdit
        val savedUndo = undoSteps.toList()
        val savedRedo = redoSteps.toList()
        val savedVersion = historyVersion
        val outer = group
        val written = LinkedHashSet<EditTarget>()
        group = written
        fun takeBack() {
            edits.clear(); edits.putAll(savedEdits)
            arm9Edit = savedArm9
            overlayEdits.clear(); overlayEdits.putAll(savedOverlays)
            bannerEdit = savedBanner
            undoSteps.clear(); undoSteps.addAll(savedUndo)
            redoSteps.clear(); redoSteps.addAll(savedRedo)
            historyVersion = savedVersion
            namesLoaded = false
        }
        val result = try { block() } catch (e: Throwable) { takeBack(); throw e } finally { group = outer }
        if (result is FoxResult.Err) {
            takeBack()
        } else if (outer != null) {
            outer += written
        } else {
            fun before(target: EditTarget): ByteArray? = when (target) {
                is EditTarget.File -> savedEdits[target.path.trim('/')]
                EditTarget.Arm9 -> savedArm9
                is EditTarget.Overlay -> savedOverlays[target.id]
                EditTarget.Banner -> savedBanner
            }
            // One target is a write like any other, so typing in a field still joins into one step.
            if (written.size == 1) record(written.first(), before(written.first()))
            else written.mapNotNull { t -> changeOf(t, before(t) != null, before(t) ?: originalOf(t)) }.takeIf { it.isNotEmpty() }?.let {
                redoSteps.clear()
                openStep = null
                push(Step(it, clock()))
            }
        }
        return result
    }

    private fun stateOf(target: EditTarget): ByteArray? = when (target) {
        is EditTarget.File -> edits[target.path.trim('/')]
        EditTarget.Arm9 -> arm9Edit
        is EditTarget.Overlay -> overlayEdits[target.id]
        EditTarget.Banner -> bannerEdit
    }

    /** What the ROM itself holds for [target]; empty when it has no such thing. */
    private fun originalOf(target: EditTarget): ByteArray = when (target) {
        is EditTarget.File -> rom.read(target.path)
        EditTarget.Arm9 -> (originalArm9 as? FoxResult.Ok)?.value
        is EditTarget.Overlay -> (originalOverlay(target.id) as? FoxResult.Ok)?.value
        EditTarget.Banner -> (Banner.of(rom) as? FoxResult.Ok)?.value?.toBytes()
    } ?: ByteArray(0)

    private fun contentOf(target: EditTarget): ByteArray = stateOf(target) ?: originalOf(target)

    /** Sets [target] without journaling. */
    private fun setRaw(target: EditTarget, bytes: ByteArray?) {
        when (target) {
            is EditTarget.File -> {
                val key = target.path.trim('/')
                if (bytes == null) edits.remove(key) else edits[key] = bytes
                messagesChanged(key)
            }
            EditTarget.Arm9 -> arm9Edit = bytes
            is EditTarget.Overlay -> if (bytes == null) overlayEdits.remove(target.id) else overlayEdits[target.id] = bytes
            EditTarget.Banner -> bannerEdit = bytes
        }
    }

    private fun same(a: ByteArray?, b: ByteArray?): Boolean = if (a == null || b == null) a == null && b == null else a.contentEquals(b)

    /** The change of [target] from [before] to what it is now, or null when it did not change. */
    private fun changeOf(target: EditTarget, editedBefore: Boolean, before: ByteArray): UndoChange? {
        val editedAfter = stateOf(target) != null
        val delta = ByteDelta.between(before, contentOf(target))
        return if (delta.isEmpty && editedBefore == editedAfter) null else UndoChange(target, editedBefore, editedAfter, delta)
    }

    /** Journals the change of [target] from the edit [before] (null: it had none) to what it is now; nothing when it did not change. */
    private fun record(target: EditTarget, before: ByteArray?) {
        if (same(before, stateOf(target))) return
        historyVersion++
        group?.let { it += target; return }
        redoSteps.clear()
        val now = clock()
        val last = undoSteps.lastOrNull()
        val joined = last?.takeIf { it === openStep && it.changes.single().target == target && now - it.at <= COALESCE_MILLIS }
        if (joined != null) undoSteps.removeLast() else openStepBefore = before ?: originalOf(target)
        val change = changeOf(target, joined?.changes?.single()?.editedBefore ?: (before != null), openStepBefore)
        openStep = change?.let { Step(listOf(it), now) }
        openStep?.let { push(it) }
    }

    private fun push(step: Step) {
        undoSteps += step
        var bytes = undoSteps.sumOf { it.size }
        while (undoSteps.size > 1 && (undoSteps.size > MAX_STEPS || bytes > maxHistoryBytes)) bytes -= undoSteps.removeFirst().size
    }

    val editedPaths: Set<String> get() = edits.keys
    val isDirty: Boolean get() = edits.isNotEmpty() || arm9Edit != null || overlayEdits.isNotEmpty() || bannerEdit != null

    /** The ARM9 edit (decompressed image), or null when the ARM9 is as in the ROM. */
    val editedArm9: ByteArray? get() = arm9Edit?.copyOf()

    /** Whether builds store the ARM9 compressed. Default: as the ROM does, which keeps the ROM size. */
    var compressArm9: Boolean = (originalArm9 as? FoxResult.Ok)?.let { Blz.looksCompressed(rom.readArm9()) } ?: false

    /** The decompressed ARM9 including edits; code patches read and write this image. */
    @kotlin.jvm.Synchronized
    fun readArm9(): FoxResult<ByteArray> = arm9Edit?.let { FoxResult.Ok(it.copyOf()) } ?: when (val o = originalArm9) {
        is FoxResult.Ok -> FoxResult.Ok(o.value.copyOf())
        is FoxResult.Err -> o
    }

    /** Stores [plain] as the new decompressed ARM9; identical to the ROM's own means no edit. */
    @kotlin.jvm.Synchronized
    fun writeArm9(plain: ByteArray): FoxResult<Unit> {
        val original = (originalArm9 as? FoxResult.Err)?.let { return it } ?: (originalArm9 as FoxResult.Ok).value
        val before = arm9Edit
        arm9Edit = if (plain.contentEquals(original)) null else plain.copyOf()
        record(EditTarget.Arm9, before)
        return FoxResult.Ok(Unit)
    }

    /** Overlay ids (ARM9 overlay table) whose decompressed image the user changed. */
    val editedOverlays: Set<Int> get() = overlayEdits.keys

    @kotlin.jvm.Synchronized
    fun editedOverlayImages(): Map<Int, ByteArray> = overlayEdits.mapValues { it.value.copyOf() }

    private fun overlayEntry(id: Int) = rom.arm9Overlays.firstOrNull { it.id == id }

    private fun originalOverlay(id: Int): FoxResult<ByteArray> = originalOverlays.getOrPut(id) {
        val entry = overlayEntry(id) ?: return@getOrPut foxErr(FoxErrorCode.ROM_NO_OVERLAY, id)
        val stored = rom.readOverlay(entry) ?: return@getOrPut FoxResult.Err("Overlay $id has no file in the ROM")
        if (entry.isCompressed) Blz.decompress(stored) else FoxResult.Ok(stored)
    }

    /** The decompressed overlay [id] including edits. */
    @kotlin.jvm.Synchronized
    fun readOverlay(id: Int): FoxResult<ByteArray> = overlayEdits[id]?.let { FoxResult.Ok(it.copyOf()) } ?: when (val o = originalOverlay(id)) {
        is FoxResult.Ok -> FoxResult.Ok(o.value.copyOf())
        is FoxResult.Err -> o
    }

    /** Stores [plain] as the new decompressed overlay [id]. Its size must not change; identical to the ROM's means no edit. */
    @kotlin.jvm.Synchronized
    fun writeOverlay(id: Int, plain: ByteArray): FoxResult<Unit> {
        val original = when (val o = originalOverlay(id)) {
            is FoxResult.Ok -> o.value
            is FoxResult.Err -> return o
        }
        if (plain.size != original.size) return foxErr(FoxErrorCode.OVERLAY_SIZE, id, original.size, plain.size)
        val before = overlayEdits[id]
        if (plain.contentEquals(original)) overlayEdits.remove(id) else overlayEdits[id] = plain.copyOf()
        record(EditTarget.Overlay(id), before)
        return FoxResult.Ok(Unit)
    }

    /** Drops the edits of overlay [id]: it is the ROM's again. */
    @kotlin.jvm.Synchronized
    fun revertOverlay(id: Int) {
        val before = overlayEdits.remove(id) ?: return
        record(EditTarget.Overlay(id), before)
    }

    @kotlin.jvm.Synchronized
    fun revertArm9() {
        val before = arm9Edit
        arm9Edit = null
        record(EditTarget.Arm9, before)
    }

    /** The edited banner as stored, or null when it is as in the ROM. */
    val editedBanner: ByteArray? get() = bannerEdit?.copyOf()

    /** The icon and titles the DS menu shows, including edits. */
    @kotlin.jvm.Synchronized
    fun readBanner(): FoxResult<Banner> = bannerEdit?.let { Banner.parse(it) } ?: Banner.of(rom)

    /** Stores [banner]; identical to the ROM's own means no edit. */
    @kotlin.jvm.Synchronized
    fun writeBanner(banner: Banner): FoxResult<Unit> {
        val original = when (val o = Banner.of(rom)) {
            is FoxResult.Ok -> o.value.toBytes()
            is FoxResult.Err -> return o
        }
        val bytes = banner.toBytes()
        if (bytes.size != original.size) return FoxResult.Err("The banner must stay ${original.size} bytes, got ${bytes.size}")
        val before = bannerEdit
        bannerEdit = if (bytes.contentEquals(original)) null else bytes
        record(EditTarget.Banner, before)
        return FoxResult.Ok(Unit)
    }

    @kotlin.jvm.Synchronized
    fun revertBanner() {
        val before = bannerEdit
        bannerEdit = null
        record(EditTarget.Banner, before)
    }

    private var namesCache: GameNames? = null
    private var namesLoaded = false

    /**
     * Message archives and the name lists derived from them, with the user's edits applied. Rebuilt on the next read
     * after the message archives change, so an editor opened later shows renamed species, moves and so on.
     */
    val names: GameNames?
        @kotlin.jvm.Synchronized get() {
            if (!namesLoaded) {
                namesCache = read(layout.messages)
                    ?.let { (Narc.parse(it) as? FoxResult.Ok)?.value }
                    ?.let { GameNames(GameText(it), layout.textBanks) }
                namesLoaded = true
            }
            return namesCache
        }

    private fun messagesChanged(path: String) {
        if (path.trim('/') == layout.messages) namesLoaded = false
    }

    @kotlin.jvm.Synchronized
    fun read(path: String): ByteArray? = edits[path.trim('/')]?.copyOf() ?: rom.read(path)

    @kotlin.jvm.Synchronized
    fun isEdited(path: String): Boolean = edits.containsKey(path.trim('/'))

    /** Stores [bytes] as the new content of [path]. A file that ends up identical to the ROM's is not kept as an edit. */
    @kotlin.jvm.Synchronized
    fun write(path: String, bytes: ByteArray): FoxResult<Unit> {
        val key = path.trim('/')
        val file = rom.file(key) ?: return foxErr(FoxErrorCode.ROM_NO_FILE, key)
        val before = edits[key]
        if (bytes.contentEquals(rom.read(file))) edits.remove(key) else edits[key] = bytes.copyOf()
        messagesChanged(key)
        record(EditTarget.File(key), before)
        return FoxResult.Ok(Unit)
    }

    @kotlin.jvm.Synchronized
    fun revert(path: String) {
        val key = path.trim('/')
        val before = edits[key]
        edits.remove(key)
        messagesChanged(path)
        record(EditTarget.File(key), before)
    }

    @kotlin.jvm.Synchronized
    fun revertAll() {
        val before = edits.map { (path, bytes) -> EditTarget.File(path) to bytes } +
            listOfNotNull(arm9Edit?.let { EditTarget.Arm9 to it }) +
            overlayEdits.map { (id, bytes) -> EditTarget.Overlay(id) to bytes } +
            listOfNotNull(bannerEdit?.let { EditTarget.Banner to it })
        if (before.isEmpty()) return
        edits.clear()
        arm9Edit = null
        overlayEdits.clear()
        bannerEdit = null
        namesLoaded = false
        historyVersion++
        redoSteps.clear()
        openStep = null
        push(Step(before.mapNotNull { (target, bytes) -> changeOf(target, true, bytes) }, clock()))
    }

    @kotlin.jvm.Synchronized
    fun editedFiles(): Map<String, ByteArray> = edits.mapValues { it.value.copyOf() }

    /** Writes a new `.nds` with every edit applied. The original ROM and project stay untouched. */
    fun build(sink: RomSink, progress: (Double) -> Unit = {}): FoxResult<Unit> {
        // Compressing the changed overlays and the ARM9 is the slow start (a share of 0.3), copying the ROM the rest.
        val preparing = overlayEdits.size + (if (arm9Edit != null) 1 else 0)
        var prepared = 0
        fun prepareStep() { prepared++; progress(0.3 * prepared / maxOf(1, preparing)) }
        val byId = HashMap<Int, ByteArray>()
        for ((path, bytes) in edits) {
            val file = rom.file(path) ?: return FoxResult.Err("Edited file '$path' is no longer in the ROM")
            byId[file.id] = bytes
        }
        for ((id, plain) in overlayEdits) {
            val entry = overlayEntry(id) ?: return FoxResult.Err("Edited overlay $id is no longer in the ROM")
            byId[entry.fileId] = if (entry.isCompressed) {
                when (val packed = Blz.compress(plain)) {
                    is FoxResult.Ok -> packed.value
                    is FoxResult.Err -> return FoxResult.Err("Overlay $id: ${packed.message}")
                }
            } else plain
            prepareStep()
        }
        val storedArm9 = arm9Edit?.let { plain ->
            val footer = Arm9.footer(rom) ?: return FoxResult.Err("This ROM's ARM9 has no module parameters footer")
            when (val packed = Arm9.forRom(plain, footer.paramsOffset, compressArm9)) {
                is FoxResult.Ok -> packed.value
                is FoxResult.Err -> return packed
            }.also { prepareStep() }
        }
        val banner = bannerEdit?.let {
            when (val parsed = Banner.parse(it)) {
                is FoxResult.Ok -> parsed.value
                is FoxResult.Err -> return parsed
            }
        }
        return NdsBuilder.build(rom, source, RomEdits(byId, storedArm9, banner), sink) { progress(0.3 + 0.7 * it) }
    }

    companion object {
        /** Writes to the same target closer together than this are one undo step. */
        const val COALESCE_MILLIS = 1000L

        /** Undo steps kept; the oldest go first. */
        const val MAX_STEPS = 200

        /** The most data the journal holds, in memory and in the project folder. */
        const val MAX_HISTORY_BYTES = 64L * 1024 * 1024

        fun open(
            source: RomSource,
            edits: Map<String, ByteArray> = emptyMap(),
            arm9: ByteArray? = null,
            overlays: Map<Int, ByteArray> = emptyMap(),
            banner: ByteArray? = null,
        ): FoxResult<RomProject> =
            when (val rom = NdsRom.open(source)) {
                is FoxResult.Ok -> FoxResult.Ok(RomProject(rom.value, source, edits, arm9, overlays, banner))
                is FoxResult.Err -> rom
            }
    }
}
