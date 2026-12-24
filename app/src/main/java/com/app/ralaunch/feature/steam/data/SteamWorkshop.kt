package com.app.ralaunch.feature.steam.data

import com.app.ralaunch.feature.steam.data.download.SteamDepotEngine
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.*
import `in`.dragonbra.javasteam.rpc.service.PublishedFile
import `in`.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeout
import java.io.File

internal data class WorkshopMod(val id: Long, val title: String, val manifest: Long, val account: Long)

internal class SteamWorkshop(
    private val session: SteamSession,
    private val sync: SteamAutoSyncCoordinator,
    private val downloader: SteamGameDownloader
) {
    private suspend fun service(account: Long? = null): PublishedFile {
        check(sync.ensureLoggedIn()) { "Conecte a conta Steam em Configurações → Conexões." }
        check(account == null || account == session.accountId) { "Conta alterada. Atualize a lista." }
        return checkNotNull(session.client?.getHandler(SteamUnifiedMessages::class.java)).createService<PublishedFile>()
    }

    suspend fun list(search: String?, page: Int): List<WorkshopMod> = withTimeout(45_000) {
        val api = service()
        val account = session.accountId
        val files = if (search == null) {
            val request = CPublishedFile_GetUserFiles_Request.newBuilder()
                .setSteamid(session.steamId64).setAppid(APP_ID)
                .setType("subscribed").setPage(page).setNumperpage(PAGE_SIZE).build()
            val result = api.getUserFiles(request).await()
            check(result.result == EResult.OK) { "Steam: ${result.result}" }
            result.body.publishedfiledetailsList
        } else {
            val request = CPublishedFile_QueryFiles_Request.newBuilder()
                .setAppid(APP_ID).setCreatorAppid(APP_ID).setFiletype(0)
                .setQueryType(if (search.isBlank()) 1 else 12).setSearchText(search)
                .setReturnDetails(true).setPage(page).setNumperpage(PAGE_SIZE).build()
            val result = api.queryFiles(request).await()
            check(result.result == EResult.OK) { "Steam: ${result.result}" }
            result.body.publishedfiledetailsList
        }
        files.filter { it.consumerAppid == APP_ID && it.publishedfileid > 0 && !it.banned }
            .map { WorkshopMod(it.publishedfileid, it.title, it.hcontentFile, account) }
    }

    suspend fun subscribe(mod: WorkshopMod, subscribe: Boolean) = withTimeout(45_000) {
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

    suspend fun download(mod: WorkshopMod, target: File, progress: (Float) -> Unit) {
        service(mod.account)
        val engine = SteamDepotEngine(checkNotNull(session.client), session.licenses, downloader.effort)
        engine.downloadApp(
            APP_ID, target, "public", "windows", "64", "english", true, mod.title,
            onActivity = {}, workshopManifest = mod.manifest,
            onProgress = { _, fraction, _ -> progress(fraction) }
        )
    }

    companion object {
        const val APP_ID = 1281930
        const val PAGE_SIZE = 30
    }
}
