package com.app.ralaunch.feature.steam.data

import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files

fun main() {
    val root = Files.createTempDirectory("tml-check").toFile()
    try {
        val mods = root.resolve("Mods")
        val store = TmlMods(mods, root)
        fun fixture(version: String, name: String): File {
            val file = root.resolve("download/$version/Test.tmod")
            file.parentFile.mkdirs()
            DataOutputStream(file.outputStream()).use {
                it.writeBytes("TMOD")
                it.writeByte(version.length)
                it.writeBytes(version)
                it.write(ByteArray(276))
                it.writeInt(Integer.reverseBytes(1 + name.length))
                it.writeByte(name.length)
                it.writeBytes(name)
            }
            return file
        }
        root.resolve("tModLoader-Logs").mkdirs()
        root.resolve("tModLoader-Logs/client.log").writeText("Starting tModLoader client 1.4.4+2026.10.3.1")
        fixture("2026.11", "Future")
        fixture("2026.9", "Example")
        check(store.install(root.resolve("download"), 123) == "Example")
        check(store.installed() == listOf("Example") && store.enabled().isEmpty())
        store.toggle("Example", true)
        store.save("Pack 1")
        check(runCatching { store.save("../escape") }.isFailure)
        check(runCatching { store.save("Pack 1") }.isFailure)
        store.toggle("Example", false)
        check(store.enabled().isEmpty())
        store.applyPack(store.packs().single())
        check(store.enabled() == setOf("Example"))
        val enabled = mods.resolve("enabled.json")
        enabled.writeText("invalid")
        check(runCatching { store.toggle("Example", false) }.isFailure && enabled.readText() == "invalid")
        val staged = store.workshopStaging(123)
        staged.mkdirs()
        fixture("2026.9", "Example").copyTo(staged.resolve("Example.tmod"))
        staged.resolve("workshop.json").writeText("{}")
        store.installWorkshop(staged, 123, 456)
        check(store.isWorkshopCurrent(123, 456))
        check(!store.isWorkshopCurrent(123, 457))
        check(!mods.resolve("Workshop-123.tmod").exists())
        check(store.installed() == listOf("Example"))
        println("TmlMods OK")
    } finally {
        root.deleteRecursively()
    }
}
