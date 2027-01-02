package io.github.legendaryredfox.foxhg.app

import io.github.legendaryredfox.foxhg.app.resources.*
import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import org.jetbrains.compose.resources.StringResource

/** The error in the language of the app; the English message of `core` when it has no code (damage inside a file). */
fun FoxResult.Err.text(): String =
    error?.let { e -> tr(e.code.resource, *e.args.map { if (it is FoxResult.Err) it.text() else it }.toTypedArray()) } ?: message

/** The translated text of each code: `err_<code>` in the string files. */
internal val FoxErrorCode.resource: StringResource
    get() = when (this) {
        FoxErrorCode.CSV_OPEN_QUOTE -> Res.string.err_csv_open_quote
        FoxErrorCode.CSV_EMPTY -> Res.string.err_csv_empty
        FoxErrorCode.CSV_NO_COLUMN -> Res.string.err_csv_no_column
        FoxErrorCode.CSV_UNKNOWN_COLUMN -> Res.string.err_csv_unknown_column
        FoxErrorCode.CSV_REPEATED_COLUMN -> Res.string.err_csv_repeated_column
        FoxErrorCode.CSV_FIELD_COUNT -> Res.string.err_csv_field_count
        FoxErrorCode.CSV_BAD_VALUE -> Res.string.err_csv_bad_value
        FoxErrorCode.CSV_OUTSIDE -> Res.string.err_csv_outside
        FoxErrorCode.CSV_CELL_NOT_NUMBER -> Res.string.err_csv_cell_not_number
        FoxErrorCode.CSV_CELL_OUTSIDE -> Res.string.err_csv_cell_outside
        FoxErrorCode.CSV_NOT_NUMBER_FOR -> Res.string.err_csv_not_number_for
        FoxErrorCode.CSV_COLUMN_NOT_NUMBER -> Res.string.err_csv_column_not_number
        FoxErrorCode.CSV_COLUMN_OUTSIDE -> Res.string.err_csv_column_outside
        FoxErrorCode.CSV_TRAINER_TWICE -> Res.string.err_csv_trainer_twice
        FoxErrorCode.CSV_SLOT_TWICE -> Res.string.err_csv_slot_twice
        FoxErrorCode.CSV_MISSING -> Res.string.err_csv_missing
        FoxErrorCode.CSV_SLOT_GAP -> Res.string.err_csv_slot_gap
        FoxErrorCode.EGG_MOVES_TOO_MANY -> Res.string.err_egg_moves_too_many
        FoxErrorCode.MESSAGE_OUTSIDE -> Res.string.err_message_outside
        FoxErrorCode.MESSAGE_OF_TRAINER -> Res.string.err_message_of_trainer
        FoxErrorCode.TEXT_NO_CODE -> Res.string.err_text_no_code
        FoxErrorCode.TEXT_OPEN_BRACE -> Res.string.err_text_open_brace
        FoxErrorCode.TEXT_NOT_NUMBER -> Res.string.err_text_not_number
        FoxErrorCode.TEXT_FIRST_VALUE -> Res.string.err_text_first_value
        FoxErrorCode.TEXT_COMMAND_WORD -> Res.string.err_text_command_word
        FoxErrorCode.TEXT_UNKNOWN_COMMAND -> Res.string.err_text_unknown_command
        FoxErrorCode.TEXT_NO_MESSAGE -> Res.string.err_text_no_message
        FoxErrorCode.TEXT_PACKED -> Res.string.err_text_packed
        FoxErrorCode.NAME_ERROR -> Res.string.err_name_error
        FoxErrorCode.SCRIPT_LINE -> Res.string.err_script_line
        FoxErrorCode.SCRIPT_BAD_LABEL -> Res.string.err_script_bad_label
        FoxErrorCode.SCRIPT_ACTION_NOT_ENDED -> Res.string.err_script_action_not_ended
        FoxErrorCode.SCRIPT_LAST_ACTION_NOT_ENDED -> Res.string.err_script_last_action_not_ended
        FoxErrorCode.SCRIPT_PAD_COUNT -> Res.string.err_script_pad_count
        FoxErrorCode.SCRIPT_UNKNOWN_COMMAND -> Res.string.err_script_unknown_command
        FoxErrorCode.SCRIPT_END_COUNT -> Res.string.err_script_end_count
        FoxErrorCode.SCRIPT_MOVE_ARGS -> Res.string.err_script_move_args
        FoxErrorCode.SCRIPT_UNKNOWN_MOVEMENT -> Res.string.err_script_unknown_movement
        FoxErrorCode.SCRIPT_REPEAT_COUNT -> Res.string.err_script_repeat_count
        FoxErrorCode.SCRIPT_MISSING_PARAMETER -> Res.string.err_script_missing_parameter
        FoxErrorCode.SCRIPT_NOT_LABEL -> Res.string.err_script_not_label
        FoxErrorCode.SCRIPT_NOT_NUMBER -> Res.string.err_script_not_number
        FoxErrorCode.SCRIPT_TOO_BIG -> Res.string.err_script_too_big
        FoxErrorCode.SCRIPT_PARAMETER_COUNT -> Res.string.err_script_parameter_count
        FoxErrorCode.SCRIPT_FILE_NOT_SCRIPT -> Res.string.err_script_file_not_script
        FoxErrorCode.PROJECT_EXISTS -> Res.string.err_project_exists
        FoxErrorCode.PROJECT_CANNOT_CREATE -> Res.string.err_project_cannot_create
        FoxErrorCode.PROJECT_NOT_ONE -> Res.string.err_project_not_one
        FoxErrorCode.PROJECT_NOT_ONE_NO_FILE -> Res.string.err_project_not_one_no_file
        FoxErrorCode.PROJECT_CANNOT_UPDATE -> Res.string.err_project_cannot_update
        FoxErrorCode.PROJECT_BAD_ROM -> Res.string.err_project_bad_rom
        FoxErrorCode.PROJECT_OUTSIDE_FOLDER -> Res.string.err_project_outside_folder
        FoxErrorCode.PROJECT_CANNOT_SAVE -> Res.string.err_project_cannot_save
        FoxErrorCode.PROJECT_NO_ROM_LINE -> Res.string.err_project_no_rom_line
        FoxErrorCode.PROJECT_ROM_GONE -> Res.string.err_project_rom_gone
        FoxErrorCode.PROJECT_CANNOT_OPEN_ROM -> Res.string.err_project_cannot_open_rom
        FoxErrorCode.PROJECT_CANNOT_READ -> Res.string.err_project_cannot_read
        FoxErrorCode.FILE_CANNOT_READ -> Res.string.err_file_cannot_read
        FoxErrorCode.FILE_CANNOT_WRITE -> Res.string.err_file_cannot_write
        FoxErrorCode.FOLDER_CANNOT_WRITE -> Res.string.err_folder_cannot_write
        FoxErrorCode.FOLDER_NOT_EMPTY -> Res.string.err_folder_not_empty
        FoxErrorCode.FILE_MISSING -> Res.string.err_file_missing
        FoxErrorCode.ROM_TOO_SHORT -> Res.string.err_rom_too_short
        FoxErrorCode.ROM_BAD_GAME_CODE -> Res.string.err_rom_bad_game_code
        FoxErrorCode.ROM_BAD_UNIT_CODE -> Res.string.err_rom_bad_unit_code
        FoxErrorCode.ROM_NO_OVERLAY -> Res.string.err_rom_no_overlay
        FoxErrorCode.ROM_NO_FILE -> Res.string.err_rom_no_file
        FoxErrorCode.ROM_HAS_NO -> Res.string.err_rom_has_no
        FoxErrorCode.OVERLAY_SIZE -> Res.string.err_overlay_size
        FoxErrorCode.TEXTURE_SIZE -> Res.string.err_texture_size
        FoxErrorCode.TEXTURE_FORMAT -> Res.string.err_texture_format
        FoxErrorCode.TEXTURE_TRANSPARENT -> Res.string.err_texture_transparent
        FoxErrorCode.TEXTURE_MISSING -> Res.string.err_texture_missing
        FoxErrorCode.TEXTURE_SET_FULL -> Res.string.err_texture_set_full
        FoxErrorCode.MODEL_NO_TEXTURES -> Res.string.err_model_no_textures
        FoxErrorCode.AREA_MODELS_FULL -> Res.string.err_area_models_full
        FoxErrorCode.AREA_MODEL_USED -> Res.string.err_area_model_used
        FoxErrorCode.AREA_MODEL_FIRST -> Res.string.err_area_model_first
        FoxErrorCode.SURFACE_TOO_BIG -> Res.string.err_surface_too_big
        FoxErrorCode.MAP_NONE_TO_COPY -> Res.string.err_map_none_to_copy
        FoxErrorCode.MAP_HEADERS_FULL -> Res.string.err_map_headers_full
        FoxErrorCode.MAP_PART_OF_LARGER -> Res.string.err_map_part_of_larger
        FoxErrorCode.WARP_NO_INTERIOR -> Res.string.err_warp_no_interior
        FoxErrorCode.BANNER_NONE -> Res.string.err_banner_none
        FoxErrorCode.BANNER_VERSION -> Res.string.err_banner_version
        FoxErrorCode.BANNER_TITLE_LONG -> Res.string.err_banner_title_long
        FoxErrorCode.BANNER_TITLE_LINES -> Res.string.err_banner_title_lines
        FoxErrorCode.BANNER_TITLE_CHARACTER -> Res.string.err_banner_title_character
        FoxErrorCode.BANNER_ICON_SIZE -> Res.string.err_banner_icon_size
        FoxErrorCode.BANNER_ICON_COLORS -> Res.string.err_banner_icon_colors
        FoxErrorCode.SAVE_SIZE -> Res.string.err_save_size
        FoxErrorCode.SAVE_NO_GENERAL_BLOCK -> Res.string.err_save_no_general_block
        FoxErrorCode.SAVE_NO_STORAGE_BLOCK -> Res.string.err_save_no_storage_block
        FoxErrorCode.SAVE_PARTY_SLOT -> Res.string.err_save_party_slot
        FoxErrorCode.SAVE_BOX_SLOT -> Res.string.err_save_box_slot
        FoxErrorCode.SAVE_POKEMON_CHECKSUM -> Res.string.err_save_pokemon_checksum
        FoxErrorCode.SAVE_NAME_EMPTY -> Res.string.err_save_name_empty
        FoxErrorCode.SAVE_NAME_LENGTH -> Res.string.err_save_name_length
        FoxErrorCode.SAVE_NICKNAME_LENGTH -> Res.string.err_save_nickname_length
        FoxErrorCode.SAVE_NEW_SPECIES -> Res.string.err_save_new_species
        FoxErrorCode.SAVE_BOX_NAME_EMPTY -> Res.string.err_save_box_name_empty
        FoxErrorCode.SAVE_BOX_NAME_LENGTH -> Res.string.err_save_box_name_length
        FoxErrorCode.SAVE_MONEY -> Res.string.err_save_money
        FoxErrorCode.SAVE_PLAY_TIME -> Res.string.err_save_play_time
        FoxErrorCode.SAVE_BAG_FULL -> Res.string.err_save_bag_full
        FoxErrorCode.SAVE_BAG_QUANTITY -> Res.string.err_save_bag_quantity
        FoxErrorCode.SAVE_BAG_TWICE -> Res.string.err_save_bag_twice
        FoxErrorCode.SPECIES_MISSING -> Res.string.err_species_missing
        FoxErrorCode.ITEM_MISSING_RANGE -> Res.string.err_item_missing_range
        FoxErrorCode.ITEM_MISSING -> Res.string.err_item_missing
        FoxErrorCode.WALLPAPER_MISSING -> Res.string.err_wallpaper_missing
        FoxErrorCode.QUANTITY_RANGE -> Res.string.err_quantity_range
        FoxErrorCode.LEVEL_RANGE -> Res.string.err_level_range
        FoxErrorCode.STARTER_SPECIES_RANGE -> Res.string.err_starter_species_range
        FoxErrorCode.STARTER_LEVEL_RANGE -> Res.string.err_starter_level_range
        FoxErrorCode.STARTER_ITEM_RANGE -> Res.string.err_starter_item_range
        FoxErrorCode.ROAMER_LEVEL_RANGE -> Res.string.err_roamer_level_range
        FoxErrorCode.STATIC_SPECIES_FROM_VARIABLE -> Res.string.err_static_species_from_variable
        FoxErrorCode.STATIC_COMMAND_GONE -> Res.string.err_static_command_gone
        FoxErrorCode.STATIC_ASSIGNMENT_GONE -> Res.string.err_static_assignment_gone
        FoxErrorCode.STATIC_LEVEL_GONE -> Res.string.err_static_level_gone
        FoxErrorCode.STATIC_LEVEL_ASSIGNMENT_GONE -> Res.string.err_static_level_assignment_gone
        FoxErrorCode.GROUND_NOT_BALL -> Res.string.err_ground_not_ball
        FoxErrorCode.GROUND_LAST_BALL -> Res.string.err_ground_last_ball
        FoxErrorCode.GROUND_TOO_MANY -> Res.string.err_ground_too_many
        FoxErrorCode.MART_NEEDS_EXPANSION -> Res.string.err_mart_needs_expansion
        FoxErrorCode.TRAINER_NONE_TO_COPY -> Res.string.err_trainer_none_to_copy
        FoxErrorCode.CLASS_NONE_TO_COPY -> Res.string.err_class_none_to_copy
        FoxErrorCode.CLASS_GENDER -> Res.string.err_class_gender
        FoxErrorCode.CLASS_PRIZE -> Res.string.err_class_prize
        FoxErrorCode.CLASS_MUSIC -> Res.string.err_class_music
        FoxErrorCode.CLASS_NEEDS_EXPANSION -> Res.string.err_class_needs_expansion
        FoxErrorCode.CLASS_MOST -> Res.string.err_class_most
        FoxErrorCode.MUSIC_NEEDS_EXPANSION -> Res.string.err_music_needs_expansion
        FoxErrorCode.PATCH_APPLIED -> Res.string.err_patch_applied
        FoxErrorCode.PATCH_NOT_APPLIED -> Res.string.err_patch_not_applied
        FoxErrorCode.PATCH_CANNOT_TURN_OFF -> Res.string.err_patch_cannot_turn_off
        FoxErrorCode.RULE_RANGE -> Res.string.err_rule_range
        FoxErrorCode.RULE_DISAGREES -> Res.string.err_rule_disagrees
    }
