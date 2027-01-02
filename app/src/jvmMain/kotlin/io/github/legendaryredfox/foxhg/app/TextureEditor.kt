package io.github.legendaryredfox.foxhg.app

import org.jetbrains.compose.resources.stringResource
import io.github.legendaryredfox.foxhg.app.resources.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.legendaryredfox.foxhg.app.ui.Chip
import io.github.legendaryredfox.foxhg.app.ui.EditorHeader
import io.github.legendaryredfox.foxhg.app.ui.PickerField
import io.github.legendaryredfox.foxhg.app.ui.SectionCard
import io.github.legendaryredfox.foxhg.app.ui.ToggleChip
import io.github.legendaryredfox.foxhg.app.ui.toBitmap
import io.github.legendaryredfox.foxhg.app.ui.toBufferedImage
import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeaderTable
import io.github.legendaryredfox.foxhg.core.foxErr
import io.github.legendaryredfox.foxhg.core.graphics.Nsbtx
import io.github.legendaryredfox.foxhg.core.graphics.RgbaImage
import io.github.legendaryredfox.foxhg.core.graphics.TextureArchive
import io.github.legendaryredfox.foxhg.core.graphics.TextureFiles
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.awt.FileDialog
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

/** State of the Textures editor: a file of one of the archives with 3D textures, a texture of it and the palette it is drawn with. */
class TextureEditorModel(project: RomProject, private val onChanged: () -> Unit = {}) {
    private val loaded = TextureArchive.entries.associateWith { TextureFiles.load(project, it) }
    private val locations: List<String> = ((MapHeaderTable.load(project) as? FoxResult.Ok)?.value ?: emptyList()).mapIndexed { i, h ->
        project.names?.locations?.getOrNull(h.locationName)?.takeIf { it.isNotBlank() } ?: tr(Res.string.fly_header_x, i)
    }

    /** The places that use each file, each named once. */
    private val placesOf: Map<TextureArchive, List<List<String>>> = TextureArchive.entries.associateWith { a ->
        files(a)?.let { f -> List(f.count) { i -> f.headersOf(i).mapNotNull(locations::getOrNull).distinct() } } ?: emptyList()
    }
    private val places: List<List<String>> get() = placesOf.getValue(archive)

    var archive by mutableStateOf(TextureArchive.TILESETS)
        private set
    var file by mutableIntStateOf(0)
        private set
    var texture by mutableIntStateOf(0)
        private set
    var search by mutableStateOf("")
    private var pickedPalette: Int? by mutableStateOf(null)
    private var pickedKeep: Boolean? by mutableStateOf(null)
    private var version by mutableIntStateOf(0)

    /** The ground textures that change by themselves, which are files of another kind; [onGround] when they are shown. */
    val ground: GroundPicturesModel? = files(TextureArchive.TILESETS)?.let { GroundPicturesModel(project, it, { i -> "%03d  %s".format(i, nameOfSet(placesOf.getValue(TextureArchive.TILESETS), i)) }, onChanged) }
    var onGround by mutableStateOf(false)

    private fun files(archive: TextureArchive): TextureFiles? = (loaded.getValue(archive) as? FoxResult.Ok)?.value

    private val current: TextureFiles? get() { version; return files(archive) }
    val loadError: String? get() = (loaded.getValue(archive) as? FoxResult.Err)?.text()

    /** The textures of the file; null when it has none. A new object after each change. */
    val textures: Nsbtx? get() = current?.textures(file)

    fun label(index: Int): String = "%03d  %s".format(index, nameOfSet(places, index))

    private fun nameOfSet(places: List<List<String>>, index: Int): String = places.getOrNull(index)?.takeIf { it.isNotEmpty() }?.let { summarize(it, 2) } ?: tr(Res.string.texture_set_x, index)

    /** Where the file is used, for its header. */
    val usedBy: String
        get() = places.getOrNull(file)?.takeIf { it.isNotEmpty() }?.let { tr(Res.string.texture_used_by_x, summarize(it, 12)) } ?: tr(Res.string.texture_unused)

    fun rows(): List<Int> {
        val q = search.trim()
        return (0 until (current?.count ?: 0)).filter { q.isEmpty() || label(it).contains(q, ignoreCase = true) || places[it].any { p -> p.contains(q, ignoreCase = true) } }
    }

    fun isEdited(index: Int): Boolean = current?.isEdited(index) == true

    fun show(archive: TextureArchive) {
        onGround = false
        if (archive == this.archive) return
        this.archive = archive
        search = ""
        selectFile(0)
    }

    fun selectFile(index: Int) {
        if (index !in 0 until (current?.count ?: 0)) return
        file = index
        selectTexture(0)
    }

    fun selectTexture(index: Int) {
        texture = index
        pickedPalette = null
        pickedKeep = null
    }

    /** The archive and the file as one number, to come back to them. */
    val place: Int get() = if (onGround) GROUND * PLACE + (ground?.texture ?: 0) else archive.ordinal * PLACE + file

