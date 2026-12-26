package com.example.transfer.transport

import com.example.transfer.model.TransportId
import com.example.transfer.model.TransportSnapshot
import com.example.transfer.model.WifiBand
import kotlinx.coroutines.flow.StateFlow

/**
 * Independent, hot-pluggable transport abstraction.
 *
 * Each transport manages its own OS radio/hardware lifecycle and exposes a uniform
 * [StateFlow<TransportSnapshot>]. Multiple transports can run concurrently so the
 * [TransportManager] can prefer the fastest link (5 GHz > USB RNDIS > 2.4 GHz > Bluetooth)
 * or route separate transfers across different transports at the same time.
 */
interface ShareTransport {
    val id: TransportId
    val snapshot: StateFlow<TransportSnapshot>

    fun isHardwareAvailable(): Boolean
    fun requiredPermissions(): List<String>
    fun hasRequiredPermissions(): Boolean

    suspend fun start(preferredBand: WifiBand)
    suspend fun stop()
    suspend fun applyBandPreference(preferredBand: WifiBand)
    fun refreshState()
}
