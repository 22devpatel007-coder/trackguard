import 'package:flutter/material.dart';

import '../models/trackguard_models.dart';
import '../services/trackguard_bridge.dart';
import '../theme/app_theme.dart';
import '../widgets/shield_toggle_card.dart';
import '../widgets/stat_card.dart';

/// Clean, simple Home screen — understandable in 2 seconds.
class DashboardScreen extends StatelessWidget {
  const DashboardScreen({
    super.key,
    required this.status,
    required this.stats,
    required this.totalScannedApps,
    required this.busy,
    required this.bridge,
    required this.onToggleVpn,
    required this.onPause5m,
    required this.onResume,
    required this.onChangeGlobalMode,
    required this.onOpenDataPermsTab,
    required this.onOpenAppByPackage,
  });

  final ProtectionStatus status;
  final TodayStats stats;
  final int totalScannedApps;
  final bool busy;
  final TrackGuardBridge bridge;
  final VoidCallback onToggleVpn;
  final VoidCallback onPause5m;
  final VoidCallback onResume;
  final ValueChanged<String> onChangeGlobalMode;
  final VoidCallback onOpenDataPermsTab;
  final ValueChanged<String> onOpenAppByPackage;

  @override
  Widget build(BuildContext context) {
    return ListView(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 28),
      children: [
        ShieldToggleCard(
          isRunning: status.isRunning,
          isPaused: status.isPaused,
          busy: busy,
          onToggle: onToggleVpn,
          onPause5m: onPause5m,
          onResume: onResume,
        ),
        const SizedBox(height: 12),

        // Clear plain-English payment safety note
        Container(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
          decoration: BoxDecoration(
            color: AppTheme.surface,
            borderRadius: BorderRadius.circular(14),
            border: Border.all(color: AppTheme.border),
          ),
          child: Row(
            children: [
              const Icon(
                Icons.verified_user_outlined,
                color: AppTheme.white,
                size: 18,
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Text(
                  'Payment & UPI apps are untouched (${status.zeroTouchCount} apps excluded).',
                  style: const TextStyle(
                    fontSize: 13,
                    color: AppTheme.textPrimary,
                  ),
                ),
              ),
            ],
          ),
        ),

        // Plain conflict notices (shown only when relevant)
        if (status.otherVpnActive) ...[
          const SizedBox(height: 10),
          _NoticeCard(
            text: 'Another VPN is ON. Android allows only one VPN at a time.',
            actionLabel: 'Open VPN',
            onTap: () => bridge.openVpnSettings(),
          ),
        ],
        if (status.privateDnsHost != null &&
            status.privateDnsHost!.isNotEmpty) ...[
          const SizedBox(height: 10),
          _NoticeCard(
            text:
                'Private DNS (${status.privateDnsHost}) is turned on. Set it to Off or Automatic for best blocking.',
          ),
        ],
        if (!status.ignoringBatteryOptimizations) ...[
          const SizedBox(height: 10),
          _NoticeCard(
            text: 'Battery saver may turn TrackGuard off in the background.',
            actionLabel: 'Fix',
            onTap: () => bridge.requestBatteryOptimizationExemption(),
          ),
        ],

        const SizedBox(height: 16),

        // Simple 2-number summary
        Row(
          children: [
            Expanded(
              child: StatCard(
                label: 'Blocked today',
                value: '${stats.blockedToday}',
                subtitle: 'Trackers & ads stopped',
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: StatCard(
                label: 'Apps tracked',
                value: '${stats.appsTrackedToday}',
                subtitle: 'Out of $totalScannedApps apps',
              ),
            ),
          ],
        ),

        const SizedBox(height: 12),

        // Direct shortcut to the requested Data & Permissions screen
        Card(
          child: ListTile(
            contentPadding: const EdgeInsets.symmetric(
              horizontal: 16,
              vertical: 6,
            ),
            leading: const Icon(
              Icons.visibility_outlined,
              color: AppTheme.white,
            ),
            title: const Text(
              'See app data & permissions',
              style: TextStyle(
                fontWeight: FontWeight.w700,
                fontSize: 15,
                color: AppTheme.textPrimary,
              ),
            ),
            subtitle: const Text(
              'Check what data each app tracks and which permissions it takes.',
              style: TextStyle(fontSize: 12.5, color: AppTheme.textSecondary),
            ),
            trailing: const Icon(
              Icons.arrow_forward_rounded,
              color: AppTheme.white,
            ),
            onTap: onOpenDataPermsTab,
          ),
        ),

        const SizedBox(height: 12),

        // Simple Normal / Strong choice
        Card(
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  'Blocking level',
                  style: TextStyle(
                    fontSize: 15,
                    fontWeight: FontWeight.w700,
                    color: AppTheme.textPrimary,
                  ),
                ),
                const SizedBox(height: 10),
                Row(
                  children: [
                    Expanded(
                      child: _LevelButton(
                        title: 'Normal',
                        subtitle: 'Blocks ads & trackers',
                        selected: status.globalMode == 'standard',
                        onTap: () => onChangeGlobalMode('standard'),
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: _LevelButton(
                        title: 'Strong',
                        subtitle: 'Also blocks analytics',
                        selected: status.globalMode == 'strict',
                        onTap: () => onChangeGlobalMode('strict'),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),

        if (stats.topApps.isNotEmpty) ...[
          const SizedBox(height: 16),
          const Padding(
            padding: EdgeInsets.only(left: 4, bottom: 8),
            child: Text(
              'Most blocked today',
              style: TextStyle(
                fontSize: 14,
                fontWeight: FontWeight.w700,
                color: AppTheme.textPrimary,
              ),
            ),
          ),
          Card(
            child: Column(
              children: [
                for (int i = 0; i < stats.topApps.take(3).length; i++) ...[
                  if (i > 0) const Divider(),
                  ListTile(
                    title: Text(
                      stats.topApps[i].appLabel,
                      style: const TextStyle(
                        fontWeight: FontWeight.w600,
                        fontSize: 14.5,
                        color: AppTheme.textPrimary,
                      ),
                    ),
                    trailing: Text(
                      '${stats.topApps[i].blockedCount} blocked',
                      style: const TextStyle(
                        fontSize: 12.5,
                        color: AppTheme.textSecondary,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    onTap: () =>
                        onOpenAppByPackage(stats.topApps[i].packageName),
                  ),
                ],
              ],
            ),
          ),
        ],
      ],
    );
  }
}

class _LevelButton extends StatelessWidget {
  const _LevelButton({
    required this.title,
    required this.subtitle,
    required this.selected,
    required this.onTap,
  });

  final String title;
  final String subtitle;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return InkWell(
      borderRadius: BorderRadius.circular(12),
      onTap: onTap,
      child: Container(
        padding: const EdgeInsets.all(14),
        decoration: BoxDecoration(
          color: selected ? AppTheme.white : AppTheme.bg,
          borderRadius: BorderRadius.circular(12),
          border: Border.all(
            color: selected ? AppTheme.white : AppTheme.borderStrong,
          ),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              title,
              style: TextStyle(
                fontSize: 14.5,
                fontWeight: FontWeight.w700,
                color: selected ? AppTheme.black : AppTheme.textPrimary,
              ),
            ),
            const SizedBox(height: 2),
            Text(
              subtitle,
              style: TextStyle(
                fontSize: 11.5,
                color: selected ? Colors.black87 : AppTheme.textSecondary,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _NoticeCard extends StatelessWidget {
  const _NoticeCard({required this.text, this.actionLabel, this.onTap});

  final String text;
  final String? actionLabel;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
      decoration: BoxDecoration(
        color: AppTheme.surfaceElevated,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: AppTheme.borderStrong),
      ),
      child: Row(
        children: [
          const Icon(
            Icons.info_outline_rounded,
            color: AppTheme.white,
            size: 18,
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Text(
              text,
              style: const TextStyle(
                fontSize: 12.5,
                color: AppTheme.textPrimary,
              ),
            ),
          ),
          if (actionLabel != null && onTap != null)
            TextButton(
              onPressed: onTap,
              child: Text(
                actionLabel!,
                style: const TextStyle(fontWeight: FontWeight.w700),
              ),
            ),
        ],
      ),
    );
  }
}
