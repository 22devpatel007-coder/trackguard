import 'package:flutter/material.dart';

import '../models/trackguard_models.dart';
import '../services/trackguard_bridge.dart';
import '../theme/app_theme.dart';

class SettingsScreen extends StatefulWidget {
  const SettingsScreen({
    super.key,
    required this.status,
    required this.bridge,
    required this.onRefreshAll,
  });

  final ProtectionStatus status;
  final TrackGuardBridge bridge;
  final VoidCallback onRefreshAll;

  @override
  State<SettingsScreen> createState() => _SettingsScreenState();
}

class _SettingsScreenState extends State<SettingsScreen> {
  BlocklistInfo? _blocklist;
  List<String> _allowDomains = [];
  List<String> _blockDomains = [];
  bool _refreshingList = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    final info = await widget.bridge.getBlocklistInfo();
    final rules = await widget.bridge.getCustomRules();
    if (!mounted) return;
    setState(() {
      _blocklist = info;
      _allowDomains = rules['allowDomains'] ?? [];
      _blockDomains = rules['blockDomains'] ?? [];
    });
  }

  Future<void> _refreshBlocklists() async {
    setState(() => _refreshingList = true);
    final res = await widget.bridge.refreshBlocklists();
    if (!mounted) return;
    setState(() => _refreshingList = false);
    final ok = res['ok'] == true;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          ok
              ? 'Updated community lists: ${res['count']} domains merged.'
              : 'Refresh failed (kept offline list safely): ${res['error']}',
        ),
      ),
    );
    await _load();
  }

  Future<void> _promptAddDomain({required bool isAllow}) async {
    final ctrl = TextEditingController();
    final domain = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AppTheme.surface,
        title: Text(isAllow ? 'Allow Custom Domain' : 'Block Custom Domain'),
        content: TextField(
          controller: ctrl,
          autofocus: true,
          decoration: const InputDecoration(
            hintText: 'e.g. tracker.example.com',
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, ctrl.text.trim()),
            child: Text(isAllow ? 'Allow' : 'Block'),
          ),
        ],
      ),
    );
    if (domain == null || domain.isEmpty) return;
    if (isAllow) {
      await widget.bridge.allowDomain(domain);
    } else {
      await widget.bridge.blockDomain(domain);
    }
    widget.onRefreshAll();
    await _load();
  }

  @override
  Widget build(BuildContext context) {
    final status = widget.status;
    final info = _blocklist;

    return ListView(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 32),
      children: [
        // Packet Engine Controls
        Card(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Padding(
                padding: EdgeInsets.fromLTRB(16, 14, 16, 4),
                child: Text(
                  'Packet Engine Protections',
                  style: TextStyle(fontSize: 14.5, fontWeight: FontWeight.w700),
                ),
              ),
              SwitchListTile(
                value: status.routeIpv6,
                activeThumbColor: AppTheme.emerald,
                title: const Text('IPv6 Leak Protection'),
                subtitle: const Text(
                  'Routes IPv6 through local shield (important for Jio/Airtel).',
                  style: TextStyle(fontSize: 11.5, color: AppTheme.slate),
                ),
                onChanged: (v) async {
                  await widget.bridge.setEngineOption('routeIpv6', v);
                  widget.onRefreshAll();
                },
              ),
              SwitchListTile(
                value: status.blockQuic,
                activeThumbColor: AppTheme.emerald,
                title: const Text('Force QUIC (UDP 443) → TCP 443'),
                subtitle: const Text(
                  'Sends ICMP unreachable so apps fall back to inspectable TLS SNI.',
                  style: TextStyle(fontSize: 11.5, color: AppTheme.slate),
                ),
                onChanged: (v) async {
                  await widget.bridge.setEngineOption('blockQuic', v);
                  widget.onRefreshAll();
                },
              ),
              SwitchListTile(
                value: status.blockDotDoh,
                activeThumbColor: AppTheme.emerald,
                title: const Text('Block DoT / DoH Bypass (Strict Mode)'),
                subtitle: const Text(
                  'Stops tracker SDKs from bypassing inspection via port 853 or 1.1.1.1.',
                  style: TextStyle(fontSize: 11.5, color: AppTheme.slate),
                ),
                onChanged: (v) async {
                  await widget.bridge.setEngineOption('blockDotDoh', v);
                  widget.onRefreshAll();
                },
              ),
            ],
          ),
        ),

        const SizedBox(height: 12),
        // Blocklist categories & refresh
        Card(
          child: Padding(
            padding: const EdgeInsets.all(14),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    const Expanded(
                      child: Text(
                        'Tracker Blocklists',
                        style: TextStyle(
                          fontSize: 14.5,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                    ),
                    FilledButton.icon(
                      style: FilledButton.styleFrom(
                        backgroundColor: AppTheme.surfaceAlt,
                        foregroundColor: AppTheme.emerald,
                        padding: const EdgeInsets.symmetric(
                          horizontal: 12,
                          vertical: 6,
                        ),
                      ),
                      onPressed: _refreshingList ? null : _refreshBlocklists,
                      icon: _refreshingList
                          ? const SizedBox(
                              width: 14,
                              height: 14,
                              child: CircularProgressIndicator(
                                strokeWidth: 2,
                                color: AppTheme.emerald,
                              ),
                            )
                          : const Icon(Icons.refresh_rounded, size: 16),
                      label: const Text(
                        'Update Lists',
                        style: TextStyle(fontSize: 12),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 4),
                Text(
                  info == null
                      ? 'Loading bundled offline lists...'
                      : 'Active: ${info.totalRules} domain rules (${info.externalDomainCount} community) • v${info.version}',
                  style: const TextStyle(fontSize: 11.5, color: AppTheme.slate),
                ),
                const SizedBox(height: 8),
                if (info != null)
                  for (final cat in info.categories)
                    SwitchListTile(
                      dense: true,
                      contentPadding: EdgeInsets.zero,
                      value: cat.enabled,
                      activeThumbColor: cat.defaultStrictOnly
                          ? AppTheme.amber
                          : AppTheme.emerald,
                      title: Text(
                        '${cat.label}${cat.defaultStrictOnly ? ' (Strict)' : ''}',
                        style: const TextStyle(
                          fontSize: 13,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                      subtitle: Text(
                        cat.dataCollected.join(' • '),
                        style: const TextStyle(
                          fontSize: 10.5,
                          color: AppTheme.slate,
                        ),
                      ),
                      onChanged: (v) async {
                        await widget.bridge.setCategoryEnabled(cat.id, v);
                        widget.onRefreshAll();
                        await _load();
                      },
                    ),
              ],
            ),
          ),
        ),

        const SizedBox(height: 12),
        // Custom Domain Overrides
        Card(
          child: Padding(
            padding: const EdgeInsets.all(14),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  'Custom Domain Rules',
                  style: TextStyle(fontSize: 14.5, fontWeight: FontWeight.w700),
                ),
                const SizedBox(height: 10),
                Row(
                  children: [
                    Expanded(
                      child: OutlinedButton.icon(
                        onPressed: () => _promptAddDomain(isAllow: true),
                        icon: const Icon(
                          Icons.check_rounded,
                          size: 16,
                          color: AppTheme.emerald,
                        ),
                        label: const Text('Add Allow'),
                      ),
                    ),
                    const SizedBox(width: 8),
                    Expanded(
                      child: OutlinedButton.icon(
                        onPressed: () => _promptAddDomain(isAllow: false),
                        icon: const Icon(
                          Icons.block_rounded,
                          size: 16,
                          color: AppTheme.crimson,
                        ),
                        label: const Text('Add Block'),
                      ),
                    ),
                  ],
                ),
                if (_allowDomains.isNotEmpty) ...[
                  const SizedBox(height: 10),
                  const Text(
                    'Allowed Domains',
                    style: TextStyle(
                      fontSize: 11.5,
                      color: AppTheme.emerald,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                  Wrap(
                    spacing: 6,
                    children: [
                      for (final d in _allowDomains)
                        InputChip(
                          label: Text(
                            d,
                            style: const TextStyle(fontSize: 11.5),
                          ),
                          onDeleted: () async {
                            await widget.bridge.removeCustomRule(d);
                            await _load();
                          },
                        ),
                    ],
                  ),
                ],
                if (_blockDomains.isNotEmpty) ...[
                  const SizedBox(height: 10),
                  const Text(
                    'Blocked Domains',
                    style: TextStyle(
                      fontSize: 11.5,
                      color: AppTheme.crimson,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                  Wrap(
                    spacing: 6,
                    children: [
                      for (final d in _blockDomains)
                        InputChip(
                          label: Text(
                            d,
                            style: const TextStyle(fontSize: 11.5),
                          ),
                          onDeleted: () async {
                            await widget.bridge.removeCustomRule(d);
                            await _load();
                          },
                        ),
                    ],
                  ),
                ],
              ],
            ),
          ),
        ),

        const SizedBox(height: 12),
        // Health Check & OEM Survival
        Card(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Padding(
                padding: EdgeInsets.fromLTRB(16, 14, 16, 4),
                child: Text(
                  'Protection Health & Privacy Checklist',
                  style: TextStyle(fontSize: 14.5, fontWeight: FontWeight.w700),
                ),
              ),
              ListTile(
                leading: Icon(
                  status.ignoringBatteryOptimizations
                      ? Icons.battery_saver_rounded
                      : Icons.battery_alert_rounded,
                  color: status.ignoringBatteryOptimizations
                      ? AppTheme.emerald
                      : AppTheme.crimson,
                ),
                title: const Text('Battery Optimization'),
                subtitle: Text(
                  status.ignoringBatteryOptimizations
                      ? 'Unrestricted — safe from ${status.manufacturer} background killer.'
                      : 'Restricted — tap to allow background running.',
                  style: const TextStyle(fontSize: 11.5, color: AppTheme.slate),
                ),
                trailing: const Icon(
                  Icons.chevron_right_rounded,
                  color: AppTheme.slate,
                ),
                onTap: () =>
                    widget.bridge.requestBatteryOptimizationExemption(),
              ),
              ListTile(
                leading: const Icon(Icons.vpn_key_rounded, color: AppTheme.sky),
                title: const Text('Always-On VPN Settings'),
                subtitle: const Text(
                  'Enable Always-On VPN for TrackGuard in Android Settings.',
                  style: TextStyle(fontSize: 11.5, color: AppTheme.slate),
                ),
                trailing: const Icon(
                  Icons.chevron_right_rounded,
                  color: AppTheme.slate,
                ),
                onTap: () => widget.bridge.openVpnSettings(),
              ),
              ListTile(
                leading: const Icon(
                  Icons.fingerprint_rounded,
                  color: AppTheme.amber,
                ),
                title: const Text('Delete Android Advertising ID'),
                subtitle: const Text(
                  'Breaks cross-app retargeting ID used by Meta/Google/Amazon.',
                  style: TextStyle(fontSize: 11.5, color: AppTheme.slate),
                ),
                trailing: const Icon(
                  Icons.chevron_right_rounded,
                  color: AppTheme.slate,
                ),
                onTap: () => widget.bridge.openAdsSettings(),
              ),
              ListTile(
                leading: const Icon(
                  Icons.privacy_tip_outlined,
                  color: AppTheme.emerald,
                ),
                title: const Text('OS Privacy Dashboard'),
                subtitle: const Text(
                  'See exact camera, mic & location access timestamps.',
                  style: TextStyle(fontSize: 11.5, color: AppTheme.slate),
                ),
                trailing: const Icon(
                  Icons.chevron_right_rounded,
                  color: AppTheme.slate,
                ),
                onTap: () => widget.bridge.openPrivacyDashboard(),
              ),
              ListTile(
                leading: Icon(
                  status.hasUsageAccess
                      ? Icons.insights_rounded
                      : Icons.history_toggle_off_rounded,
                  color: status.hasUsageAccess
                      ? AppTheme.emerald
                      : AppTheme.slate,
                ),
                title: const Text('Optional: Usage Access Context'),
                subtitle: Text(
                  status.hasUsageAccess
                      ? 'Granted — shows when apps were recently used.'
                      : 'Optional OS toggle for recency insights.',
                  style: const TextStyle(fontSize: 11.5, color: AppTheme.slate),
                ),
                trailing: const Icon(
                  Icons.chevron_right_rounded,
                  color: AppTheme.slate,
                ),
                onTap: () => widget.bridge.openUsageAccessSettings(),
              ),
            ],
          ),
        ),
      ],
    );
  }
}
