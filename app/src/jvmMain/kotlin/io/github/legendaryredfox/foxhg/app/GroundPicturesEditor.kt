package io.github.legendaryredfox.foxhg.app

import org.jetbrains.compose.resources.stringResource
import io.github.legendaryredfox.foxhg.app.resources.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.legendaryredfox.foxhg.app.ui.Chip
import io.github.legendaryredfox.foxhg.app.ui.EditorHeader
import io.github.legendaryredfox.foxhg.app.ui.PickerField
import io.github.legendaryredfox.foxhg.app.ui.SectionCard
import io.github.legendaryredfox.foxhg.app.ui.toBitmap
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.graphics.GroundPictures
import io.github.legendaryredfox.foxhg.core.graphics.RgbaImage
import io.github.legendaryredfox.foxhg.core.graphics.TextureFiles
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.awt.FileDialog
import java.nio.file.Path

/** State of the animated ground textures: a texture, one of its pictures and the tileset whose colours it is seen in, called [tilesetLabel]. */
class GroundPicturesModel(project: RomProject, tilesets: TextureFiles, val tilesetLabel: (Int) -> String, private val onChanged: () -> Unit) {
    private val loaded = GroundPictures.load(project, tilesets)
    private val pictures: GroundPictures? = (loaded as? FoxResult.Ok)?.value
    val loadError: String? = (loaded as? FoxResult.Err)?.text()

    var texture by mutableIntStateOf(0)
        private set
    var picture by mutableIntStateOf(0)
    private var pickedTileset: Int? by mutableStateOf(null)

    /** Counts the changes, so pictures that are shown can tell they have to be asked for again. */
    var version by mutableIntStateOf(0)
        private set

    val names: List<String> get() = pictures?.names ?: emptyList()
    val count: Int get() { version; return pictures?.pictures(texture)?.textureCount ?: 0 }
    val steps: List<Pair<Int, Int>> get() = pictures?.steps(texture) ?: emptyList()
    private val with = HashMap<Int, List<Int>>()

    /** The tilesets that have the texture. */
    val tilesets: List<Int> get() = with.getOrPut(texture) { pictures?.tilesetsWith(texture) ?: emptyList() }
    var tileset: Int
        get() = pickedTileset?.takeIf { it in tilesets } ?: tilesets.firstOrNull() ?: -1
        set(value) { pickedTileset = value }

    fun select(index: Int) {
        if (index !in names.indices) return
        texture = index
        picture = 0
    }

    fun isEdited(index: Int): Boolean { version; return pictures?.isEdited(index) == true }

    fun image(picture: Int): RgbaImage? = pictures?.image(texture, picture, tileset)

    /** Writes the picture as a PNG; returns the problem, or null. */
    fun export(target: Path): String? = writePng(image(picture) ?: return tr(Res.string.texture_none), target)

    /** Replaces the picture with the one at [source]; what was done, or an error the app shows. */
    fun replace(source: Path): FoxResult<String> {
        val now = image(picture) ?: return FoxResult.Err(tr(Res.string.texture_none))
        val image = when (val r = readPng(source, now.width, now.height)) {
            is FoxResult.Ok -> r.value
            is FoxResult.Err -> return r
        }
        return when (val r = pictures!!.replace(texture, picture, tileset, image)) {
            is FoxResult.Err -> FoxResult.Err(r.text())
            is FoxResult.Ok -> {
                changed()
                val name = "${names[texture]} ${picture + 1}"
                FoxResult.Ok(if (r.value.usedColors < r.value.pictureColors) tr(Res.string.texture_reduced_x, name, r.value.pictureColors, r.value.usedColors) else tr(Res.string.texture_replaced_x, name))
            }
        }
    }

    /** Puts back the pictures of the ROM; returns the problem, or null. */
    fun revert(): String? = when (val r = pictures?.revert(texture)) {
        is FoxResult.Err -> r.text()
        else -> { changed(); null }
    }

    private fun changed() {
        version++
        onChanged()
    }
}

/** The pictures of the selected animated ground texture: see them in the colours of a tileset, save one as a PNG and put another in its place. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GroundPicturesDetail(model: GroundPicturesModel, appModel: AppModel) {
    val name = model.names.getOrNull(model.texture) ?: return
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    EditorHeader(model.texture.toString(), name, trailing = { if (model.isEdited(model.texture)) Chip(stringResource(Res.string.map_edited), emphasis = true) })
    Text(stringResource(Res.string.ground_pictures_note), style = MaterialTheme.typography.bodySmall, color = muted)
    SectionCard("$name ${model.picture + 1}", subtitle = model.image(model.picture)?.let { stringResource(Res.string.ground_pictures_size_x, it.width, it.height) }) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TexturePicture(remember(model.version, model.texture, model.picture, model.tileset) { model.image(model.picture)?.toBitmap() }, 160.dp, Modifier.testTag("ground-picture"))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val tilesets = model.tilesets
                PickerField(stringResource(Res.string.ground_pictures_colours), tilesets.indexOf(model.tileset), tilesets.map(model.tilesetLabel), { i -> tilesets.getOrNull(i)?.let { model.tileset = it } }, Modifier.width(320.dp), tag = "Colours of")
                Text(stringResource(Res.string.ground_pictures_colours_note), style = MaterialTheme.typography.bodySmall, color = muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PngButtons(model::export, model::replace, appModel)
                }
            }
        }
    }
    SectionCard(stringResource(Res.string.ground_pictures_pictures), subtitle = model.steps.joinToString(", ") { (picture, ticks) -> tr(Res.string.ground_pictures_step_x, picture + 1, ticks) }, actions = { Chip(model.count.toString()) }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in 0 until model.count) {
                val scheme = MaterialTheme.colorScheme
                Column(
                    Modifier.width(84.dp).testTag("ground-picture:${i + 1}")
                        .background(if (i == model.picture) scheme.primaryContainer else scheme.surfaceVariant.copy(alpha = 0.4f), MaterialTheme.shapes.small)
                        .clickable { model.picture = i }.padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    TexturePicture(remember(model.version, model.texture, i, model.tileset) { model.image(i)?.toBitmap() }, 64.dp)
                    Text("${i + 1}", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
    OutlinedButton(onClick = { model.revert()?.let { appModel.error = it } }, enabled = model.isEdited(model.texture), modifier = Modifier.testTag("revert-ground")) { Text(stringResource(Res.string.texture_revert)) }
}
