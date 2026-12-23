package com.app.ralaunch.feature.steam.data.download

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Disk write layer supporting fast single-chunk direct writes and lock-free
 * positional `FileChannel` (`pwrite64`) writes backed by a refcounted LRU cache.
 */
internal class SteamFileChannelPool(initialMaxOpenFiles: Int) : Closeable {

    private class Entry(val channel: FileChannel) {
        var activeWriters: Int = 0
        var closeWhenIdle: Boolean = false
    }

    private val lock = Any()
    private var maxOpenFiles: Int = initialMaxOpenFiles.coerceAtLeast(1)
    private val cache = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {}

    fun writeSingleChunkDirect(file: File, data: ByteArray, length: Int, executable: Boolean) {
        FileOutputStream(file).use { out ->
            out.write(data, 0, length)
        }
        if (executable) file.setExecutable(true)
    }

    fun writeChunkAtOffset(file: File, offset: Long, data: ByteArray, length: Int) {
        val key = file.absolutePath
        val evictedToClose = mutableListOf<FileChannel>()
        val entry: Entry
        synchronized(lock) {
            val existing = cache[key]
            if (existing != null && !existing.closeWhenIdle) {
                existing.activeWriters++
                entry = existing
            } else {
                val ch = RandomAccessFile(file, "rw").channel
                val created = Entry(ch).apply { activeWriters = 1 }
                cache[key] = created
                entry = created
                evictIdleLocked(evictedToClose)
            }
        }
        evictedToClose.forEach { runCatching { it.close() } }

        try {
            val buffer = ByteBuffer.wrap(data, 0, length)
            var pos = offset
            while (buffer.hasRemaining()) {
                pos += entry.channel.write(buffer, pos)
            }
        } finally {
            var closeNow: FileChannel? = null
            synchronized(lock) {
                entry.activeWriters--
                if (entry.activeWriters <= 0 && entry.closeWhenIdle) {
                    closeNow = entry.channel
                }
            }
            closeNow?.let { runCatching { it.close() } }
        }
    }

    fun finishFile(file: File, executable: Boolean) {
        val key = file.absolutePath
        var closeNow: FileChannel? = null
        synchronized(lock) {
            val entry = cache.remove(key)
            if (entry != null) {
                entry.closeWhenIdle = true
                if (entry.activeWriters <= 0) {
                    closeNow = entry.channel
                }
            }
        }
        closeNow?.let { runCatching { it.close() } }
        if (executable) file.setExecutable(true)
    }

    fun setMaxOpenFiles(limit: Int) {
        val toClose = mutableListOf<FileChannel>()
        synchronized(lock) {
            maxOpenFiles = limit.coerceAtLeast(1)
            evictIdleLocked(toClose)
        }
        toClose.forEach { runCatching { it.close() } }
    }

    private fun evictIdleLocked(toClose: MutableList<FileChannel>) {
        if (cache.size <= maxOpenFiles) return
        val it = cache.entries.iterator()
        while (it.hasNext() && cache.size > maxOpenFiles) {
            val entry = it.next().value
            if (entry.activeWriters == 0) {
                entry.closeWhenIdle = true
                toClose.add(entry.channel)
                it.remove()
            }
        }
    }

    override fun close() {
        val toClose = mutableListOf<FileChannel>()
        synchronized(lock) {
            for (entry in cache.values) {
                entry.closeWhenIdle = true
                if (entry.activeWriters <= 0) toClose.add(entry.channel)
            }
            cache.clear()
        }
        toClose.forEach { runCatching { it.close() } }
    }
}
