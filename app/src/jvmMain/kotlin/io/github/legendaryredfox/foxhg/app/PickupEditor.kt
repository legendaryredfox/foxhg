package io.github.legendaryredfox.foxhg.app

import org.jetbrains.compose.resources.stringResource
import io.github.legendaryredfox.foxhg.app.resources.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.legendaryredfox.foxhg.app.ui.Chip
import io.github.legendaryredfox.foxhg.app.ui.FieldFlow
import io.github.legendaryredfox.foxhg.app.ui.ItemPicker
import io.github.legendaryredfox.foxhg.app.ui.NumberField
import io.github.legendaryredfox.foxhg.app.ui.SectionCard
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.pickup.PickupTable
import io.github.legendaryredfox.foxhg.core.game.GameNames
import io.github.legendaryredfox.foxhg.core.project.RomProject

/** The Pickup ability (overlay 12): item tables, activation divisor and slot weights, written straight into the project on each edit. */
class PickupEditorModel(private val project: RomProject, private val onChanged: () -> Unit = {}) {
    val names: GameNames? = project.names
    var table: PickupTable? by mutableStateOf(null)
        private set
    var error: String? by mutableStateOf(null)
        private set

    init {
        when (val loaded = PickupTable.load(project)) {
            is FoxResult.Ok -> table = loaded.value
            is FoxResult.Err -> error = loaded.text()
        }
    }

    fun update(change: (PickupTable) -> PickupTable) {
        val updated = change(table ?: return)
        when (val saved = updated.save(project)) {
            is FoxResult.Ok -> { table = updated; onChanged() }
            is FoxResult.Err -> error = saved.text()
        }
    }
}

@Composable
fun PickupEditor(model: PickupEditorModel, modifier: Modifier = Modifier) {
    model.error?.let {
        Text(it, color = MaterialTheme.colorScheme.error, modifier = modifier.padding(24.dp))
        return
    }
    val table = model.table ?: return
    val items = model.names?.items ?: emptyList()
    fun name(id: Int) = items.getOrNull(id) ?: tr(Res.string.fallback_item_x, id)
    val rolls = table.commonRolls()
    val activation = table.activationPercent
    fun percent(rolls: Int) = "%.2f%%".format(activation * rolls / 100.0)
    DetailPane(modifier.padding(16.dp)) {
        Text(stringResource(Res.string.editor_pickup), style = MaterialTheme.typography.headlineSmall)
        SectionCard(
            stringResource(Res.string.pickup_activation),
            subtitle = stringResource(Res.string.pickup_after_a_battle_a_pok_mon_with_pick),
        ) {
            FieldFlow {
                NumberField(stringResource(Res.string.pickup_divisor), table.divisor, 1..255, { v -> model.update { it.copy(divisor = v) } }, Modifier.width(100.dp))
                Chip(stringResource(Res.string.pickup_activates_x, "%.2f%%".format(activation)))
            }
            table.weights.forEachIndexed { slot, weight ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                    NumberField(stringResource(Res.string.pickup_slot_x_weight, slot + 1), weight, 0..255, { v -> model.update { it.withWeight(slot, v) } }, Modifier.width(130.dp), tag = "Weight ${slot + 1}")
                    Chip(stringResource(Res.string.pickup_x_of_100_rolls_x_overall, rolls[slot], percent(rolls[slot])), emphasis = rolls[slot] == 0)
                }
            }
            val rare = table.rareRolls()
            Text(
                stringResource(Res.string.pickup_rare_slots_x_and_x_of_100_rolls_x, rare[0], rare[1], percent(rare[0]), percent(rare[1]), table.missRolls()),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SectionCard(stringResource(Res.string.pickup_common_items), subtitle = stringResource(Res.string.pickup_18_entries_a_pok_mon_of_level_brac)) {
            FieldFlow {
                table.common.forEachIndexed { i, item ->
                    ItemPicker(stringResource(Res.string.pickup_entry_x, i + 1), item, items, { v -> model.update { it.withCommon(i, v) } }, Modifier.width(210.dp))
                }
            }
        }
        SectionCard(stringResource(Res.string.pickup_rare_items), subtitle = stringResource(Res.string.pickup_11_entries_picked_as_entry_b_99_ro)) {
            FieldFlow {
                table.rare.forEachIndexed { i, item ->
                    ItemPicker(stringResource(Res.string.pickup_entry_x, i + 1), item, items, { v -> model.update { it.withRare(i, v) } }, Modifier.width(210.dp))
                }
            }
        }
        SectionCard(stringResource(Res.string.pickup_by_level), subtitle = stringResource(Res.string.pickup_what_each_level_range_can_give_slo)) {
            for (bracket in 0 until PickupTable.BRACKETS) {
                Text(
                    stringResource(
                        Res.string.pickup_level_x_x_rare_x, PickupTable.levelRange(bracket),
                        (0 until PickupTable.SLOTS).joinToString(", ") { name(table.commonItem(bracket, it)) },
                        (0 until 2).joinToString(", ") { name(table.rareItem(bracket, it)) },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
