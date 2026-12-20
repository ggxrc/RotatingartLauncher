---
status: fixing
trigger: "investigue erros de conexão n steam, gerando carregamemtos infinitos e impossibilitando o login"
created: 2026-12-20
updated: 2026-12-20T11:25:00Z
---
## Current Focus
bug_class: transport / concurrency
hypothesis: JavaSteam 1.8.0's Ktor CIO WebSocketConnection calls the 2-arg X509TrustManager.checkServerTrusted(chain, authType) without hostname, which Android's RootTrustManager unconditionally rejects whenever network_security_config.xml defines a <domain-config> (GOG). Replacing it with an OkHttpClient-backed WebSocketConnection (upstream JavaSteam post-1.8.0) and guarding per-attempt timeouts / disconnect / resume loops fixes both the 100% TLS failure and hanging loading states.
test: GitHub Actions unit tests + Safe APK build, then install on Samsung SM-A736B and run one synthetic probe login in Settings -> Connections.
expecting: WebSocket connects over TLS with zero RootTrustManager CertificateException, Steam CM ConnectedCallback fires, probe login exits Connecting cleanly to Failed without hanging or looping.
next_action: Expose OkHttp 5.3.2 at compile time, implement OkHttpWebSocketConnection, update SteamSession/SteamViewModel/UI, add unit tests, commit/push, monitor Actions, install Safe APK, verify on device.

## Symptoms
expected: Steam login and saved-session resume connect over WebSocket cleanly without hanging or repeating spinners.
actual: Every WebSocket CM attempt fails immediately with RootTrustManager CertificateException, causing repeating 20s+ spinners / hanging states and making Steam login impossible.
errors: java.security.cert.CertificateException: Domain specific configurations require that hostname aware checkServerTrusted(X509Certificate[], String, String) is used (at android.security.net.config.RootTrustManager.checkServerTrusted(RootTrustManager.java:113) <- io.ktor.network.tls.TLSClientHandshake.handleCertificatesAndKeys(TLSClientHandshake.kt:250))
timeline: Started after commit 074113c0 on 2026-12-19 22:37 (earlier TCP 27017 timeouts started 2026-12-19 13:17).
reproduction: Open Settings -> Connections and sign in or resume a saved Steam session.

## Eliminated
- Steam WebSocket network reachability: Live curl probes from this environment returned HTTP/1.1 101 Switching Protocols on both cmp1-gru1.steamserver.net:443 and :27018.
- Weakening app/src/main/res/xml/network_security_config.xml: Rejected on security grounds; GOG <domain-config cleartextTrafficPermitted="false"> must remain intact.

## Evidence
- Device log /sdcard/Android/data/com.app.ralaunch/files/logs/ralaunch_2026-12-19.log lines 1324-2338: every single WebSocket CM attempt throws RootTrustManager CertificateException inside Ktor CIO TLSClientHandshake.
- Steam Directory GetCMListForConnect/v1/?cellid=0 returned 46 websockets endpoints and 0 TCP endpoints.
- JavaSteam 1.8.0 POM already bundles com.squareup.okhttp3:okhttp-jvm:5.3.2 at runtime scope (with okio-jvm:3.16.4 at compile scope).
- Upstream Longi94/JavaSteam (6dcf63a9..fce38c1d, post-1.8.0) replaced Ktor CIO WebSocketConnection with an OkHttpClient-backed WebSocketConnection.
- SteamSession.kt secondary hang vectors: DisconnectedCallback ignored cb.isUserInitiated even while !deferred.isCompleted; no per-attempt connect/logon watchdog; retryOrFail lacked synchronized protection; SteamViewModel.resumeIfSaved() re-triggered resume even after Failed; no Cancel/Retry buttons in Connections/SteamScreen.
- SmartCMServerList tried ports 27018-27025 before 443 and marked all ports of a host BAD on failure.

## Resolution
root_cause:
  - Primary: JavaSteam 1.8.0 WebSocketConnection uses Ktor CIO TLS without hostname-aware checkServerTrusted, rejected unconditionally by Android RootTrustManager due to GOG <domain-config> in network_security_config.xml.
  - Secondary: Ktor WebSocketConnection lacked handshake/connect timeouts and misused pingInterval; SteamSession ignored userInitiated disconnects during pending login and lacked a per-attempt timeout; SteamViewModel.resumeIfSaved() retried after Failed; UI lacked Cancel/Retry controls.
fix: Pending implementation.
verification: Pending.
files_changed: []
