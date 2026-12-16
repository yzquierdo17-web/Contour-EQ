package com.contour.eq.service

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.contour.eq.data.Repository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.random.Random

/**
 * Two-way sync between two phones on the same Wi-Fi. One phone shows a 4-digit code, the
 * other enters it; both end up with the newest copy of every profile. Nothing leaves your
 * network. The other phone is found automatically (mDNS), or by typing the address shown.
 */
object LocalSync {
    private const val TYPE = "_contoureq._tcp."
    private const val HELLO = "CONTOUR-SYNC-1"
    private const val MAX = 8 * 1024 * 1024

    sealed interface Event {
        data class Waiting(val code: String, val address: String?) : Event
        data class Done(val changed: Int) : Event
        data class Failed(val message: String) : Event
    }

    fun newCode() = Random.nextInt(1000, 10000).toString()

    /** Waits up to 3 minutes for the other phone. Reports progress through [onEvent]. */
    suspend fun host(context: Context, code: String, onEvent: (Event) -> Unit) = withContext(Dispatchers.IO) {
        val repo = Repository.get(context)
        val nsd = context.getSystemService(NsdManager::class.java)
        val server = ServerSocket(0)
        // closing the socket is what unblocks accept() when the dialog is closed
        coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion { runCatching { server.close() } }
        val reg = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, err: Int) {}
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, err: Int) {}
        }
        try {
            val info = NsdServiceInfo().apply {
                serviceName = "Contour ${Build.MODEL}".take(60)
                serviceType = TYPE
                port = server.localPort
            }
            runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, reg) }
            onEvent(Event.Waiting(code, localAddress()?.let { "$it:${server.localPort}" }))
            server.soTimeout = 180_000
            while (true) {
                val sock = try { server.accept() } catch (_: SocketTimeoutException) {
                    onEvent(Event.Failed("No phone connected. Try again.")); return@withContext
                }
                sock.use { s ->
                    s.soTimeout = 15_000
                    val input = DataInputStream(s.getInputStream()); val out = DataOutputStream(s.getOutputStream())
                    if (input.readUTF() != HELLO || input.readUTF() != code) { out.writeUTF("NO"); out.flush(); return@use }
                    val theirs = readBlob(input)
                    out.writeUTF("OK"); writeBlob(out, repo.syncPayload()); out.flush()
                    onEvent(Event.Done(repo.mergeSync(theirs)))
                    return@withContext
                }
            }
        } catch (t: Throwable) {
            if (kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == true) onEvent(Event.Failed("Sync stopped: ${t.message ?: "network error"}"))
        } finally {
            runCatching { nsd.unregisterService(reg) }
            runCatching { server.close() }
        }
    }

    /** Finds the phone showing [code] (or connects to [address] "ip:port") and syncs. */
    suspend fun join(context: Context, code: String, address: String?): Event = withContext(Dispatchers.IO) {
        val repo = Repository.get(context)
        val targets = if (!address.isNullOrBlank()) listOfNotNull(parseAddress(address.trim())) else discover(context)
        if (targets.isEmpty()) return@withContext Event.Failed("Couldn't find the other phone. Both need to be on the same Wi-Fi, with Sync open on the other one.")
        var wrongCode = false
        for (t in targets) {
            try {
                Socket().use { s ->
                    s.connect(t, 5_000); s.soTimeout = 15_000
                    val out = DataOutputStream(s.getOutputStream()); val input = DataInputStream(s.getInputStream())
                    out.writeUTF(HELLO); out.writeUTF(code); writeBlob(out, repo.syncPayload()); out.flush()
                    if (input.readUTF() != "OK") { wrongCode = true; return@use }
                    return@withContext Event.Done(repo.mergeSync(readBlob(input)))
                }
            } catch (_: Exception) {
            }
        }
        Event.Failed(if (wrongCode) "That code didn't match. Check the code on the other phone." else "Couldn't connect to the other phone.")
    }

    private suspend fun discover(context: Context): List<InetSocketAddress> {
        val nsd = context.getSystemService(NsdManager::class.java)
        val found = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, err: Int) { found.close() }
            override fun onStopDiscoveryFailed(type: String, err: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) { found.trySend(info) }
            override fun onServiceLost(info: NsdServiceInfo) {}
        }
        nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        val out = ArrayList<InetSocketAddress>()
        try {
            withTimeoutOrNull(12_000) {
                for (info in found) {
                    resolve(nsd, info)?.let { out += it }
                    if (out.isNotEmpty()) break
                }
            }
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
        return out
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(nsd: NsdManager, info: NsdServiceInfo): InetSocketAddress? {
        val result = Channel<InetSocketAddress?>(1)
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(i: NsdServiceInfo, err: Int) { result.trySend(null) }
            override fun onServiceResolved(i: NsdServiceInfo) { result.trySend(i.host?.let { InetSocketAddress(it, i.port) }) }
        })
        return withTimeoutOrNull(5_000) { result.receive() }
    }

    fun parseAddress(s: String): InetSocketAddress? {
        val host = s.substringBeforeLast(':', s)
        val port = s.substringAfterLast(':', "").toIntOrNull() ?: return null
        if (host.isBlank() || port !in 1..65535) return null
        return InetSocketAddress(host, port)
    }

    private fun localAddress(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    private fun writeBlob(out: DataOutputStream, text: String) {
        val b = text.toByteArray(Charsets.UTF_8); out.writeInt(b.size); out.write(b)
    }

    private fun readBlob(input: DataInputStream): String {
        val n = input.readInt(); require(n in 0..MAX) { "bad data" }
        val b = ByteArray(n); input.readFully(b); return String(b, Charsets.UTF_8)
    }
}