    fun restore(place: Int) {
        if (place / PLACE == GROUND) {
            onGround = true
            ground?.select(place % PLACE)
            return
        }
        show(TextureArchive.entries.getOrNull(place / PLACE) ?: return)
        selectFile(place % PLACE)
    }

    /** The palette of the selected texture: the one its model names, until another is picked. */
    var palette: Int
        get() = pickedPalette ?: current?.paletteOf(file, texture) ?: 0
        set(value) { pickedPalette = value; pickedKeep = null }

    /** Other textures drawn with the same colours. */
    val paletteUsers: List<String> get() = textures?.let { t -> current?.paletteUsers(file, texture, palette)?.map(t.names::get) } ?: emptyList()

    /** Keeps the palette by default when another texture would change with it. */
    var keepPalette: Boolean
        get() = pickedKeep ?: paletteUsers.isNotEmpty()
        set(value) { pickedKeep = value }

    fun picture(texture: Int): RgbaImage? = textures?.image(texture, if (texture == this.texture) palette else current?.paletteOf(file, texture) ?: 0)

    /** Writes the texture as a PNG; returns the problem, or null. */
    fun export(target: Path): String? {
        return writePng(picture(texture) ?: return tr(Res.string.texture_none), target)
    }

    /** Replaces the texture with the picture at [source]; what was done, or an error the app shows. */
    fun replace(source: Path): FoxResult<String> {
        val info = textures?.info(texture) ?: return FoxResult.Err(tr(Res.string.texture_none))
        val image = when (val r = readPng(source, info.width, info.height)) {
            is FoxResult.Ok -> r.value
            is FoxResult.Err -> return r
        }
        return when (val r = current!!.replace(file, texture, palette, image, keepPalette)) {
            is FoxResult.Err -> FoxResult.Err(r.text())
            is FoxResult.Ok -> {
                changed()
                FoxResult.Ok(
                    if (r.value.usedColors < r.value.pictureColors) tr(Res.string.texture_reduced_x, info.name, r.value.pictureColors, r.value.usedColors)
                    else tr(Res.string.texture_replaced_x, info.name),
                )
            }
        }
    }

    /** Puts back the file of the ROM; returns the problem, or null. */
    fun revert(): String? = when (val r = current?.revert(file)) {
        is FoxResult.Err -> r.text()
        else -> { changed(); null }
    }

    private fun changed() {
        version++
        onChanged()
    }

    private companion object {
        const val PLACE = 10_000
        const val GROUND = 9
    }
}

/** Writes [picture] to [target]; returns the problem, or null. */
internal fun writePng(picture: RgbaImage, target: Path): String? = try {
    Files.newOutputStream(target).use { ImageIO.write(picture.toBufferedImage(), "png", it) }
    null
} catch (e: IOException) {
    tr(Res.string.app_cannot_write_x_x, target, e.message)
}

/** The picture at [source], which has to be [width] x [height] pixels. */
internal fun readPng(source: Path, width: Int, height: Int): FoxResult<RgbaImage> {
    val picture = try {
        Files.newInputStream(source).use { ImageIO.read(it) }
    } catch (e: IOException) {
        return FoxResult.Err(tr(Res.string.overlay_cannot_read_x_x, source, e.message))
    } ?: return FoxResult.Err(tr(Res.string.banner_x_is_not_a_picture, source))
    // The size is checked before the pixels are read, so a huge picture is refused at once.
    if (picture.width != width || picture.height != height) return FoxResult.Err(foxErr(FoxErrorCode.TEXTURE_SIZE, width, height, picture.width, picture.height).text())
    return FoxResult.Ok(RgbaImage(width, height, picture.getRGB(0, 0, width, height, null, 0, width)))
}

/** The buttons that save a texture as a PNG and put another picture in its place. */
@Composable
internal fun PngButtons(export: (Path) -> String?, replace: (Path) -> FoxResult<String>, appModel: AppModel) {
    OutlinedButton(onClick = {
        pickFile(tr(Res.string.texture_export), FileDialog.SAVE, ".png")?.let { target ->
            export(target)?.let { appModel.error = it } ?: run { appModel.error = null; appModel.status = tr(Res.string.texture_exported_to_x, target) }
        }
    }, modifier = Modifier.testTag("export-texture")) { Text(stringResource(Res.string.texture_export)) }
    OutlinedButton(onClick = {
        pickFile(tr(Res.string.texture_replace), FileDialog.LOAD, ".png")?.let { source ->
            when (val r = replace(source)) {
                is FoxResult.Ok -> { appModel.error = null; appModel.status = r.value }
                is FoxResult.Err -> appModel.error = r.message
            }
        }
    }, modifier = Modifier.testTag("replace-texture")) { Text(stringResource(Res.string.texture_replace)) }
}

