package com.horizon.browser.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.horizon.browser.core.LocalCasStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * Crowd-Powered Local Air-Gap Mesh.
 *
 * Discovers nearby Horizon Browser peers over local Wi-Fi / hotspot via Android [NsdManager]
 * and serves/fetches SHA-256-verified public content chunks directly device-to-device at
 * LAN speed—bypassing congested cellular towers when multiple nearby users view the same content.
 */
class NearbyMeshShare(
    context: Context,
    private val casStore: LocalCasStore,
    private val savingsTracker: DataSavingsTracker? = null,
) {
    data class PeerEndpoint(
        val serviceName: String,
        val host: InetAddress,
        val port: Int,
    )

    private val appContext = context.applicationContext
    private val nsdManager: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val peers = ConcurrentHashMap<String, PeerEndpoint>()

    private val _peerCount = MutableStateFlow(0)
    val peerCount: StateFlow<Int> = _peerCount.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var registeredServiceName: String? = null

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    @Synchronized
    fun start() {
        if (_isRunning.value) return
        val nsd = nsdManager ?: return
        try {
            val socket = ServerSocket(0)
            serverSocket = socket
            val localPort = socket.localPort
            _isRunning.value = true

            scope.launch { acceptLoop(socket) }

            val serviceInfo = NsdServiceInfo().apply {
                serviceName = "HorizonMesh-${android.os.Process.myPid()}"
                serviceType = SERVICE_TYPE
                port = localPort
            }

            val regListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {
                    registeredServiceName = info.serviceName
                }
                override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceUnregistered(info: NsdServiceInfo) {}
                override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
            }
            registrationListener = regListener
            nsd.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, regListener)

            val discListener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {}
                override fun onServiceFound(service: NsdServiceInfo) {
                    if (service.serviceType != SERVICE_TYPE) return
                    if (service.serviceName == registeredServiceName) return
                    resolvePeer(nsd, service)
                }
                override fun onServiceLost(service: NsdServiceInfo) {
                    peers.remove(service.serviceName)
                    _peerCount.value = peers.size
                }
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            }
            discoveryListener = discListener
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discListener)
        } catch (_: Exception) {
            stop()
        }
    }

    @Synchronized
    fun stop() {
        _isRunning.value = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        val nsd = nsdManager
        if (nsd != null) {
            registrationListener?.let { runCatching { nsd.unregisterService(it) } }
            discoveryListener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        }
        registrationListener = null
        discoveryListener = null
        peers.clear()
        _peerCount.value = 0
    }

    /**
     * Queries discovered nearby peers for a SHA-256 content chunk and verifies the
     * cryptographic digest before accepting any bytes (Byzantine-safe).
     */
    fun fetchVerifiedFromPeers(sha256: String): ByteArray? {
        val normalized = sha256.trim().lowercase()
        if (!SHA256_RE.matches(normalized)) return null
        casStore.get(normalized)?.let { return it }

        for (peer in peers.values) {
            val bytes = requestChunk(peer, normalized) ?: continue
            if (LocalCasStore.sha256Hex(bytes) == normalized) {
                casStore.put(bytes)
                savingsTracker?.recordSavedBytes(bytes.size.toLong())
                return bytes
            }
        }
        return null
    }

    private fun resolvePeer(nsd: NsdManager, service: NsdServiceInfo) {
        @Suppress("DEPRECATION")
        runCatching {
            nsd.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val host = serviceInfo.host ?: return
                    if (serviceInfo.serviceName == registeredServiceName) return
                    peers[serviceInfo.serviceName] = PeerEndpoint(
                        serviceName = serviceInfo.serviceName,
                        host = host,
                        port = serviceInfo.port,
                    )
                    _peerCount.value = peers.size
                }
            })
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (_isRunning.value && !socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (_: Exception) {
                break
            }
            scope.launch { handleClient(client) }
        }
    }

    private fun handleClient(client: Socket) {
        client.use { sock ->
            runCatching {
                sock.soTimeout = 3_000
                val input = DataInputStream(sock.getInputStream())
                val output = DataOutputStream(sock.getOutputStream())
                val hashBytes = ByteArray(64)
                input.readFully(hashBytes)
                val requestedHash = String(hashBytes, StandardCharsets.US_ASCII).lowercase()
                val payload = if (SHA256_RE.matches(requestedHash)) casStore.get(requestedHash) else null
                if (payload != null && payload.size <= MAX_CHUNK_BYTES) {
                    output.writeInt(payload.size)
                    output.write(payload)
                } else {
                    output.writeInt(0)
                }
                output.flush()
            }
        }
    }

    private fun requestChunk(peer: PeerEndpoint, sha256: String): ByteArray? {
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(peer.host, peer.port), 1_200)
                sock.soTimeout = 2_500
                val output = DataOutputStream(sock.getOutputStream())
                val input = DataInputStream(sock.getInputStream())
                output.write(sha256.toByteArray(StandardCharsets.US_ASCII))
                output.flush()
                val len = input.readInt()
                if (len <= 0 || len > MAX_CHUNK_BYTES) return null
                val buf = ByteArray(len)
                input.readFully(buf)
                buf
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val SERVICE_TYPE = "_horizonmesh._tcp."
        private const val MAX_CHUNK_BYTES = 2 * 1024 * 1024
        private val SHA256_RE = Regex("^[0-9a-f]{64}$")
    }
}
