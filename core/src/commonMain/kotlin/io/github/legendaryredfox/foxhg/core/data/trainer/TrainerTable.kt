package io.github.legendaryredfox.foxhg.core.data.trainer

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.foxErr
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.project.RomProject

/** Every trainer: header NARC (`a/0/5/5`) and party NARC (`a/0/5/6`) read together, written back together. */
class TrainerTable(val trainers: List<Trainer>, private val headerNames: ByteArray, private val partyNames: ByteArray) {

    fun with(index: Int, trainer: Trainer): TrainerTable =
        TrainerTable(trainers.toMutableList().also { it[index] = trainer }, headerNames, partyNames)

    fun withAll(newTrainers: List<Trainer>): TrainerTable = TrainerTable(newTrainers, headerNames, partyNames)

    fun save(project: RomProject): FoxResult<Unit> {
        val headers = Narc(trainers.map { it.header.toBytes() }, headerNames).toBytes()
        val parties = Narc(trainers.map { it.partyBytes() }, partyNames).toBytes()
        return project.atomically {
            (project.write(project.layout.trainerData, headers) as? FoxResult.Err)?.let { return@atomically it }
            project.write(project.layout.trainerParties, parties)
        }
    }

    companion object {
        fun load(project: RomProject): FoxResult<TrainerTable> = read(project) { path -> project.read(path) }

        /** The table as the ROM originally has it, ignoring the project's edits. */
        fun original(project: RomProject): List<Trainer> =
            (read(project) { path -> project.rom.read(path) } as? FoxResult.Ok)?.value?.trainers ?: emptyList()

        private fun read(project: RomProject, bytesOf: (String) -> ByteArray?): FoxResult<TrainerTable> {
            val headers = narc(project.layout.trainerData, bytesOf) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, project.layout.trainerData)
            val parties = narc(project.layout.trainerParties, bytesOf) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, project.layout.trainerParties)
            if (headers.files.size != parties.files.size) {
                return FoxResult.Err("${headers.files.size} trainer headers but ${parties.files.size} parties")
            }
            val trainers = ArrayList<Trainer>(headers.files.size)
            for (i in headers.files.indices) {
                when (val t = Trainer.parse(headers.files[i], parties.files[i])) {
                    is FoxResult.Ok -> trainers += t.value
                    is FoxResult.Err -> return FoxResult.Err("Trainer $i: ${t.message}")
                }
            }
            return FoxResult.Ok(TrainerTable(trainers, headers.nameTable, parties.nameTable))
        }

        private fun narc(path: String, bytesOf: (String) -> ByteArray?): Narc? =
            bytesOf(path)?.let { (Narc.parse(it) as? FoxResult.Ok)?.value }
    }
}
