# TrackGuard (Android • Flutter + Native Kotlin)

On-device Android **privacy auditor** and **local VPN tracker blocker** with **Zero-Touch UPI / Banking exclusion**.

> **100% local & zero third-party SDKs:** No remote VPN server, no analytics, no crash reporters, no TLS MITM root certificate. Everything stays on your phone.

---

## Key Features Built

1. **Zero-Touch Payment / UPI / Banking Guarantee**
   - Standalone UPI, wallet, and Indian banking apps (GPay, PhonePe, Paytm, BHIM, CRED, MobiKwik, Freecharge, Slice, Navi, Jupiter, Fi, SBI YONO, HDFC, ICICI iMobile, Axis, Kotak, etc.) are excluded at the OS level via `VpnService.Builder.addDisallowedApplication()`.
   - Their traffic **never enters the TrackGuard VPN tunnel**.
   - Hybrid shopping+UPI apps (Flipkart, Amazon, Myntra, Swiggy, Zomato) keep shopping tracker blocking enabled in Standard mode with a **1-tap "Pause 5 min"** button inside both the app and notification shade (plus an Android Quick Settings Tile).

2. **Real Packet-Level Tracker Blocking Engine (`KotlinPacketEngine`)**
   - Clean `PacketEngine` interface (ready for a future native C/NDK `lwIP` drop-in).
   - **IPv4 + IPv6** parsing, builders, and RFC 1071 checksums (prevents Jio/Airtel IPv6 leaks).
   - **DNS snooping + full CNAME chain LRU cache** (solves Android's `netd` shared-DNS trap and catches CNAME-cloaked trackers).
   - **Global `NXDOMAIN` sinkhole** when safe across all apps.
   - **Multi-packet TLS `ClientHello` SNI reassembly** (up to 4 KB buffer to handle post-quantum `ML-KEM` split handshakes) + plaintext HTTP `Host:` inspection.
   - **Shared-CDN safety:** TLS SNI always takes precedence over reverse DNS cache.
   - **QUIC (UDP 443)** clean `ICMP / ICMPv6 Port Unreachable` fallback forcing TCP 443 SNI inspection.
   - **DoT (TCP 853) & known DoH bootstrap IP** blocking in Strict mode.
   - **Instant clean blocking:** `TCP RST+ACK` (no 30–60s hanging retries or battery spin).
   - Real upstream TCP/UDP socket forwarding via `protect()`ed sockets + lock-free NIO registration queue.

3. **On-Device App Permission Auditor & Static DEX Tracker Scanner**
   - Lists installed apps with **granted sensitive permissions**, risk level (`HIGH` / `MEDIUM` / `LOW`), and 0–100 risk score.
   - Scans `classes*.dex` inside installed APKs locally against Exodus-style signatures (`sdk_signatures.json`) to show embedded SDKs and typical data collected.
   - Optional `UsageStatsManager` recency context + 1-tap shortcut to Android's **App Permission Settings**, **Privacy Dashboard**, and **Advertising ID** settings.

4. **Global + Per-App Controls & Recovery UX**
   - Global modes: **Standard** (Ads, Retargeting, Attribution, Marketing, Data Brokers, Malware) and **Strict** (+ Analytics, OEM Telemetry, DoT/DoH).
   - Per-app modes: **Standard**, **Strict**, **Block Internet (Firewall)**, or **Allow All (Bypass)**.
   - **"My App Broke → 1-Tap Allow"** inside each app's detail page showing the last 10 blocked domains.
   - Categorized offline blocklist (`trackers_core.json`) + optional **user-triggered HTTPS refresh** with atomic swap.
   - Safe Push Allowlist (`mtalk.google.com`, `fcm.googleapis.com`, `connectivitycheck.gstatic.com`, `npci.org.in`) so WhatsApp, OTP alerts, and delivery notifications stay reliable.

5. **Background Reliability**
   - Foreground Service with `specialUse` declaration (Android 14+).
   - `BOOT_COMPLETED` auto-restart (only if user left protection ON).
   - Android Quick Settings Tile (`TrackGuardTileService`).
   - Private DNS conflict detection, other-VPN conflict warning, and Battery Optimization exemption shortcut.

---

## Build & Install on a Physical Android Phone

This project has **zero third-party Flutter or Gradle dependencies**, so builds are fast and self-contained.

```bash
cd trackguard
flutter pub get
flutter build apk --release
# Install on USB-connected Android device:
adb install -r build/app/outputs/flutter-apk/app-release.apk
```

*(Note: `release` currently uses debug signing for convenient sideload testing on your own device. Configure your own keystore in `android/app/build.gradle.kts` before publishing publicly.)*

---

## Honest Platform Limits (Non-Root Android)

- **No HTTPS payload decryption** (we intentionally never install a MITM root certificate).
- **No server-to-server blocking** (e.g., Flipkart backend → Meta Conversions API; mitigated by deleting your Android Advertising ID).
- **No first-party feed ad removal** (Instagram/YouTube sponsored posts served from the same domains as content).
- **One active VPN slot on Android** (cannot run simultaneously with another VPN app).
- **Silent permission revoking is blocked by Android** (we deep-link straight to the app's OS Permission Settings).
