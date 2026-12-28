import 'package:flutter/material.dart';

import '../models/trackguard_models.dart';
import '../services/trackguard_bridge.dart';
import '../theme/app_theme.dart';
import '../widgets/shield_toggle_card.dart';
import '../widgets/stat_card.dart';

class DashboardScreen extends StatelessWidget {
  const DashboardScreen({
    super.key,
    required this.status,
    required this.stats,
    required this.highRiskAppCount,
    required this.totalScannedApps,
    required this.busy,
    required this.bridge,
    required this.onToggleVpn,
    required this.onPause5m,
    required this.onResume,
    required this.onChangeGlobalMode,
    required this.onOpenAppByPackage,
  });

  final ProtectionStatus status;
  final TodayStats stats;
  final int highRiskAppCount;
  final int totalScannedApps;
  final bool busy;
  final TrackGuardBridge bridge;
  final VoidCallback onToggleVpn;
  final VoidCallback onPause5m;
  final VoidCallback onResume;
  final ValueChanged<String> onChangeGlobalMode;
  final ValueChanged<String> onOpenAppByPackage;

  @override
  Widget build(BuildContext context) {
    return ListView(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 28),
      children: [
        ShieldToggleCard(
          isRunning: status.isRunning,
          isPaused: status.isPaused,
          globalMode: status.globalMode,
          zeroTouchCount: status.zeroTouchCount,
          busy: busy,
          onToggle: onToggleVpn,
          onPause5m: onPause5m,
          onResume: onResume,
        ),
        const SizedBox(height: 12),

        // Zero-Touch UPI / Banking guarantee pill
        Container(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
          decoration: BoxDecoration(
            color: AppTheme.sky.withValues(alpha: 0.10),
            borderRadius: BorderRadius.circular(14),
            border: Border.all(color: AppTheme.sky.withValues(alpha: 0.35)),
          ),
          child: Row(
            children: [
              const Icon(
                Icons.verified_user_rounded,
                color: AppTheme.sky,
                size: 20,
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Text(
                  'UPI & Banking Zero-Touch active: ${status.zeroTouchCount} payment rules excluded at OS level.',
                  style: const TextStyle(
                    fontSize: 12.5,
                    color: AppTheme.textPrimary,
                    fontWeight: FontWeight.w500,
                  ),
                ),
              ),
            ],
          ),
        ),

        // Conflict warnings
        if (status.otherVpnActive) ...[
          const SizedBox(height: 10),
          _WarningBanner(
            icon: Icons.vpn_lock_rounded,
            color: AppTheme.amber,
            text: 'Another VPN app is currently active. Android allows only one VPN at a time.',
            actionLabel: 'Open VPN',
            onTap: () => bridge.openVpnSettings(),
          ),
        ],
        if (status.privateDnsHost != null &&
            status.privateDnsHost!.isNotEmpty) ...[
          const SizedBox(height: 10),
          _WarningBanner(
            icon: Icons.dns_rounded,
            color: AppTheme.amber,
            text:
                'Private DNS (${status.privateDnsHost}) is set manually. Switch to Off or Automatic for best per-app blocking.',
          ),
        ],
        if (!status.ignoringBatteryOptimizations) ...[
          const SizedBox(height: 10),
          _WarningBanner(
            icon: Icons.battery_alert_rounded,
            color: AppTheme.crimson,
            text:
                '${status.manufacturer} battery saver may stop TrackGuard in the background.',
            actionLabel: 'Allow',
            onTap: () => bridge.requestBatteryOptimizationExemption(),
          ),
        ],

        const SizedBox(height: 16),
        // Global mode selector
        Card(
          child: Padding(
            padding: const EdgeInsets.all(14),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  'Global Blocking Mode (All Apps)',
                  style: TextStyle(fontSize: 14, fontWeight: FontWeight.w700),
                ),
                const SizedBox(height: 4),
                const Text(
                  'Applies to every app except Zero-Touch UPI/banking and custom overrides.',
                  style: TextStyle(fontSize: 11.5, color: AppTheme.slate),
                ),
                const SizedBox(height: 12),
                Row(
                  children: [
                    Expanded(
                      child: _ModeOptionTile(
                        title: 'Standard',
                        subtitle: 'Ads, Retargeting, Attribution',
                        selected: status.globalMode == 'standard',
                        color: AppTheme.emerald,
                        onTap: () => onChangeGlobalMode('standard'),
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: _ModeOptionTile(
                        title: 'Strict',
                        subtitle: '+ Analytics, OEM Telemetry, DoT',
                        selected: status.globalMode == 'strict',
                        color: AppTheme.amber,
                        onTap: () => onChangeGlobalMode('strict'),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),

        const SizedBox(height: 16),
        // Stats grid
        Row(
          children: [
            Expanded(
              child: StatCard(
                label: 'Blocked Today',
                value: '${stats.blockedToday}',
                icon: Icons.block_rounded,
                accent: AppTheme.crimson,
                subtitle: stats.cnameCaughtToday > 0
                    ? '${stats.cnameCaughtToday} CNAME-cloaked'
                    : 'Trackers & ads stopped',
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: StatCard(
                label: 'Apps Tracked',
                value: '${stats.appsTrackedToday}',
                icon: Icons.apps_rounded,
                accent: AppTheme.amber,
                subtitle: 'Tried contacting trackers',
              ),
            ),
          ],
        ),
        const SizedBox(height: 10),
        Row(
          children: [
            Expanded(
              child: StatCard(
                label: 'High-Risk Apps',
                value: '$highRiskAppCount',
                icon: Icons.warning_amber_rounded,
                accent: AppTheme.crimson,
                subtitle: 'Of $totalScannedApps audited',
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: StatCard(
                label: 'Allowed Today',
                value: '${stats.allowedToday}',
                icon: Icons.check_circle_outline_rounded,
                accent: AppTheme.emerald,
                subtitle: 'Normal app traffic',
              ),
            ),
          ],
        ),

        if (stats.topApps.isNotEmpty) ...[
          const SizedBox(height: 16),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(14),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text(
                    'Most Blocked Apps Today',
                    style: TextStyle(fontSize: 14, fontWeight: FontWeight.w700),
                  ),
                  const SizedBox(height: 8),
                  for (final app in stats.topApps)
                    ListTile(
                      dense: true,
                      contentPadding: EdgeInsets.zero,
                      title: Text(
                        app.appLabel,
                        style: const TextStyle(fontWeight: FontWeight.w600),
                      ),
                      subtitle: Text(
                        app.packageName,
                        style: const TextStyle(
                          fontSize: 11,
                          color: AppTheme.slate,
                        ),
                      ),
                      trailing: Text(
                        '${app.blockedCount} blocked',
                        style: const TextStyle(
                          color: AppTheme.crimson,
                          fontWeight: FontWeight.w700,
                          fontSize: 12,
                        ),
                      ),
                      onTap: () => onOpenAppByPackage(app.packageName),
                    ),
                ],
              ),
            ),
          ),
        ],

        if (stats.topOwners.isNotEmpty) ...[
          const SizedBox(height: 12),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(14),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text(
                    'Top Tracker Companies Stopped',
                    style: TextStyle(fontSize: 14, fontWeight: FontWeight.w700),
                  ),
                  const SizedBox(height: 10),
                  Wrap(
                    spacing: 8,
                    runSpacing: 8,
                    children: [
                      for (final o in stats.topOwners)
                        Chip(
                          backgroundColor: AppTheme.surfaceAlt,
                          side: const BorderSide(color: AppTheme.border),
                          label: Text(
                            '${o.owner} • ${o.blockedCount}',
                            style: const TextStyle(
                              fontSize: 12,
                              color: AppTheme.textPrimary,
                            ),
                          ),
                        ),
                    ],
                  ),
                ],
              ),
            ),
          ),
        ],

        const SizedBox(height: 12),
        // Honest education card for cross-app retargeting
        Card(
          child: Padding(
            padding: const EdgeInsets.all(14),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Row(
                  children: [
                    Icon(
                      Icons.lightbulb_outline_rounded,
                      color: AppTheme.sky,
                      size: 18,
                    ),
                    SizedBox(width: 8),
                    Text(
                      'Cut Cross-App Ads Even Deeper',
                      style: TextStyle(
                        fontSize: 13.5,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 6),
                const Text(
                  'TrackGuard blocks 3rd-party SDKs (Meta Ads, AppsFlyer, Criteo, DoubleClick) inside shopping apps. '
                  'To stop server-to-server matching too, delete your Android Advertising ID.',
                  style: TextStyle(
                    fontSize: 12,
                    color: AppTheme.slate,
                    height: 1.4,
                  ),
                ),
                const SizedBox(height: 10),
                Wrap(
                  spacing: 8,
                  children: [
                    OutlinedButton.icon(
                      onPressed: () => bridge.openAdsSettings(),
                      icon: const Icon(Icons.fingerprint_rounded, size: 16),
                      label: const Text('Advertising ID Settings'),
                    ),
                    OutlinedButton.icon(
                      onPressed: () => bridge.openPrivacyDashboard(),
                      icon: const Icon(Icons.privacy_tip_outlined, size: 16),
                      label: const Text('OS Privacy Dashboard'),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),
      ],
    );
  }
}

class _ModeOptionTile extends StatelessWidget {
  const _ModeOptionTile({
    required this.title,
    required this.subtitle,
    required this.selected,
    required this.color,
    required this.onTap,
  });

  final String title;
  final String subtitle;
  final bool selected;
  final Color color;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return InkWell(
      borderRadius: BorderRadius.circular(14),
      onTap: onTap,
      child: Container(
        padding: const EdgeInsets.all(12),
        decoration: BoxDecoration(
          color: selected ? color.withValues(alpha: 0.14) : AppTheme.surfaceAlt,
          borderRadius: BorderRadius.circular(14),
          border: Border.all(
            color: selected ? color : AppTheme.border,
            width: selected ? 1.5 : 1,
          ),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Text(
                  title,
                  style: TextStyle(
                    fontSize: 13.5,
                    fontWeight: FontWeight.w700,
                    color: selected ? color : AppTheme.textPrimary,
                  ),
                ),
                const Spacer(),
                if (selected)
                  Icon(Icons.check_circle_rounded, color: color, size: 16),
              ],
            ),
            const SizedBox(height: 4),
            Text(
              subtitle,
              style: const TextStyle(fontSize: 11, color: AppTheme.slate),
            ),
          ],
        ),
      ),
    );
  }
}

class _WarningBanner extends StatelessWidget {
  const _WarningBanner({
    required this.icon,
    required this.color,
    required this.text,
    this.actionLabel,
    this.onTap,
  });

  final IconData icon;
  final Color color;
  final String text;
  final String? actionLabel;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.12),
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: color.withValues(alpha: 0.45)),
      ),
      child: Row(
        children: [
          Icon(icon, color: color, size: 20),
          const SizedBox(width: 10),
          Expanded(
            child: Text(
              text,
              style: const TextStyle(
                fontSize: 12,
                color: AppTheme.textPrimary,
                height: 1.3,
              ),
            ),
          ),
          if (actionLabel != null && onTap != null)
            TextButton(
              onPressed: onTap,
              child: Text(
                actionLabel!,
                style: TextStyle(color: color, fontWeight: FontWeight.w700),
              ),
            ),
        ],
      ),
    );
  }
}