/** The textures of the map tilesets and of the buildings: see them, save one as a PNG and put another picture in its place. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TextureEditor(model: TextureEditorModel, appModel: AppModel, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxSize()) {
        Column(Modifier.width(272.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ToggleChip(stringResource(Res.string.texture_tilesets), !model.onGround && model.archive == TextureArchive.TILESETS, { model.show(TextureArchive.TILESETS) }, tag = "Map tilesets")
                ToggleChip(stringResource(Res.string.texture_buildings), !model.onGround && model.archive == TextureArchive.BUILDINGS, { model.show(TextureArchive.BUILDINGS) }, tag = "Building models")
                ToggleChip(stringResource(Res.string.ground_pictures), model.onGround, { model.onGround = true }, tag = "Animated ground")
            }
            val ground = model.ground
            if (model.onGround && ground != null) {
                ground.loadError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                ListPane(
                    rows = ground.names.indices.filter { ground.names[it].contains(model.search.trim(), ignoreCase = true) }, selected = ground.texture, search = model.search, onSearch = { model.search = it },
                    placeholder = stringResource(Res.string.egg_move_search), label = { ground.names[it] }, onSelect = ground::select, isEdited = ground::isEdited,
                )
                return@Column
            }
            model.loadError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            ListPane(
                rows = model.rows(), selected = model.file, search = model.search, onSearch = { model.search = it },
                placeholder = stringResource(Res.string.egg_move_search), label = model::label, onSelect = model::selectFile, isEdited = model::isEdited,
            )
        }
        DetailPane {
            val ground = model.ground
            if (model.onGround && ground != null) {
                GroundPicturesDetail(ground, appModel)
                return@DetailPane
            }
            EditorHeader(model.file.toString(), nameOf(model.label(model.file)), trailing = { if (model.isEdited(model.file)) Chip(stringResource(Res.string.map_edited), emphasis = true) })
            Text(model.usedBy, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val textures = model.textures
            if (textures == null || textures.textureCount == 0) {
                Text(stringResource(Res.string.texture_none), modifier = Modifier.testTag("no-textures"))
            } else {
                SelectedTexture(model, textures, appModel)
                TextureGrid(model, textures)
            }
            OutlinedButton(onClick = { model.revert()?.let { appModel.error = it } }, enabled = model.isEdited(model.file), modifier = Modifier.testTag("revert-textures")) {
                Text(stringResource(Res.string.texture_revert))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectedTexture(model: TextureEditorModel, textures: Nsbtx, appModel: AppModel) {
    val info = textures.info(model.texture)
    val facts = stringResource(Res.string.texture_facts_x, info.width, info.height, if (info.colors == 0) 32768 else minOf(info.colors, textures.paletteSize(model.palette)))
    val extra = if (info.hasTransparentColor) stringResource(Res.string.texture_one_transparent) else if (info.hasAlpha) stringResource(Res.string.texture_alpha) else null
    SectionCard(info.name, subtitle = listOfNotNull(facts, extra).joinToString(", ")) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TexturePicture(remember(textures, model.texture, model.palette) { model.picture(model.texture)?.toBitmap() }, 160.dp, Modifier.testTag("texture-picture"))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PickerField(stringResource(Res.string.texture_palette), model.palette, textures.palettesByName, { model.palette = it }, Modifier.width(240.dp), tag = "Palette")
                val small = MaterialTheme.typography.bodySmall
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                ToggleChip(stringResource(Res.string.texture_keep_palette), model.keepPalette, { model.keepPalette = it }, tag = "Keep the palette")
                Text(stringResource(Res.string.texture_keep_explained), style = small, color = muted)
                val users = remember(textures, model.texture, model.palette) { model.paletteUsers }
                if (users.isNotEmpty()) Text(stringResource(Res.string.texture_palette_shared_x, summarize(users, 6)), style = small, modifier = Modifier.testTag("palette-users"))
                val together = textures.sharedWith(model.texture)
                if (together.isNotEmpty()) Text(stringResource(Res.string.texture_data_shared_x, summarize(together.map(textures.names::get), 6)), style = small)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PngButtons(model::export, model::replace, appModel)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TextureGrid(model: TextureEditorModel, textures: Nsbtx) {
    SectionCard(stringResource(Res.string.editor_textures), subtitle = stringResource(Res.string.texture_pick), actions = { Chip(textures.textureCount.toString()) }) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in textures.names.indices) {
                val scheme = MaterialTheme.colorScheme
                Column(
                    Modifier.width(84.dp).testTag("texture:${textures.names[i]}")
                        .background(if (i == model.texture) scheme.primaryContainer else scheme.surfaceVariant.copy(alpha = 0.4f), MaterialTheme.shapes.small)
                        .clickable { model.selectTexture(i) }.padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    TexturePicture(remember(textures, i) { model.picture(i)?.toBitmap() }, 64.dp)
                    Text(textures.names[i], style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** [bitmap] in a square of [side], as large as it fits with its own proportions and hard pixels. */
@Composable
internal fun TexturePicture(bitmap: ImageBitmap?, side: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(side).border(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        if (bitmap == null) return@Canvas
        val scale = minOf(size.width / bitmap.width, size.height / bitmap.height)
        val shown = IntSize((bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1))
        drawImage(
            bitmap, IntOffset.Zero, IntSize(bitmap.width, bitmap.height),
            IntOffset(((size.width - shown.width) / 2).toInt(), ((size.height - shown.height) / 2).toInt()), shown, filterQuality = FilterQuality.None,
        )
    }
}
