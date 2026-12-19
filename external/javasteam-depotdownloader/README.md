# JavaSteam DepotDownloader 1.8.0

MIT-licensed sources from Maven Central (`in.dragonbra:javasteam-depotdownloader:1.8.0`, upstream tag `1.8.0`). This module replaces the binary DepotDownloader dependency while retaining the stable JavaSteam client and manifest format.

Local fixes in `DepotDownloader.kt`:
- Bounded chunk queue and intermediate buffers, following upstream's move to a channel.
- Dedicated decompression workers release JavaSteam's thread-local 8 MB VZip dictionaries when the downloader closes.
- Retry failed decompression with a fresh CDN chunk, at most three attempts.
- Structured chunk workers and exceptional completion on failure or cancellation.
- Wait for all writes before recording each depot as installed.
- Synchronous listener delivery and file handles closed for every write.
- Honor the existing verify flag and compare chunk checksums by value.

Upstream reference: https://github.com/Longi94/JavaSteam/tree/563d415b6ec14fc8a1939307edf6ec67f79149f0

Remove this module once a compatible released dependency includes these fixes.
