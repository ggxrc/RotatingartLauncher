package com.app.ralaunch.feature.steam.data

import com.app.ralaunch.feature.steam.data.download.SteamDepotEngine
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.*
import `in`.dragonbra.javasteam.rpc.service.PublishedFile
import `in`.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeout
import java.io.File

internal data class WorkshopMod(val id: Long, val title: String, val manifest: Long, val account: Long)

class SteamWorkshop(
    private val session: SteamSession,
    private val sync: SteamAutoSyncCoordinator,
    private val downloader: SteamGameDownloader
) {
    private val manifests = android.util.LruCache<Long, WorkshopMod>(512)

    private fun rememberFiles(files: List<PublishedFileDetails>, account: Long) {
        for (file in files) {
            if (file.consumerAppid == APP_ID && !file.banned && file.hcontentFile != 0L) {
                manifests.put(file.publishedfileid, WorkshopMod(file.publishedfileid, file.title, file.hcontentFile, account))
            }
        }
    }

    internal suspend fun resolveMod(id: Long, account: Long): WorkshopMod {
        manifests.get(id)?.takeIf { it.account == account }?.let { return it }
        val file = retrySteamRead {
            details(service(account), listOf(id)).publishedfiledetailsList.single()
        }
        require(file.publishedfileid == id && file.consumerAppid == APP_ID && !file.banned)
        return WorkshopMod(id, file.title, file.hcontentFile, account)
    }

    internal suspend fun service(account: Long? = null): PublishedFile {
        check(sync.ensureLoggedIn()) { "Conecte a conta Steam em Configurações → Conexões." }
        check(account == null || account == session.accountId) { "Conta alterada. Atualize a lista." }
        return checkNotNull(session.client?.getHandler(SteamUnifiedMessages::class.java)).createService<PublishedFile>()
    }

    internal suspend fun query(
        api: PublishedFile, search: String, page: Int, size: Int, sort: Int, tags: List<String>,
        cursor: String = "", internalName: String = "", days: Int = 7
    ): CPublishedFile_QueryFiles_Response {
        val request = CPublishedFile_QueryFiles_Request.newBuilder()
            .setAppid(APP_ID).setCreatorAppid(APP_ID).setFiletype(0)
            .setQueryType(sort).setSearchText(search).setDays(days)
            .setReturnDetails(true).setReturnChildren(true).setReturnTags(true)
            .setReturnKvTags(true).setReturnMetadata(true).setReturnVoteData(true)
            .setReturnShortDescription(true).setNumperpage(size)
        if (cursor.isEmpty()) request.setPage(page) else request.setCursor(cursor)
        tags.forEach { request.addRequiredtags(it) }
        if (internalName.isNotBlank()) {
            request.addRequiredKvTagsBuilder().setKey("name").setValue(internalName)
        }
        val account = session.accountId
        val result = retrySteamRead { api.queryFiles(request.build()).await() }
        check(result.result == EResult.OK) { "Steam: ${result.result}" }
        return result.body.build().also { rememberFiles(it.publishedfiledetailsList, account) }
    }

    internal suspend fun subscriptions(api: PublishedFile, page: Int): CPublishedFile_GetUserFiles_Response {
        val request = CPublishedFile_GetUserFiles_Request.newBuilder()
            .setSteamid(session.steamId64).setAppid(APP_ID)
            .setType("mysubscriptions").setPage(page).setNumperpage(PAGE_SIZE).build()
        val result = api.getUserFiles(request).await()
        check(result.result == EResult.OK) { "Steam: ${result.result}" }
        return result.body.build()
    }

    internal suspend fun details(api: PublishedFile, ids: List<Long>): CPublishedFile_GetDetails_Response {
        require(ids.size in 1..100 && ids.all { it > 0 })
        val request = CPublishedFile_GetDetails_Request.newBuilder().setAppid(APP_ID)
            .addAllPublishedfileids(ids).setIncludechildren(true).setIncludekvtags(true)
            .setIncludemetadata(true).setIncludevotes(true).setIncludetags(true).setShortDescription(true)
        val result = api.getDetails(request.build()).await()
        check(result.result == EResult.OK) { "Steam: ${result.result}" }
        return result.body.build()
    }

    internal suspend fun list(
        search: String?, page: Int, sort: Int?, tags: List<String>
    ): List<WorkshopMod> = withTimeout(45_000) {
        val api = service()
        val account = session.accountId
        val files = if (search == null) {
            subscriptions(api, page).publishedfiledetailsList
        } else {
            query(api, search, page, PAGE_SIZE, sort ?: if (search.isBlank()) 1 else 12, tags)
                .publishedfiledetailsList
        }
        files.filter { it.consumerAppid == APP_ID && it.publishedfileid > 0 && !it.banned }
            .map { WorkshopMod(it.publishedfileid, it.title, it.hcontentFile, account) }
    }

    internal fun canSync(): Boolean = sync.hasSavedSession()

    internal suspend fun syncSubscribed(local: TmlMods, status: (String, Float) -> Unit) {
        val api = service()
        val account = session.accountId
        val items = linkedMapOf<Long, WorkshopMod>()
        var page = 1
        var fetched = 0
        do {
            val response = withTimeout(45_000) { retrySteamRead { subscriptions(api, page++) } }
            check(session.accountId == account)
            val files = response.publishedfiledetailsList
            for (file in files) {
                if (file.consumerAppid == APP_ID && !file.banned && file.publishedfileid > 0) {
                    items[file.publishedfileid] = WorkshopMod(file.publishedfileid, file.title, file.hcontentFile, account)
                }
            }
            fetched += files.size
            check(files.isNotEmpty() || fetched >= response.total) { "Lista de inscrições incompleta" }
        } while (fetched < response.total)
        val failures = mutableListOf<String>()
        for ((index, mod) in items.values.withIndex()) {
            currentCoroutineContext().ensureActive()
            check(session.accountId == account)
            try {
                status("${index + 1}/${items.size} · ${mod.title}", 0f)
                install(local, mod) { status("${index + 1}/${items.size} · ${mod.title}", it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += "${mod.title}: ${e.message}"
            }
        }
        check(failures.isEmpty()) { "Falha em ${failures.size} mod(s): ${failures.joinToString("; ")}" }
    }

    internal suspend fun install(local: TmlMods, mod: WorkshopMod, progress: (Float) -> Unit) {
        service(mod.account)
        if (local.isWorkshopCurrent(mod.id, mod.manifest)) return
        val folder = local.workshopStaging(mod.id)
        download(mod, folder, progress)
        local.installWorkshop(folder, mod.id, mod.manifest)
    }

    internal suspend fun subscribe(mod: WorkshopMod, subscribe: Boolean) = withTimeout(45_000) {
        val api = service(mod.account)
        val result = if (subscribe) {
            api.subscribe(CPublishedFile_Subscribe_Request.newBuilder()
                .setAppid(APP_ID).setPublishedfileid(mod.id).setIncludeDependencies(true).build()).await().result
        } else {
            api.unsubscribe(CPublishedFile_Unsubscribe_Request.newBuilder()
                .setAppid(APP_ID).setPublishedfileid(mod.id).build()).await().result
        }
        check(result == EResult.OK) { "Steam: $result" }
    }

    internal suspend fun download(mod: WorkshopMod, target: File, progress: (Float) -> Unit) {
        retrySteamRead {
            service(mod.account)
            val engine = SteamDepotEngine(checkNotNull(session.client), session.licenses, downloader.effort)
            engine.downloadApp(
                APP_ID, target, "public", "windows", "64", "english", true, mod.title,
                onActivity = {}, workshopManifest = mod.manifest,
                onProgress = { _, fraction, _ -> progress(fraction) }
            )
        }
    }

    companion object {
        const val APP_ID = 1281930
        const val PAGE_SIZE = 30
    }
}

// A timed-out JavaSteam job cancels its future while the caller can still be active.
internal suspend fun <T> retrySteamRead(read: suspend () -> T): T {
    repeat(2) { attempt ->
        try {
            return read()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            delay(500L shl attempt)
        }
    }
    try {
        return read()
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        throw java.io.IOException("A Steam não respondeu após três tentativas.", e)
    }
}
