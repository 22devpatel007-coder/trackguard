import 'package:flutter/material.dart';

import '../models/trackguard_models.dart';
import '../services/trackguard_bridge.dart';
import '../theme/app_theme.dart';
import '../widgets/risk_badge.dart';

/// Clean Black & White detail view for one app.
class AppDetailScreen extends StatefulWidget {
  const AppDetailScreen({
    super.key,
    required this.packageName,
    required this.bridge,
    required this.onChanged,
  });

  final String packageName;
  final TrackGuardBridge bridge;
  final VoidCallback onChanged;

  @override
  State<AppDetailScreen> createState() => _AppDetailScreenState();
}

class _AppDetailScreenState extends State<AppDetailScreen> {
  AppAuditItem? _app;
  bool _loading = true;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    setState(() => _loading = true);
    final item = await widget.bridge.inspectApp(widget.packageName);
    if (!mounted) return;
    setState(() {
      _app = item;
      _loading = false;
    });
  }

  Future<void> _setMode(String? mode) async {
    await widget.bridge.setAppMode(widget.packageName, mode);
    widget.onChanged();
    await _load();
  }

  Future<void> _toggleZeroTouch(bool exclude) async {
    if (!exclude && (_app?.isZeroTouchPayment == true)) {
      final confirm = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          backgroundColor: AppTheme.surface,
          title: const Text('Turn off Payment Safe mode?'),
          content: Text(
            '${_app!.appLabel} is currently untouched so payments and UPI always work. Turn it off?',
            style: const TextStyle(color: AppTheme.textSecondary),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('Keep Safe'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('Turn Off'),
            ),
          ],
        ),
      );
      if (confirm != true) return;
    }
    await widget.bridge.setZeroTouchPackage(widget.packageName, exclude);
    widget.onChanged();
    await _load();
  }

  Future<void> _allowDomain(String domain) async {
    await widget.bridge.allowDomain(domain);
    if (!mounted) return;
    ScaffoldMessenger.of(context)
        .showSnackBar(SnackBar(content: Text('Allowed $domain')));
    widget.onChanged();
    await _load();
  }

  @override
  Widget build(BuildContext context) {
    final app = _app;
    return Scaffold(
      appBar: AppBar(title: Text(app?.appLabel ?? widget.packageName)),
      body: _loading || app == null
          ? const Center(
              child: CircularProgressIndicator(color: AppTheme.white),
            )
          : ListView(
              padding: const EdgeInsets.fromLTRB(16, 8, 16, 32),
              children: [
                // Header card
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(
                                    app.appLabel,
                                    style: const TextStyle(
                                      fontSize: 20,
                                      fontWeight: FontWeight.w800,
                                      color: AppTheme.textPrimary,
                                    ),
                                  ),
                                  const SizedBox(height: 2),
                                  Text(
                                    app.packageName,
                                    style: const TextStyle(
                                      fontSize: 12,
                                      color: AppTheme.textSecondary,
                                    ),
                                  ),
                                ],
                              ),
                            ),
                            RiskBadge(
                              level: app.isZeroTouchPayment
                                  ? 'safe'
                                  : app.riskLevel,
                              labelOverride: app.isZeroTouchPayment
                                  ? 'UPI SAFE'
                                  : '${app.riskLevel.toUpperCase()} RISK',
                            ),
                          ],
                        ),
                        const SizedBox(height: 14),
                        SizedBox(
                          width: double.infinity,
                          child: OutlinedButton.icon(
                            onPressed: () =>
                                widget.bridge.openAppSettings(app.packageName),
                            icon: const Icon(Icons.settings_outlined, size: 18),
                            label: const Text(
                              'Turn off permissions in Settings',
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                ),

                const SizedBox(height: 12),

                // Payment / UPI Safe toggle
                Card(
                  child: SwitchListTile(
                    value: app.isZeroTouchPayment,
                    onChanged: _toggleZeroTouch,
                    title: const Text(
                      'Payment / UPI Safe Bypass',
                      style: TextStyle(
                        fontWeight: FontWeight.w700,
                        fontSize: 14.5,
                        color: AppTheme.textPrimary,
                      ),
                    ),
                    subtitle: const Text(
                      'TrackGuard never touches this app.',
                      style: TextStyle(
                        fontSize: 12,
                        color: AppTheme.textSecondary,
                      ),
                    ),
                  ),
                ),

                // Per-app blocking controls
                if (!app.isZeroTouchPayment) ...[
                  const SizedBox(height: 12),
                  Card(
                    child: Padding(
                      padding: const EdgeInsets.all(16),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Row(
                            children: [
                              const Text(
                                'Tracking control',
                                style: TextStyle(
                                  fontSize: 15,
                                  fontWeight: FontWeight.w700,
                                  color: AppTheme.textPrimary,
                                ),
                              ),
                              const Spacer(),
                              if (app.hasCustomMode)
                                TextButton(
                                  onPressed: () => _setMode(null),
                                  child: const Text('Reset'),
                                ),
                            ],
                          ),
                          const SizedBox(height: 8),
                          Wrap(
                            spacing: 8,
                            runSpacing: 8,
                            children: [
                              _modeChip(
                                'standard',
                                'Block Trackers',
                                app.effectiveMode,
                              ),
                              _modeChip(
                                'strict',
                                'Extra Strict',
                                app.effectiveMode,
                              ),
                              _modeChip(
                                'firewall',
                                'No Internet',
                                app.effectiveMode,
                              ),
                              _modeChip(
                                'bypass',
                                'Allow App',
                                app.effectiveMode,
                              ),
                            ],
                          ),
                        ],
                      ),
                    ),
                  ),
                ],

                // Recovery panel
                if (app.recentBlockedDomains.isNotEmpty) ...[
                  const SizedBox(height: 12),
                  Card(
                    child: Padding(
                      padding: const EdgeInsets.all(16),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          const Text(
                            'App not working? Allow a domain',
                            style: TextStyle(
                              fontSize: 15,
                              fontWeight: FontWeight.w700,
                              color: AppTheme.textPrimary,
                            ),
                          ),
                          const SizedBox(height: 6),
                          for (final d in app.recentBlockedDomains)
                            ListTile(
                              dense: true,
                              contentPadding: EdgeInsets.zero,
                              title: Text(
                                d.domain,
                                style: const TextStyle(
                                  fontSize: 13.5,
                                  color: AppTheme.textPrimary,
                                ),
                              ),
                              subtitle: Text(
                                '${d.hits}x blocked',
                                style: const TextStyle(
                                  fontSize: 11.5,
                                  color: AppTheme.textSecondary,
                                ),
                              ),
                              trailing: OutlinedButton(
                                onPressed: () => _allowDomain(d.domain),
                                child: const Text('Allow'),
                              ),
                            ),
                        ],
                      ),
                    ),
                  ),
                ],

                const SizedBox(height: 12),

                // What data this app tracks
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          'Data this app tracks (${app.trackers.length} trackers)',
                          style: const TextStyle(
                            fontSize: 15,
                            fontWeight: FontWeight.w700,
                            color: AppTheme.textPrimary,
                          ),
                        ),
                        const SizedBox(height: 10),
                        if (app.trackers.isEmpty)
                          const Text(
                            'No known tracker SDKs found inside this app.',
                            style: TextStyle(
                              fontSize: 13,
                              color: AppTheme.textSecondary,
                            ),
                          )
                        else
                          for (int i = 0; i < app.trackers.length; i++) ...[
                            if (i > 0) ...[
                              const SizedBox(height: 10),
                              const Divider(),
                              const SizedBox(height: 10),
                            ],
                            Text(
                              app.trackers[i].name,
                              style: const TextStyle(
                                fontWeight: FontWeight.w700,
                                fontSize: 14,
                                color: AppTheme.textPrimary,
                              ),
                            ),
                            if (app.trackers[i].dataCollected.isNotEmpty) ...[
                              const SizedBox(height: 3),
                              Text(
                                app.trackers[i].dataCollected.join(', '),
                                style: const TextStyle(
                                  fontSize: 12.5,
                                  color: AppTheme.textSecondary,
                                ),
                              ),
                            ],
                          ],
                      ],
                    ),
                  ),
                ),

                const SizedBox(height: 12),

                // Permissions this app takes
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          'Permissions this app takes (${app.grantedPermissions.length})',
                          style: const TextStyle(
                            fontSize: 15,
                            fontWeight: FontWeight.w700,
                            color: AppTheme.textPrimary,
                          ),
                        ),
                        const SizedBox(height: 8),
                        if (app.grantedPermissions.isEmpty)
                          const Text(
                            'No sensitive permissions granted.',
                            style: TextStyle(
                              fontSize: 13,
                              color: AppTheme.textSecondary,
                            ),
                          )
                        else
                          for (
                            int i = 0;
                            i < app.grantedPermissions.length;
                            i++
                          ) ...[
                            if (i > 0) const Divider(),
                            ListTile(
                              dense: true,
                              contentPadding: EdgeInsets.zero,
                              title: Text(
                                app.grantedPermissions[i].label,
                                style: const TextStyle(
                                  fontWeight: FontWeight.w600,
                                  fontSize: 14,
                                  color: AppTheme.textPrimary,
                                ),
                              ),
                              subtitle: Text(
                                app.grantedPermissions[i].detail,
                                style: const TextStyle(
                                  fontSize: 12,
                                  color: AppTheme.textSecondary,
                                ),
                              ),
                              trailing: RiskBadge(
                                level: app.grantedPermissions[i].risk,
                              ),
                            ),
                          ],
                      ],
                    ),
                  ),
                ),
              ],
            ),
    );
  }

  Widget _modeChip(String mode, String label, String current) {
    final selected = current == mode;
    return ChoiceChip(
      label: Text(label),
      selected: selected,
      onSelected: (_) => _setMode(mode),
    );
  }
}
