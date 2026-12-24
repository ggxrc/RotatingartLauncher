package com.app.ralaunch.feature.steam.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal class TmlMods(private val mods: File, private val game: File) {
    private val enabledFile = mods.resolve("enabled.json")
    private val packs = mods.resolve("ModPacks")
    private val workshop = game.resolve("steamapps/workshop/content/1281930")

    fun installed(): List<String> {
        val files = mods.listFiles().orEmpty().asSequence() + workshop.walkTopDown()
        return files.filter { it.isFile && it.extension == "tmod" }
            .mapNotNull { runCatching { header(it).first }.getOrNull() }
            .distinct().sorted().toList()
    }

    fun enabled(): Set<String> = if (enabledFile.exists()) read(enabledFile) else emptySet()

    fun toggle(name: String, active: Boolean) {
        val current = enabled()
        write(enabledFile, if (active) current + name else current - name)
    }

    fun packs(): List<File> = packs.listFiles().orEmpty().filter {
        it.isFile && it.extension == "json" || it.resolve("Mods/enabled.json").isFile
    }.sortedBy { it.name }

    fun save(name: String) {
        require(name.matches(Regex("[\\p{L}\\p{N} _-]{1,64}")) && name.isNotBlank()) { "Nome inválido" }
        val file = packs.resolve("$name.json")
        check(!file.exists() && !packs.resolve(name).exists()) { "Modpack já existe" }
        write(file, enabled())
    }

    fun applyPack(pack: File) {
        val selection = read(if (pack.isDirectory) pack.resolve("Mods/enabled.json") else pack)
        val missing = selection - installed().toSet()
        check(missing.isEmpty()) { "Mods ausentes: ${missing.joinToString()}" }
        write(enabledFile, selection)
    }

    private fun read(file: File): Set<String> = Json.decodeFromString(file.readText().removePrefix("\uFEFF"))

    private fun write(file: File, names: Set<String>) {
        file.parentFile!!.mkdirs()
        val tmp = File.createTempFile("tml", ".tmp", file.parentFile)
        try {
            tmp.writeText(Json.encodeToString(names.sorted()))
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
    }

    fun install(folder: File, id: Long): String {
        require(id > 0)
        val log = game.resolve("tModLoader-Logs/client.log")
        val current = if (log.isFile) log.useLines { lines ->
            lines.take(30).firstOrNull { "Starting tModLoader" in it }
                ?.substringAfter('+')?.let(::version)
        } else null
        val candidates = folder.walkTopDown().filter { it.isFile && it.extension == "tmod" }
            .map { it to header(it) }.filter { current == null || it.second.second <= current }
        val (source, info) = candidates.maxByOrNull { it.second.second }
            ?: error("Nenhum .tmod compatível encontrado")
        val name = info.first
        val dest = mods.resolve("Workshop-$id.tmod")
        check(!dest.exists() || header(dest).first == name) { "Conflito com mod local" }
        check(dest.exists() || name !in installed()) { "$name já está instalado" }
        mods.mkdirs()
        val tmp = File.createTempFile("workshop", ".tmp", mods)
        try {
            source.copyTo(tmp, overwrite = true)
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
        return name
    }

    // BinaryReader strings use a 7-bit byte count. Only the header is needed.
    private fun header(file: File): Pair<String, Int> = RandomAccessFile(file, "r").use { input ->
        fun string(): String {
            val first = input.readUnsignedByte()
            val size = if (first < 128) first else (first and 127) + (input.readUnsignedByte() shl 7)
            require(size in 1..512)
            return ByteArray(size).also(input::readFully).toString(Charsets.UTF_8)
        }
        require(input.readInt() == 0x544D4F44)
        val build = version(string())
        input.skipBytes(20 + 256)
        require(Integer.reverseBytes(input.readInt()).toLong() == input.length() - input.filePointer)
        val name = string()
        require(name.matches(Regex("[A-Za-z0-9_]+")))
        name to build
    }

    private fun version(value: String): Int {
        val parts = value.split('.')
        return parts[0].toInt() * 100 + parts[1].toInt()
    }
}
