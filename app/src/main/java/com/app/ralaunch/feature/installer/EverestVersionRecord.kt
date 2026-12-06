package com.app.ralaunch.feature.installer

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Uma build do Everest identificada com segurança.
 *
 * `version` é o número da build (o Int que o Olympus usa: o que o Everest
 * registra em `log.txt` como `[Everest: <version>` e o que
 * `EverestVersionService` lê de `ral-olympus.json`).
 */
data class EverestBuild(
    val version: Int,
    val branch: String
)

/**
 * Lógica pura do registro da versão do Everest instalada.
 *
 * Formato real verificado na GitHub API (EverestAPI/Everest, 2026-12-05) e no
 * updater do Everest (maddie480.ovh/celeste/everest-versions): a tag é
 * `<branch>-1.<build>.0`, com branch em `stable` | `beta` | `dev` e `<build>`
 * igual ao número da build — ex.: `stable-1.6722.0` é a build 6722, a mesma
 * que o updater lista como `version: 6722, branch: "stable"`. O arquivo
 * baixado se chama `Everest-<tag>.zip`.
 *
 * Só aceita o que é determinável com segurança: qualquer outro formato
 * retorna null e nada é registrado — nunca se inventa número.
 *
 * O schema do `ral-olympus.json` aqui é o mesmo que
 * `EverestVersionService.OlympusState` lê (mesmos nomes de campo JSON),
 * para o Olympus enxergar o registro sem nenhuma mudança do lado dele.
 */
object EverestVersionRecord {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private val TAG_REGEX = Regex("""^(stable|beta|dev)-1\.(\d+)\.0$""")
    private val FILE_NAME_REGEX = Regex("""^Everest-(stable|beta|dev)-1\.(\d+)\.0\.zip$""", RegexOption.IGNORE_CASE)

    const val STATE_FILE_NAME = "ral-olympus.json"

    @Serializable
    data class OlympusStateRecord(
        val everestVersion: Int? = null,
        val everestBranch: String? = null,
        val installedAt: Long = 0L
    )

    /**
     * Converte a tag de release do Everest (`stable-1.6722.0`) na build.
     * Null para qualquer formato fora do verificado.
     */
    fun parseTag(tag: String?): EverestBuild? {
        val match = tag?.let { TAG_REGEX.matchEntire(it) } ?: return null
        val version = match.groupValues[2].toIntOrNull() ?: return null
        return EverestBuild(version = version, branch = match.groupValues[1])
    }

    /**
     * Converte o nome do arquivo do mod loader (`Everest-stable-1.6722.0.zip`)
     * na build. Aceita caminho completo (usa só o nome do arquivo).
     * Null para qualquer formato fora do verificado.
     */
    fun parseFileName(fileName: String?): EverestBuild? {
        val name = fileName?.let { File(it).name } ?: return null
        val match = FILE_NAME_REGEX.matchEntire(name) ?: return null
        val version = match.groupValues[2].toIntOrNull() ?: return null
        return EverestBuild(version = version, branch = match.groupValues[1].lowercase())
    }

    /** Serializa o registro no mesmo formato que o Olympus escreve e lê. */
    fun encodeState(build: EverestBuild, installedAt: Long): String =
        json.encodeToString(
            OlympusStateRecord(
                everestVersion = build.version,
                everestBranch = build.branch,
                installedAt = installedAt
            )
        )

    /** Lê um `ral-olympus.json`. Null quando o texto não é um registro válido. */
    fun decodeState(text: String?): EverestBuild? {
        if (text.isNullOrBlank()) return null
        val state = runCatching { json.decodeFromString<OlympusStateRecord>(text) }.getOrNull()
            ?: return null
        val version = state.everestVersion ?: return null
        return EverestBuild(version = version, branch = state.everestBranch ?: "stable")
    }

    /**
     * Decide se o registro da [build] deve ser escrito por cima do registro
     * já existente ([existingText], null quando não há arquivo).
     *
     * Nunca sobrescreve um registro com versão maior ou igual, nem um
     * registro existente que não dá para decodificar (conteúdo desconhecido
     * é preservado).
     */
    fun shouldRecord(existingText: String?, build: EverestBuild): Boolean {
        if (existingText == null) return true
        val existing = decodeState(existingText) ?: return false
        return build.version > existing.version
    }

    /**
     * O texto a escrever em `ral-olympus.json`, ou null quando o registro
     * existente deve ser preservado.
     */
    fun stateTextToWrite(existingText: String?, build: EverestBuild, installedAt: Long): String? =
        if (shouldRecord(existingText, build)) encodeState(build, installedAt) else null
}
