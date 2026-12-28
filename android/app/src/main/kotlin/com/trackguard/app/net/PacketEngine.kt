package com.trackguard.app.net

import java.io.FileDescriptor
import java.net.InetAddress

/**
 * Clean abstraction for the TUN packet forwarding & inspection engine.
 *
 * TrackGuard ships with [KotlinPacketEngine] (zero NDK dependency, works on all ABIs).
 * A native C/NDK (lwIP / epoll) engine can implement this same interface later with
 * zero changes to TrackGuardVpnService or the Flutter UI.
 */
interface PacketEngine {
    val isRunning: Boolean
    fun start(tunFd: FileDescriptor, upstreamDns: List<InetAddress>)
    fun updateUpstreamDns(upstreamDns: List<InetAddress>)
    fun stop()
}
