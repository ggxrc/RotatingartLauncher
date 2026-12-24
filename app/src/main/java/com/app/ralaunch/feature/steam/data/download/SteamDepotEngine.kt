package com.app.ralaunch.feature.steam.data.download

import android.os.Process
import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import `in`.dragonbra.javasteam.steam.steamclient.SteamClient
import `in`.dragonbra.javasteam.types.ChunkData
import `in`.dragonbra.javasteam.types.DepotManifest
import `in`.dragonbra.javasteam.types.FileData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.coroutineContext
import com.app.ralaunch.feature.steam.model.SteamDownloadEffort
import com.app.ralaunch.feature.steam.model.SteamDownloadMetrics
import com.app.ralaunch.feature.steam.model.SteamEffortProfile
import com.app.ralaunch.feature.steam.model.resolveProfile

/**
 * High-throughput SteamPipe depot download engine built from scratch.
 * Supports live effort-tier scaling without cancellation, adaptive multi-host
 * striped HTTP/2 downloads, speculative hedged retries, hardware AES-256 +
 * pooled Zstd/LZMA decompression, lock-free positional disk writes, and
 * full real-time telemetry.
 */
internal class SteamDepotEngine(
    steamClient: SteamClient,
    licenses: List<License>,
    private val effortFlow: StateFlow<SteamDownloadEffort>,
    private val cores: Int = Runtime.getRuntime().availableProcessors(),
    private val maxHeapBytes: Long = Runtime.getRuntime().maxMemory()
) {
    private val metadata = SteamDepotMetadata(steamClient, licenses)

    private class TargetFileState(
        val file: File,
        val executable: Boolean,
        val directSingleChunk: Boolean,
        remainingCount: Int
    ) {
        val remainingChunks = AtomicInteger(remainingCount)
    }

    private class ChunkTarget(
        val fileState: TargetFileState,
        val offset: Long
    )

    private class ChunkTask(
        val chunk: ChunkData,
        val chunkIdHex: String,
        val targets: List<ChunkTarget>
    )

    private class DepotPlan(
        val depot: ResolvedDepot,
        val keySpec: SecretKeySpec,
        val oldManifest: DepotManifest?,
        val newManifest: DepotManifest,
        val files: List<FileData>,
        val allFileNames: Set<String>
    )

    suspend fun downloadApp(
        appId: Int,
        targetDir: File,
        branch: String,
        os: String,
        arch: String,
        language: String,
        verify: Boolean,
        gameName: String,
        onActivity: () -> Unit,
        workshopManifest: Long? = null,
        onProgress: (status: String, percent: Float, metrics: SteamDownloadMetrics) -> Unit
    ): Unit = coroutineScope {
        targetDir.mkdirs()
        val configDir = File(targetDir, SteamDepotMetadata.CONFIG_DIR)
        val stagingDir = File(configDir, "staging")

        val initialEffort = effortFlow.value
        val initialProfile = initialEffort.resolveProfile(cores, maxHeapBytes)
        val currentEffortRef = AtomicReference(initialEffort)
        val currentProfileRef = AtomicReference(initialProfile)

        val networkGate = DynamicPermitPool(initialProfile.maxConcurrentRequests)
        val decompressGate = DynamicPermitPool(initialProfile.decompressWorkers)
        val writeGate = DynamicPermitPool(initialProfile.diskWriteWorkers)
        val byteBudget = DynamicByteBudget(initialProfile.memoryBudgetBytes)
        val bytePool = ByteArrayPool(initialProfile.memoryBudgetBytes / 2L)
        val channelPool = SteamFileChannelPool(initialProfile.openFileChannelCache)
        val chunkProcessor = SteamChunkProcessor()
        val httpPool = SteamCdnHttpPool()
        val rateTracker = SlidingRateTracker()

        val maxDecompressThreads = (cores.coerceAtLeast(1) * 2).coerceIn(4, 16)
        val decompressExecutor = newExecutor("steam-decomp", maxDecompressThreads)
        val diskExecutor = newExecutor("steam-disk", 24)
        val decompressDispatcher = decompressExecutor.asCoroutineDispatcher()
        val diskDispatcher = diskExecutor.asCoroutineDispatcher()

        val downloadedBytes = AtomicLong(0L)
        val totalBytes = AtomicLong(0L)
        val completedFiles = AtomicInteger(0)
        val totalFiles = AtomicInteger(0)
        val statusText = AtomicReference("Preparing")
        val activeServerPool = AtomicReference<SteamCdnServerPool?>(null)

        fun buildMetrics(): SteamDownloadMetrics {
            val now = System.currentTimeMillis()
            val dl = downloadedBytes.get()
            val tot = totalBytes.get()
            val cf = completedFiles.get()
            val tf = totalFiles.get()
            val snap = rateTracker.snapshot(now, dl, tot, cf, tf)
            return SteamDownloadMetrics(
                downloadedBytes = dl,
                totalBytes = tot,
                completedFiles = cf,
                totalFiles = tf,
                bytesPerSecond = snap.bytesPerSecond,
                filesPerSecond = snap.filesPerSecond,
                etaSeconds = snap.etaSeconds,
                activeRequests = networkGate.activeCount,
                activeHosts = activeServerPool.get()?.activeHostCount() ?: 0,
                effort = currentEffortRef.get()
            )
        }

        fun emitStatus(text: String) {
            onActivity()
            statusText.set(text)
            val tot = totalBytes.get()
            val pct = if (tot > 0L) (downloadedBytes.get().toFloat() / tot.toFloat()).coerceIn(0f, 1f) else 0f
            onProgress(text, pct, buildMetrics())
        }

        val workerSpawnCallback = AtomicReference<((Int) -> Unit)?>(null)
        val effortJob = launch {
            effortFlow.collect { newEffort ->
                val profile = newEffort.resolveProfile(cores, maxHeapBytes)
                currentEffortRef.set(newEffort)
                currentProfileRef.set(profile)
                networkGate.setLimit(profile.maxConcurrentRequests)
                decompressGate.setLimit(profile.decompressWorkers)
                writeGate.setLimit(profile.diskWriteWorkers)
                byteBudget.setMaxBytes(profile.memoryBudgetBytes)
                bytePool.setMaxPoolBytes(profile.memoryBudgetBytes / 2L)
                channelPool.setMaxOpenFiles(profile.openFileChannelCache)
                workerSpawnCallback.get()?.invoke(profile.maxConcurrentRequests)
            }
        }

        val tickerJob = launch {
            while (isActive) {
                delay(TELEMETRY_INTERVAL_MS)
                val tot = totalBytes.get()
                val pct = if (tot > 0L) (downloadedBytes.get().toFloat() / tot.toFloat()).coerceIn(0f, 1f) else 0f
                onProgress(statusText.get(), pct, buildMetrics())
            }
        }

        try {
            emitStatus("Fetching app info for $gameName")
            val resolvedDepots = if (workshopManifest != null) {
                listOf(metadata.resolveWorkshop(appId, workshopManifest))
            } else {
                metadata.resolveDepots(appId, branch, os, arch, language)
            }

            emitStatus("Finding fastest Steam CDN servers")
            val servers = metadata.fetchServers(this, maxNumServers = 64)
            val serverPool = SteamCdnServerPool(servers, appId)
            activeServerPool.set(serverPool)

            // Load/download manifests for all depots first.
            val rawPlans = mutableListOf<DepotPlan>()
            val allFileNamesAllDepots = HashSet<String>()
            for (depot in resolvedDepots) {
                ensureActive()
                val (oldManifest, newManifest) = metadata.loadOrDownloadManifest(
                    depot = depot,
                    configDir = configDir,
                    serverPool = serverPool,
                    httpPool = httpPool,
                    scope = this,
                    onStatus = ::emitStatus
                )
                if (workshopManifest != null) {
                    val root = targetDir.canonicalFile
                    for (entry in newManifest.files) {
                        val path = File(root, entry.fileName).canonicalFile
                        require(path.startsWith(root) && path != root && !path.startsWith(configDir.canonicalFile)) {
                            "Invalid Workshop path"
                        }
                    }
                }
                val fileNames = newManifest.files.mapTo(HashSet(newManifest.files.size)) { it.fileName }
                allFileNamesAllDepots.addAll(fileNames)
                rawPlans.add(
                    DepotPlan(
                        depot = depot,
                        keySpec = SecretKeySpec(depot.depotKey, "AES"),
                        oldManifest = oldManifest,
                        newManifest = newManifest,
                        files = newManifest.files.toMutableList(),
                        allFileNames = fileNames
                    )
                )
            }

            // De-duplicate files across depots (last depot wins).
            val claimed = HashSet<String>()
            val finalPlans = ArrayList<DepotPlan>(rawPlans.size)
            for (i in rawPlans.indices.reversed()) {
                val plan = rawPlans[i]
                val filtered = plan.files.filter { it.fileName !in claimed }
                claimed.addAll(plan.allFileNames)
                finalPlans.add(
                    DepotPlan(
                        depot = plan.depot,
                        keySpec = plan.keySpec,
                        oldManifest = plan.oldManifest,
                        newManifest = plan.newManifest,
                        files = filtered,
                        allFileNames = plan.allFileNames
                    )
                )
            }
            finalPlans.reverse()

            // Compute totals & create all unique directories once.
            if (stagingDir.exists()) stagingDir.deleteRecursively()
            val createdDirs = HashSet<File>()
            var totalSizeAcc = 0L
            var totalFilesAcc = 0
            for (plan in finalPlans) {
                for (f in plan.files) {
                    val dest = File(targetDir, f.fileName)
                    if (f.flags.contains(EDepotFileFlag.Directory)) {
                        if (createdDirs.add(dest)) dest.mkdirs()
                    } else {
                        val parent = dest.parentFile
                        if (parent != null && createdDirs.add(parent)) parent.mkdirs()
                        totalSizeAcc += f.totalSize
                        totalFilesAcc++
                    }
                }
            }
            totalBytes.set(totalSizeAcc)
            totalFiles.set(totalFilesAcc)

            for (plan in finalPlans) {
                ensureActive()
                downloadDepotPlan(
                    plan = plan,
                    targetDir = targetDir,
                    configDir = configDir,
                    stagingDir = stagingDir,
                    allFileNamesAllDepots = allFileNamesAllDepots,
                    verify = verify,
                    serverPool = serverPool,
                    httpPool = httpPool,
                    chunkProcessor = chunkProcessor,
                    channelPool = channelPool,
                    bytePool = bytePool,
                    byteBudget = byteBudget,
                    networkGate = networkGate,
                    decompressGate = decompressGate,
                    writeGate = writeGate,
                    decompressDispatcher = decompressDispatcher,
                    diskDispatcher = diskDispatcher,
                    rateTracker = rateTracker,
                    downloadedBytes = downloadedBytes,
                    completedFiles = completedFiles,
                    profileProvider = { currentProfileRef.get() },
                    onActivity = onActivity,
                    emitStatus = ::emitStatus,
                    registerWorkerSpawner = { workerSpawnCallback.set(it) }
                )
                workerSpawnCallback.set(null)
            }

            if (stagingDir.exists()) stagingDir.deleteRecursively()
            emitStatus("Download complete")
        } finally {
            workerSpawnCallback.set(null)
            tickerJob.cancel()
            effortJob.cancel()
            channelPool.close()
            chunkProcessor.close()
            httpPool.close()
            bytePool.clear()
            decompressExecutor.shutdownNow()
            diskExecutor.shutdownNow()
        }
    }

    @Suppress("LongParameterList")
    private suspend fun downloadDepotPlan(
        plan: DepotPlan,
        targetDir: File,
        configDir: File,
        stagingDir: File,
        allFileNamesAllDepots: Set<String>,
        verify: Boolean,
        serverPool: SteamCdnServerPool,
        httpPool: SteamCdnHttpPool,
        chunkProcessor: SteamChunkProcessor,
        channelPool: SteamFileChannelPool,
        bytePool: ByteArrayPool,
        byteBudget: DynamicByteBudget,
        networkGate: DynamicPermitPool,
        decompressGate: DynamicPermitPool,
        writeGate: DynamicPermitPool,
        decompressDispatcher: kotlinx.coroutines.CoroutineDispatcher,
        diskDispatcher: kotlinx.coroutines.CoroutineDispatcher,
        rateTracker: SlidingRateTracker,
        downloadedBytes: AtomicLong,
        completedFiles: AtomicInteger,
        profileProvider: () -> SteamEffortProfile,
        onActivity: () -> Unit,
        emitStatus: (String) -> Unit,
        registerWorkerSpawner: ((Int) -> Unit) -> Unit
    ) = coroutineScope {
        val regularFiles = plan.files.filter { !it.flags.contains(EDepotFileFlag.Directory) }
        val initialCompletedFiles = completedFiles.get()
        val initialDownloadedBytes = downloadedBytes.get()
        val oldFilesByName = plan.oldManifest?.files?.associateBy { it.fileName } ?: emptyMap()

        // Mark incomplete before touching disk so interrupted runs always re-validate.
        metadata.markDepotIncomplete(configDir, plan.depot.depotId)

        emitStatus("Preparing depot ${plan.depot.depotId}: ${regularFiles.size} files")

        // Pre-scan & validate existing files in parallel.
        val prepareResults = regularFiles.chunked(256).flatMap { batch ->
            batch.map { fileData ->
                async(decompressDispatcher) {
                    prepareFile(
                        fileData = fileData,
                        oldFile = oldFilesByName[fileData.fileName],
                        targetDir = targetDir,
                        stagingDir = stagingDir,
                        verify = verify
                    )
                }
            }.awaitAll()
        }

        // Build deduplicated chunk task list.
        val chunkMap = LinkedHashMap<String, Pair<ChunkData, MutableList<ChunkTarget>>>()
        var preValidatedBytes = 0L
        var preValidatedFiles = 0
        for (res in prepareResults) {
            preValidatedBytes += res.alreadyValidBytes
            if (res.neededChunks.isEmpty()) {
                preValidatedFiles++
                continue
            }
            val fileState = TargetFileState(
                file = res.file,
                executable = res.executable,
                directSingleChunk = res.directSingleChunk,
                remainingCount = res.neededChunks.size
            )
            for (chunk in res.neededChunks) {
                val idBytes = chunk.chunkID ?: throw IOException("Missing chunk ID in ${res.file.name}")
                val idHex = SteamChunkProcessor.bytesToHex(idBytes)
                val entry = chunkMap.getOrPut(idHex) { chunk to ArrayList(1) }
                entry.second.add(ChunkTarget(fileState, chunk.offset))
            }
        }
        if (preValidatedBytes > 0L) downloadedBytes.addAndGet(preValidatedBytes)
        if (preValidatedFiles > 0) completedFiles.addAndGet(preValidatedFiles)

        val allTasks = chunkMap.entries.map { (idHex, pair) -> ChunkTask(pair.first, idHex, pair.second) }

        if (allTasks.isNotEmpty()) {
            // Schedule multi-chunk tasks first (largest first) to avoid tail stragglers.
            val ordered = allTasks.sortedWith(
                compareByDescending<ChunkTask> { it.targets.any { t -> !t.fileState.directSingleChunk } }
                    .thenByDescending { it.chunk.compressedLength }
            )

            val taskChannel = Channel<ChunkTask>(Channel.UNLIMITED)
            for (task in ordered) taskChannel.trySend(task)
            taskChannel.close()

            val workerJob = SupervisorJob(coroutineContext[kotlinx.coroutines.Job])
            val workerScope = CoroutineScope(coroutineContext + workerJob)
            val spawnedWorkers = AtomicInteger(0)
            val completion = CompletableDeferred<Unit>()
            val pendingTasks = AtomicInteger(ordered.size)

            fun spawnWorkersUpTo(targetCount: Int) {
                val capped = targetCount.coerceIn(1, 256)
                while (true) {
                    val current = spawnedWorkers.get()
                    if (current >= capped) return
                    if (!spawnedWorkers.compareAndSet(current, current + 1)) continue
                    workerScope.launch(Dispatchers.IO) {
                        try {
                            for (task in taskChannel) {
                                ensureActive()
                                processChunkTask(
                                    task = task,
                                    depot = plan.depot,
                                    keySpec = plan.keySpec,
                                    serverPool = serverPool,
                                    httpPool = httpPool,
                                    chunkProcessor = chunkProcessor,
                                    channelPool = channelPool,
                                    bytePool = bytePool,
                                    byteBudget = byteBudget,
                                    networkGate = networkGate,
                                    decompressGate = decompressGate,
                                    writeGate = writeGate,
                                    decompressDispatcher = decompressDispatcher,
                                    diskDispatcher = diskDispatcher,
                                    rateTracker = rateTracker,
                                    downloadedBytes = downloadedBytes,
                                    completedFiles = completedFiles,
                                    profileProvider = profileProvider,
                                    scope = workerScope,
                                    onActivity = onActivity
                                )
                                if (pendingTasks.decrementAndGet() == 0) completion.complete(Unit)
                            }
                        } catch (e: CancellationException) {
                            // Cancellation of an individual request must never silently lose a chunk.
                            completion.completeExceptionally(IOException("Chunk worker cancelled", e))
                            throw e
                        } catch (t: Throwable) {
                            completion.completeExceptionally(t)
                        }
                    }
                }
            }

            emitStatus("Downloading depot ${plan.depot.depotId}")
            spawnWorkersUpTo(profileProvider().maxConcurrentRequests)
            registerWorkerSpawner { limit -> spawnWorkersUpTo(limit) }

            try {
                // Await actual work completion, including workers added when effort changes.
                completion.await()
            } finally {
                workerJob.cancelAndJoin()
            }
        }

        val expectedBytes = regularFiles.sumOf { it.totalSize }
        val actualBytes = downloadedBytes.get() - initialDownloadedBytes
        val actualFiles = completedFiles.get() - initialCompletedFiles
        requireCompleteDepot(plan.depot.depotId, actualFiles, regularFiles.size, actualBytes, expectedBytes)

        // Delete files removed between oldManifest and newManifest (never touch mods/Everest).
        if (plan.oldManifest != null) {
            for (oldFile in plan.oldManifest.files) {
                if (oldFile.fileName in allFileNamesAllDepots) continue
                val victim = File(targetDir, oldFile.fileName)
                if (victim.exists()) victim.delete()
            }
        }

        metadata.markDepotInstalled(configDir, plan.depot.depotId, plan.depot.manifestId)
    }

    private class PreparedFile(
        val file: File,
        val executable: Boolean,
        val directSingleChunk: Boolean,
        val alreadyValidBytes: Long,
        val neededChunks: List<ChunkData>
    )

    private fun prepareFile(
        fileData: FileData,
        oldFile: FileData?,
        targetDir: File,
        stagingDir: File,
        verify: Boolean
    ): PreparedFile {
        val file = File(targetDir, fileData.fileName)
        val executable = fileData.flags.contains(EDepotFileFlag.Executable)

        if (!file.exists()) {
            if (fileData.chunks.isEmpty()) {
                file.createNewFile()
                if (executable) file.setExecutable(true)
                return PreparedFile(file, executable, directSingleChunk = false, alreadyValidBytes = 0L, neededChunks = emptyList())
            }
            if (fileData.chunks.size == 1 && fileData.chunks[0].offset == 0L) {
                return PreparedFile(file, executable, directSingleChunk = true, alreadyValidBytes = 0L, neededChunks = fileData.chunks)
            }
            RandomAccessFile(file, "rw").use { it.setLength(fileData.totalSize) }
            return PreparedFile(file, executable, directSingleChunk = false, alreadyValidBytes = 0L, neededChunks = fileData.chunks)
        }

        // Fast-path for pre-launch incremental updates when manifest hash + size match.
        if (!verify && oldFile != null && oldFile.fileHash.contentEquals(fileData.fileHash) && file.length() == fileData.totalSize) {
            if (executable != oldFile.flags.contains(EDepotFileFlag.Executable)) {
                file.setExecutable(executable)
            }
            return PreparedFile(file, executable, directSingleChunk = false, alreadyValidBytes = fileData.totalSize, neededChunks = emptyList())
        }

        // If old manifest knows this file with different hash/chunks, reuse matching chunks via staging.
        if (oldFile != null && !oldFile.fileHash.contentEquals(fileData.fileHash)) {
            val oldById = oldFile.chunks.mapNotNull { c ->
                c.chunkID?.let { SteamChunkProcessor.bytesToHex(it) to c }
            }.toMap()
            val staged = File(stagingDir, fileData.fileName)
            staged.parentFile?.mkdirs()
            if (staged.exists()) staged.delete()
            if (!file.renameTo(staged)) {
                file.copyTo(staged, overwrite = true)
                file.delete()
            }
            val needed = ArrayList<ChunkData>()
            var validBytes = 0L
            RandomAccessFile(file, "rw").use { dst ->
                dst.setLength(fileData.totalSize)
                RandomAccessFile(staged, "r").use { src ->
                    for (chunk in fileData.chunks) {
                        val idHex = chunk.chunkID?.let { SteamChunkProcessor.bytesToHex(it) }
                        val match = idHex?.let { oldById[it] }
                        if (match != null && match.uncompressedLength == chunk.uncompressedLength) {
                            val buf = ByteArray(match.uncompressedLength)
                            src.seek(match.offset)
                            val read = readFully(src, buf)
                            if (read == match.uncompressedLength &&
                                SteamChunkProcessor.valveAdler32(buf, 0, read) == chunk.checksum
                            ) {
                                dst.seek(chunk.offset)
                                dst.write(buf, 0, read)
                                validBytes += read.toLong()
                                continue
                            }
                        }
                        needed.add(chunk)
                    }
                }
            }
            staged.delete()
            if (needed.isEmpty() && executable) file.setExecutable(true)
            return PreparedFile(file, executable, directSingleChunk = false, alreadyValidBytes = validBytes, neededChunks = needed)
        }

        // No matching old manifest hash: validate existing chunks in-place by Adler-32.
        if (file.length() != fileData.totalSize) {
            RandomAccessFile(file, "rw").use { it.setLength(fileData.totalSize) }
        }
        val needed = ArrayList<ChunkData>()
        var validBytes = 0L
        RandomAccessFile(file, "r").use { raf ->
            val sorted = fileData.chunks.sortedBy { it.offset }
            var scratch = ByteArray(0)
            for (chunk in sorted) {
                if (scratch.size < chunk.uncompressedLength) scratch = ByteArray(chunk.uncompressedLength)
                raf.seek(chunk.offset)
                val read = readFully(raf, scratch, chunk.uncompressedLength)
                if (read == chunk.uncompressedLength &&
                    SteamChunkProcessor.valveAdler32(scratch, 0, read) == chunk.checksum
                ) {
                    validBytes += read.toLong()
                } else {
                    needed.add(chunk)
                }
            }
        }
        if (needed.isEmpty() && executable) file.setExecutable(true)
        return PreparedFile(file, executable, directSingleChunk = false, alreadyValidBytes = validBytes, neededChunks = needed)
    }

    @Suppress("LongParameterList")
    private suspend fun processChunkTask(
        task: ChunkTask,
        depot: ResolvedDepot,
        keySpec: SecretKeySpec,
        serverPool: SteamCdnServerPool,
        httpPool: SteamCdnHttpPool,
        chunkProcessor: SteamChunkProcessor,
        channelPool: SteamFileChannelPool,
        bytePool: ByteArrayPool,
        byteBudget: DynamicByteBudget,
        networkGate: DynamicPermitPool,
        decompressGate: DynamicPermitPool,
        writeGate: DynamicPermitPool,
        decompressDispatcher: kotlinx.coroutines.CoroutineDispatcher,
        diskDispatcher: kotlinx.coroutines.CoroutineDispatcher,
        rateTracker: SlidingRateTracker,
        downloadedBytes: AtomicLong,
        completedFiles: AtomicInteger,
        profileProvider: () -> SteamEffortProfile,
        scope: CoroutineScope,
        onActivity: () -> Unit
    ) {
        val chunk = task.chunk
        val requestedBudget = (chunk.compressedLength.toLong() * 2L + chunk.uncompressedLength.toLong())
            .coerceAtLeast(1L)
        val grantedBudget = byteBudget.acquire(requestedBudget)
        var uncompressedBuf: ByteArray? = null
        try {
            var lastDecompressError: Exception? = null
            var writtenLen = 0
            for (decompAttempt in 1..3) {
                val compressedBuf = bytePool.borrow(chunk.compressedLength)
                val compressedLen: Int
                try {
                    val profile = profileProvider()
                    if (profile.workerPacingMs > 0L) delay(profile.workerPacingMs)
                    compressedLen = networkGate.withPermit {
                        fetchChunkWithRetryAndHedge(
                            chunk = chunk,
                            chunkIdHex = task.chunkIdHex,
                            depot = depot,
                            destination = compressedBuf,
                            serverPool = serverPool,
                            httpPool = httpPool,
                            profileProvider = profileProvider,
                            scope = scope
                        )
                    }
                    onActivity()
                } catch (t: Throwable) {
                    bytePool.recycle(compressedBuf)
                    throw t
                }

                val decryptScratch = bytePool.borrow(compressedLen)
                val outBuf = bytePool.borrow(chunk.uncompressedLength)
                try {
                    writtenLen = decompressGate.withPermit {
                        withContext(decompressDispatcher) {
                            val boost = profileProvider().boostThreadPriority
                            runCatching {
                                Process.setThreadPriority(if (boost) THREAD_PRIORITY_BOOSTED else Process.THREAD_PRIORITY_DEFAULT)
                            }
                            chunkProcessor.process(
                                expectedUncompressedLength = chunk.uncompressedLength,
                                expectedChecksum = chunk.checksum,
                                encrypted = compressedBuf,
                                encryptedLength = compressedLen,
                                decryptScratch = decryptScratch,
                                destination = outBuf,
                                keySpec = keySpec
                            )
                        }
                    }
                    uncompressedBuf = outBuf
                    lastDecompressError = null
                    break
                } catch (e: CancellationException) {
                    bytePool.recycle(outBuf)
                    throw e
                } catch (e: Exception) {
                    bytePool.recycle(outBuf)
                    lastDecompressError = e
                    if (decompAttempt == 3) {
                        throw IOException("Failed to decrypt/decompress chunk ${task.chunkIdHex} after 3 attempts: ${e.message}", e)
                    }
                } finally {
                    bytePool.recycle(compressedBuf)
                    bytePool.recycle(decryptScratch)
                }
            }
            if (lastDecompressError != null) throw lastDecompressError

            val readyBuf = uncompressedBuf ?: throw IOException("Missing decompressed buffer for ${task.chunkIdHex}")
            var filesDoneDelta = 0
            writeGate.withPermit {
                withContext(diskDispatcher) {
                    for (target in task.targets) {
                        val fs = target.fileState
                        if (fs.directSingleChunk) {
                            channelPool.writeSingleChunkDirect(fs.file, readyBuf, writtenLen, fs.executable)
                            if (fs.remainingChunks.decrementAndGet() == 0) filesDoneDelta++
                        } else {
                            channelPool.writeChunkAtOffset(fs.file, target.offset, readyBuf, writtenLen)
                            if (fs.remainingChunks.decrementAndGet() == 0) {
                                channelPool.finishFile(fs.file, fs.executable)
                                filesDoneDelta++
                            }
                        }
                    }
                }
            }
            val nowMs = System.currentTimeMillis()
            val bytesDelta = writtenLen.toLong() * task.targets.size
            downloadedBytes.addAndGet(bytesDelta)
            if (filesDoneDelta > 0) completedFiles.addAndGet(filesDoneDelta)
            rateTracker.record(nowMs, bytesDelta, filesDoneDelta)
            onActivity()
        } finally {
            uncompressedBuf?.let { bytePool.recycle(it) }
            byteBudget.release(grantedBudget)
        }
    }

    private suspend fun fetchChunkWithRetryAndHedge(
        chunk: ChunkData,
        chunkIdHex: String,
        depot: ResolvedDepot,
        destination: ByteArray,
        serverPool: SteamCdnServerPool,
        httpPool: SteamCdnHttpPool,
        profileProvider: () -> SteamEffortProfile,
        scope: CoroutineScope
    ): Int {
        var lastError: Throwable? = null
        val path = "depot/${depot.depotId}/chunk/$chunkIdHex"

        for (attempt in 1..16) {
            val profile = profileProvider()
            val canHedge = profile.hedgeDelayMs > 0L && chunk.compressedLength <= HEDGE_MAX_BYTES && attempt == 1
            try {
                return if (canHedge) {
                    fetchHedged(
                        path = path,
                        expectedLength = chunk.compressedLength,
                        destination = destination,
                        depot = depot,
                        serverPool = serverPool,
                        httpPool = httpPool,
                        profile = profile,
                        scope = scope
                    )
                } else {
                    fetchSingleAttempt(
                        path = path,
                        expectedLength = chunk.compressedLength,
                        destination = destination,
                        depot = depot,
                        serverPool = serverPool,
                        httpPool = httpPool,
                        profile = profile,
                        excludeHost = null,
                        scope = scope
                    )
                }
            } catch (e: CancellationException) {
                coroutineContext.ensureActive()
                lastError = e
            } catch (e: SteamHttpException) {
                lastError = e
                if (e.statusCode == 401 || e.statusCode == 404) break
            } catch (e: Exception) {
                lastError = e
            }
            delay(minOf(1_000L, 120L * attempt))
        }
        throw IOException("Failed to download chunk $chunkIdHex (depot ${depot.depotId}): ${lastError?.message}", lastError)
    }

    private suspend fun fetchHedged(
        path: String,
        expectedLength: Int,
        destination: ByteArray,
        depot: ResolvedDepot,
        serverPool: SteamCdnServerPool,
        httpPool: SteamCdnHttpPool,
        profile: SteamEffortProfile,
        scope: CoroutineScope
    ): Int = coroutineScope {
        val primaryHost = serverPool.acquireHost(profile.activeHostWindow)
        val primaryBuf = ByteArray(expectedLength)
        val primary = async(Dispatchers.IO) {
            val startMs = System.currentTimeMillis()
            try {
                val token = serverPool.getOrNullToken(metadata, depot, primaryHost.hostKey)
                val url = SteamCdnUrlBuilder.buildUrl(primaryHost.server, path, token, serverPool.proxyServer)
                val n = httpPool.fetchInto(url, expectedLength, primaryBuf, profile.connectionStripes, profile.requestTimeoutMs)
                serverPool.recordSuccess(primaryHost, System.currentTimeMillis() - startMs)
                n to primaryBuf
            } catch (e: CancellationException) {
                serverPool.releaseNeutral(primaryHost)
                throw e
            } catch (e: SteamHttpException) {
                if (e.statusCode == 403) {
                    serverPool.releaseNeutral(primaryHost)
                    metadata.getOrRequestCdnAuthToken(depot.containingAppId, depot.depotId, primaryHost.hostKey, scope)
                } else {
                    serverPool.recordFailure(primaryHost, e.statusCode)
                }
                throw e
            } catch (e: Exception) {
                serverPool.recordFailure(primaryHost, null)
                throw e
            }
        }

        val hedgeTimer = async {
            delay(profile.hedgeDelayMs)
        }

        val winner = select<Pair<Int, ByteArray>?> {
            primary.onAwait { it }
            hedgeTimer.onAwait { null }
        }
        if (winner != null) {
            hedgeTimer.cancel()
            System.arraycopy(winner.second, 0, destination, 0, winner.first)
            return@coroutineScope winner.first
        }

        val secondaryHost = serverPool.acquireHost(profile.activeHostWindow, excludeHost = primaryHost.hostKey)
        val secondaryBuf = ByteArray(expectedLength)
        val secondary = async(Dispatchers.IO) {
            val startMs = System.currentTimeMillis()
            try {
                val token = serverPool.getOrNullToken(metadata, depot, secondaryHost.hostKey)
                val url = SteamCdnUrlBuilder.buildUrl(secondaryHost.server, path, token, serverPool.proxyServer)
                val n = httpPool.fetchInto(url, expectedLength, secondaryBuf, profile.connectionStripes, profile.requestTimeoutMs)
                serverPool.recordSuccess(secondaryHost, System.currentTimeMillis() - startMs)
                n to secondaryBuf
            } catch (e: CancellationException) {
                serverPool.releaseNeutral(secondaryHost)
                throw e
            } catch (e: SteamHttpException) {
                if (e.statusCode == 403) {
                    serverPool.releaseNeutral(secondaryHost)
                    metadata.getOrRequestCdnAuthToken(depot.containingAppId, depot.depotId, secondaryHost.hostKey, scope)
                } else {
                    serverPool.recordFailure(secondaryHost, e.statusCode)
                }
                throw e
            } catch (e: Exception) {
                serverPool.recordFailure(secondaryHost, null)
                throw e
            }
        }

        try {
            val fast = select<Pair<Int, ByteArray>> {
                primary.onAwait { it }
                secondary.onAwait { it }
            }
            primary.cancel()
            secondary.cancel()
            System.arraycopy(fast.second, 0, destination, 0, fast.first)
            fast.first
        } catch (t: Throwable) {
            primary.cancel()
            secondary.cancel()
            throw t
        }
    }

    private suspend fun fetchSingleAttempt(
        path: String,
        expectedLength: Int,
        destination: ByteArray,
        depot: ResolvedDepot,
        serverPool: SteamCdnServerPool,
        httpPool: SteamCdnHttpPool,
        profile: SteamEffortProfile,
        excludeHost: String?,
        scope: CoroutineScope
    ): Int {
        val host = serverPool.acquireHost(profile.activeHostWindow, excludeHost)
        val startMs = System.currentTimeMillis()
        try {
            val token = serverPool.getOrNullToken(metadata, depot, host.hostKey)
            val url = SteamCdnUrlBuilder.buildUrl(host.server, path, token, serverPool.proxyServer)
            val read = httpPool.fetchInto(url, expectedLength, destination, profile.connectionStripes, profile.requestTimeoutMs)
            serverPool.recordSuccess(host, System.currentTimeMillis() - startMs)
            return read
        } catch (e: CancellationException) {
            serverPool.releaseNeutral(host)
            throw e
        } catch (e: SteamHttpException) {
            if (e.statusCode == 403) {
                serverPool.releaseNeutral(host)
                metadata.getOrRequestCdnAuthToken(depot.containingAppId, depot.depotId, host.hostKey, scope)
            } else {
                serverPool.recordFailure(host, e.statusCode)
            }
            throw e
        } catch (e: Exception) {
            serverPool.recordFailure(host, null)
            throw e
        }
    }

    private fun SteamCdnServerPool.getOrNullToken(
        metadata: SteamDepotMetadata,
        depot: ResolvedDepot,
        hostKey: String
    ): String? = metadata.getCachedCdnAuthToken(depot.depotId, hostKey)

    private fun readFully(raf: RandomAccessFile, buf: ByteArray, length: Int = buf.size): Int {
        var total = 0
        while (total < length) {
            val r = raf.read(buf, total, length - total)
            if (r <= 0) break
            total += r
        }
        return total
    }

    private fun newExecutor(prefix: String, maxThreads: Int): ThreadPoolExecutor =
        ThreadPoolExecutor(
            maxThreads,
            maxThreads,
            30L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue(),
            object : ThreadFactory {
                private val idx = AtomicInteger(0)
                override fun newThread(r: Runnable): Thread =
                    Thread(r, "$prefix-${idx.incrementAndGet()}").apply { isDaemon = true }
            }
        ).apply { allowCoreThreadTimeOut(true) }

    private companion object {
        const val TELEMETRY_INTERVAL_MS = 200L
        const val HEDGE_MAX_BYTES = 131_072
        const val THREAD_PRIORITY_BOOSTED = -8
    }
}

internal fun requireCompleteDepot(
    depotId: Int,
    actualFiles: Int,
    expectedFiles: Int,
    actualBytes: Long,
    expectedBytes: Long
) {
    if (actualFiles != expectedFiles || actualBytes != expectedBytes) {
        throw IOException("Incomplete depot $depotId: $actualFiles/$expectedFiles files, $actualBytes/$expectedBytes bytes")
    }
}
