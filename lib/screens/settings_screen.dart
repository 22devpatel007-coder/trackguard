import 'package:flutter/material.dart';

import '../models/trackguard_models.dart';
import '../services/trackguard_bridge.dart';
import '../theme/app_theme.dart';

/// Clean Black & White Settings screen.
/// Technical controls are tucked neatly inside a collapsible "Advanced" section.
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
              ? 'Blocklists updated (${res['count']} domains).'
              : 'Could not update lists. Offline list is still active.',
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
        title: Text(isAllow ? 'Allow website' : 'Block website'),
        content: TextField(
          controller: ctrl,
          autofocus: true,
          decoration: const InputDecoration(hintText: 'example.com'),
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
        // Privacy Shortcuts
        Card(
          child: Column(
            children: [
              ListTile(
                title: const Text(
                  'Delete Advertising ID',
                  style: TextStyle(fontWeight: FontWeight.w600),
                ),
                subtitle: const Text(
                  'Stops cross-app ad matching across shopping & social apps.',
                  style: TextStyle(fontSize: 12, color: AppTheme.textSecondary),
                ),
                trailing: const Icon(
                  Icons.chevron_right_rounded,
                  color: AppTheme.textSecondary,
                ),
                onTap: () => widget.bridge.openAdsSettings(),
              ),
              const Divider(),
              ListTile(
                title: const Text(
                  'Android Privacy Dashboard',
                  style: TextStyle(fontWeight: FontWeight.w600),
                ),
                subtitle: const Text(
                  'See exact time apps used camera, mic, or location.',
                  style: TextStyle(fontSize: 12, color: AppTheme.textSecondary),
                ),
                trailing: const Icon(
                  Icons.chevron_right_rounded,
                  color: AppTheme.textSecondary,
                ),
                onTap: () => widget.bridge.openPrivacyDashboard(),
              ),
              const Divider(),
              ListTile(
                title: const Text(
                  'Keep running in background',
                  style: TextStyle(fontWeight: FontWeight.w600),
                ),
                subtitle: Text(
                  status.ignoringBatteryOptimizations
                      ? 'Battery saver allowed.'
                      : 'Tap so ${status.manufacturer} does not stop TrackGuard.',
                  style: const TextStyle(
                    fontSize: 12,
                    color: AppTheme.textSecondary,
                  ),
                ),
                trailing: const Icon(
                  Icons.chevron_right_rounded,
                  color: AppTheme.textSecondary,
                ),
                onTap: () =>
                    widget.bridge.requestBatteryOptimizationExemption(),
              ),
              const Divider(),
              ListTile(
                title: const Text(
                  'Always-On VPN',
                  style: TextStyle(fontWeight: FontWeight.w600),
                ),
                subtitle: const Text(
                  'Open phone VPN settings to keep TrackGuard always on.',
                  style: TextStyle(fontSize: 12, color: AppTheme.textSecondary),
                ),
                trailing: const Icon(
                  Icons.chevron_right_rounded,
                  color: AppTheme.textSecondary,
                ),
                onTap: () => widget.bridge.openVpnSettings(),
              ),
            ],
          ),
        ),

        const SizedBox(height: 12),

        // What to block
        Card(
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    const Expanded(
                      child: Text(
                        'What to block',
                        style: TextStyle(
                          fontSize: 15,
                          fontWeight: FontWeight.w700,
                          color: AppTheme.textPrimary,
                        ),
                      ),
                    ),
                    OutlinedButton(
                      onPressed: _refreshingList ? null : _refreshBlocklists,
                      child: Text(
                        _refreshingList ? 'Updating...' : 'Update',
                        style: const TextStyle(fontSize: 12.5),
                      ),
                    ),
                  ],
                ),
                if (info != null) ...[
                  const SizedBox(height: 4),
                  Text(
                    '${info.totalRules} tracker rules active',
                    style: const TextStyle(
                      fontSize: 12,
                      color: AppTheme.textSecondary,
                    ),
                  ),
                  const SizedBox(height: 8),
                  for (final cat in info.categories)
                    SwitchListTile(
                      dense: true,
                      contentPadding: EdgeInsets.zero,
                      value: cat.enabled,
                      title: Text(
                        cat.label,
                        style: const TextStyle(
                          fontSize: 13.5,
                          fontWeight: FontWeight.w600,
                          color: AppTheme.textPrimary,
                        ),
                      ),
                      subtitle: Text(
                        cat.dataCollected.join(', '),
                        style: const TextStyle(
                          fontSize: 11.5,
                          color: AppTheme.textSecondary,
                        ),
                      ),
                      onChanged: (v) async {
                        await widget.bridge.setCategoryEnabled(cat.id, v);
                        widget.onRefreshAll();
                        await _load();
                      },
                    ),
                ],
              ],
            ),
          ),
        ),

        const SizedBox(height: 12),

        // Custom Allowed / Blocked websites
        Card(
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  'Custom rules',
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
                      child: OutlinedButton(
                        onPressed: () => _promptAddDomain(isAllow: true),
                        child: const Text('Allow site'),
                      ),
                    ),
                    const SizedBox(width: 8),
                    Expanded(
                      child: FilledButton(
                        onPressed: () => _promptAddDomain(isAllow: false),
                        child: const Text('Block site'),
                      ),
                    ),
                  ],
                ),
                if (_allowDomains.isNotEmpty) ...[
                  const SizedBox(height: 12),
                  const Text(
                    'Always allowed',
                    style: TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w700,
                      color: AppTheme.textSecondary,
                    ),
                  ),
                  const SizedBox(height: 6),
                  Wrap(
                    spacing: 6,
                    runSpacing: 4,
                    children: [
                      for (final d in _allowDomains)
                        InputChip(
                          label: Text(d),
                          onDeleted: () async {
                            await widget.bridge.removeCustomRule(d);
                            await _load();
                          },
                        ),
                    ],
                  ),
                ],
                if (_blockDomains.isNotEmpty) ...[
                  const SizedBox(height: 12),
                  const Text(
                    'Always blocked',
                    style: TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w700,
                      color: AppTheme.textSecondary,
                    ),
                  ),
                  const SizedBox(height: 6),
                  Wrap(
                    spacing: 6,
                    runSpacing: 4,
                    children: [
                      for (final d in _blockDomains)
                        InputChip(
                          label: Text(d),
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

        // Advanced technical switches tucked away cleanly
        Card(
          child: Theme(
            data: Theme.of(context).copyWith(dividerColor: Colors.transparent),
            child: ExpansionTile(
              title: const Text(
                'Advanced',
                style: TextStyle(
                  fontSize: 15,
                  fontWeight: FontWeight.w700,
                  color: AppTheme.textPrimary,
                ),
              ),
              subtitle: const Text(
                'Network engine options & optional usage access',
                style: TextStyle(fontSize: 12, color: AppTheme.textSecondary),
              ),
              iconColor: AppTheme.white,
              collapsedIconColor: AppTheme.textSecondary,
              children: [
                const Divider(),
                SwitchListTile(
                  value: status.routeIpv6,
                  title: const Text('Filter IPv6 traffic'),
                  subtitle: const Text(
                    'Prevents leaks on IPv6 mobile networks.',
                    style: TextStyle(
                      fontSize: 12,
                      color: AppTheme.textSecondary,
                    ),
                  ),
                  onChanged: (v) async {
                    await widget.bridge.setEngineOption('routeIpv6', v);
                    widget.onRefreshAll();
                  },
                ),
                SwitchListTile(
                  value: status.blockQuic,
                  title: const Text('Fallback QUIC to TCP'),
                  subtitle: const Text(
                    'Helps inspect encrypted tracker domains reliably.',
                    style: TextStyle(
                      fontSize: 12,
                      color: AppTheme.textSecondary,
                    ),
                  ),
                  onChanged: (v) async {
                    await widget.bridge.setEngineOption('blockQuic', v);
                    widget.onRefreshAll();
                  },
                ),
                SwitchListTile(
                  value: status.blockDotDoh,
                  title: const Text('Block DNS bypass in Strong mode'),
                  subtitle: const Text(
                    'Stops tracker SDKs using private DNS servers.',
                    style: TextStyle(
                      fontSize: 12,
                      color: AppTheme.textSecondary,
                    ),
                  ),
                  onChanged: (v) async {
                    await widget.bridge.setEngineOption('blockDotDoh', v);
                    widget.onRefreshAll();
                  },
                ),
                ListTile(
                  title: const Text('Usage Access (Optional)'),
                  subtitle: Text(
                    status.hasUsageAccess ? 'Enabled' : 'Off',
                    style: const TextStyle(
                      fontSize: 12,
                      color: AppTheme.textSecondary,
                    ),
                  ),
                  trailing: const Icon(
                    Icons.chevron_right_rounded,
                    color: AppTheme.textSecondary,
                  ),
                  onTap: () => widget.bridge.openUsageAccessSettings(),
                ),
              ],
            ),
          ),
        ),
      ],
    );
  }
}
