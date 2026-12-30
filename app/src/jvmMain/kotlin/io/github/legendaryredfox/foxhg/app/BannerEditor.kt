package io.github.legendaryredfox.foxhg.app

import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource
import io.github.legendaryredfox.foxhg.app.resources.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.legendaryredfox.foxhg.app.ui.Chip
import io.github.legendaryredfox.foxhg.app.ui.EditorHeader
import io.github.legendaryredfox.foxhg.app.ui.SectionCard
import io.github.legendaryredfox.foxhg.app.ui.TextArea
import io.github.legendaryredfox.foxhg.app.ui.toBitmap
import io.github.legendaryredfox.foxhg.app.ui.toBufferedImage
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.graphics.RgbaImage
import io.github.legendaryredfox.foxhg.core.nds.Banner
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.awt.FileDialog
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

/** The icon and the titles the DS menu shows for the ROM. Every valid change goes to the project at once; a title that does not fit stays in its box with the reason. */
class BannerEditorModel(private val project: RomProject, private val onChanged: () -> Unit = {}) {
    var banner: Banner? by mutableStateOf(null)
        private set
    var error: String? by mutableStateOf(null)
        private set

    /** What the boxes hold, which is not in the banner while it is not valid. */
    private val drafts = mutableStateMapOf<Banner.Language, String>()
    private val problems = mutableStateMapOf<Banner.Language, String>()

    init { reload() }

    private fun reload() {
        drafts.clear(); problems.clear()
        when (val r = project.readBanner()) {
            is FoxResult.Ok -> { banner = r.value; error = null }
            is FoxResult.Err -> { banner = null; error = r.text() }
        }
    }

    val isEdited: Boolean get() = banner != null && project.editedBanner != null

    fun title(language: Banner.Language): String = drafts[language] ?: banner?.title(language) ?: ""

    fun problem(language: Banner.Language): String? = problems[language]

    fun setTitle(language: Banner.Language, text: String) {
        val current = banner ?: return
        drafts[language] = text
        when (val r = current.withTitle(language, text)) {
            is FoxResult.Ok -> { problems.remove(language); store(r.value) }
            is FoxResult.Err -> problems[language] = r.text()
        }
    }

    /** Gives every language the title of [source]; one undo step. */
    fun copyTitleToAll(source: Banner.Language) {
        var next = banner ?: return
        val text = next.title(source)
        for (language in next.languages) next = (next.withTitle(language, text) as? FoxResult.Ok)?.value ?: return
        drafts.clear(); problems.clear()
        store(next)
    }

    /** Writes the icon as a PNG; returns the problem, or null. */
    fun exportIcon(target: Path): String? {
        val icon = banner?.icon() ?: return error
        return try {
            Files.newOutputStream(target).use { ImageIO.write(icon.toBufferedImage(), "png", it) }
            null
        } catch (e: IOException) {
            tr(Res.string.app_cannot_write_x_x, target, e.message)
        }
    }

    /** Replaces the icon with the picture at [source]; returns the problem, or null. */
    fun importIcon(source: Path): String? {
        val current = banner ?: return error
        val picture = try {
            Files.newInputStream(source).use { ImageIO.read(it) }
        } catch (e: IOException) {
            return tr(Res.string.overlay_cannot_read_x_x, source, e.message)
        } ?: return tr(Res.string.banner_x_is_not_a_picture, source)
        // The size is checked before the pixels are read, so a huge picture is refused at once.
        val pixels = if (picture.width != Banner.ICON_SIZE || picture.height != Banner.ICON_SIZE) null else picture.getRGB(0, 0, picture.width, picture.height, null, 0, picture.width)
        val image = if (pixels != null) RgbaImage(picture.width, picture.height, pixels) else return tr(Res.string.err_banner_icon_size, Banner.ICON_SIZE, picture.width, picture.height)
        return when (val r = current.withIcon(image)) {
            is FoxResult.Ok -> { store(r.value); error }
            is FoxResult.Err -> r.text()
        }
    }

    fun revert() {
        project.revertBanner()
        reload()
        onChanged()
    }

    private fun store(new: Banner) {
        when (val r = project.writeBanner(new)) {
            is FoxResult.Ok -> { banner = new; error = null; onChanged() }
            is FoxResult.Err -> error = r.text()
        }
    }
}

@Composable
fun BannerEditor(model: BannerEditorModel, appModel: AppModel, modifier: Modifier = Modifier) {
    val banner = model.banner
    if (banner == null) {
        Text(model.error ?: "", color = MaterialTheme.colorScheme.error, modifier = modifier.padding(24.dp).testTag("banner-error"))
        return
    }
    val languages = stringArrayResource(Res.array.list_banner_languages)
    DetailPane(modifier) {
        EditorHeader("", stringResource(Res.string.editor_banner), trailing = { if (model.isEdited) Chip(stringResource(Res.string.map_edited), emphasis = true) })
        Text(stringResource(Res.string.banner_what_the_ds_menu_shows), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        model.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("banner-error")) }
        SectionCard(stringResource(Res.string.banner_icon), subtitle = stringResource(Res.string.banner_icon_subtitle)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val bitmap = remember(banner) { banner.icon().toBitmap() }
                Canvas(Modifier.size(96.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant).testTag("banner-icon")) {
                    drawImage(bitmap, IntOffset.Zero, IntSize(bitmap.width, bitmap.height), IntOffset.Zero, IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.None)
                }
                OutlinedButton(onClick = {
                    pickFile(tr(Res.string.banner_export_icon), FileDialog.SAVE, ".png")?.let { target ->
                        model.exportIcon(target)?.let { appModel.error = it } ?: run { appModel.status = tr(Res.string.banner_exported_icon_to_x, target) }
                    }
                }, modifier = Modifier.testTag("export-icon")) { Text(stringResource(Res.string.banner_export_icon)) }
                OutlinedButton(onClick = {
                    pickFile(tr(Res.string.banner_replace_icon), FileDialog.LOAD, ".png")?.let { source -> model.importIcon(source)?.let { appModel.error = it } }
                }, modifier = Modifier.testTag("import-icon")) { Text(stringResource(Res.string.banner_replace_icon)) }
            }
        }
        SectionCard(stringResource(Res.string.banner_titles), subtitle = stringResource(Res.string.banner_titles_subtitle, Banner.MAX_TITLE_LINES, Banner.MAX_TITLE_LENGTH)) {
            for (pair in banner.languages.chunked(2)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (language in pair) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(languages.getOrElse(language.ordinal) { language.label }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val problem = model.problem(language)
                            TextArea(model.title(language), { model.setTitle(language, it) }, problem != null, Modifier.fillMaxWidth().testTag("title:${language.label}"), minHeight = 72.dp)
                            if (problem != null) Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            OutlinedButton(onClick = { model.copyTitleToAll(Banner.Language.ENGLISH) }, modifier = Modifier.testTag("copy-title")) { Text(stringResource(Res.string.banner_copy_to_all)) }
        }
        OutlinedButton(onClick = model::revert, enabled = model.isEdited, modifier = Modifier.testTag("revert-banner")) { Text(stringResource(Res.string.message_revert)) }
    }
}
