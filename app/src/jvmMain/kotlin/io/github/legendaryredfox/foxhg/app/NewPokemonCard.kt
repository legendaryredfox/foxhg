package io.github.legendaryredfox.foxhg.app

import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.legendaryredfox.foxhg.app.resources.*
import io.github.legendaryredfox.foxhg.app.ui.FieldFlow
import io.github.legendaryredfox.foxhg.app.ui.NumberField
import io.github.legendaryredfox.foxhg.app.ui.PickerField
import io.github.legendaryredfox.foxhg.app.ui.SectionCard
import io.github.legendaryredfox.foxhg.app.ui.SpeciesPicker
import io.github.legendaryredfox.foxhg.app.ui.ToggleChip
import io.github.legendaryredfox.foxhg.core.save.NewPokemon
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource

/** What the user asks of a new Pokemon; a null [nature] or [gender] is left to chance. */
data class NewPokemonWish(val species: Int = 1, val level: Int = 5, val nature: Int? = null, val gender: Int? = null, val shiny: Boolean = false)

/** The card that makes a new Pokemon, on the Party and PC boxes tabs: [onAdd] gets the choices when the button is pressed. It needs [rules], so without a ROM it only says so. */
@Composable
fun NewPokemonCard(speciesNames: List<String>, rules: SaveRules?, button: String, onAdd: (NewPokemonWish) -> Unit) {
    var wish by remember { mutableStateOf(NewPokemonWish()) }
    SectionCard(stringResource(Res.string.new_pokemon_title), subtitle = stringResource(Res.string.new_pokemon_subtitle)) {
        if (rules == null) {
            Text(stringResource(Res.string.new_pokemon_needs_rom), style = MaterialTheme.typography.bodyMedium)
            return@SectionCard
        }
        val any = stringResource(Res.string.new_pokemon_any)
        FieldFlow {
            SpeciesPicker(stringResource(Res.string.evolution_species), wish.species, speciesNames.take(NewPokemon.MAX_SPECIES + 1), { v -> wish = wish.copy(species = v) }, Modifier.width(220.dp), tag = "New species")
            NumberField(stringResource(Res.string.learnset_level), wish.level, 1..100, { v -> wish = wish.copy(level = v) }, Modifier.width(90.dp), tag = "New level")
            PickerField(
                stringResource(Res.string.new_pokemon_nature), wish.nature?.plus(1) ?: 0, listOf(any) + stringArrayResource(Res.array.list_natures),
                { v -> wish = wish.copy(nature = if (v == 0) null else v - 1) }, Modifier.width(160.dp), tag = "New nature",
            )
            if (rules.hasBothGenders(wish.species)) {
                PickerField(
                    stringResource(Res.string.new_pokemon_gender), wish.gender?.plus(1) ?: 0, listOf(any, stringResource(Res.string.new_pokemon_male), stringResource(Res.string.new_pokemon_female)),
                    { v -> wish = wish.copy(gender = if (v == 0) null else v - 1) }, Modifier.width(140.dp), tag = "New gender",
                )
            }
            ToggleChip(stringResource(Res.string.new_pokemon_shiny), wish.shiny, { wish = wish.copy(shiny = it) }, tag = "new-shiny")
            Button(onClick = { onAdd(wish) }, modifier = Modifier.testTag("new-pokemon-add")) { Text(button) }
        }
    }
}
