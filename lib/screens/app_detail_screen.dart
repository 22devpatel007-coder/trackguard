import 'package:flutter/material.dart';

import '../models/trackguard_models.dart';
import '../services/trackguard_bridge.dart';
import '../theme/app_theme.dart';
import '../widgets/risk_badge.dart';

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
          title: const Text('Remove Payment Safety Bypass?'),
          content: Text(
            '${_app!.appLabel} is excluded at the OS level so payments/UPI never fail or trigger VPN warnings. '
            'Are you sure you want to filter it?',
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('Keep Safe'),
            ),
            FilledButton(
              style: FilledButton.styleFrom(
                backgroundColor: AppTheme.amber,
                foregroundColor: AppTheme.bg,
              ),
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('Disable Bypass'),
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
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text('Allowed $domain across TrackGuard')),
    );
    widget.onChanged();
    await _load();
  }

  @override
  Widget build(BuildContext context) {
    final app = _app;
    return Scaffold(
      appBar: AppBar(
        title: Text(app?.appLabel ?? widget.packageName),
        actions: [
          IconButton(
            tooltip: 'Open Android Permission Settings',
            onPressed: () => widget.bridge.openAppSettings(widget.packageName),
            icon: const Icon(Icons.settings_outlined),
          ),
        ],
      ),
      body: _loading || app == null
          ? const Center(
              child: CircularProgressIndicator(color: AppTheme.emerald),
            )
          : ListView(
              padding: const EdgeInsets.fromLTRB(16, 8, 16, 32),
              children: [
                // Header summary
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(
                                    app.appLabel,
                                    style: const TextStyle(
                                      fontSize: 18,
                                      fontWeight: FontWeight.w800,
                                    ),
                                  ),
                                  const SizedBox(height: 2),
                                  Text(
                                    '${app.packageName} • v${app.versionName}',
                                    style: const TextStyle(
                                      fontSize: 11.5,
                                      color: AppTheme.slate,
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
                                  : 'RISK ${app.riskScore}/100',
                            ),
                          ],
                        ),
                        if (app.dataCategories.isNotEmpty) ...[
                          const SizedBox(height: 12),
                          const Text(
                            'Data & Access Profile',
                            style: TextStyle(
                              fontSize: 11.5,
                              color: AppTheme.slate,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                          const SizedBox(height: 6),
                          Wrap(
                            spacing: 6,
                            runSpacing: 6,
                            children: [
                              for (final d in app.dataCategories)
                                Container(
                                  padding: const EdgeInsets.symmetric(
                                    horizontal: 8,
                                    vertical: 4,
                                  ),
                                  decoration: BoxDecoration(
                                    color: AppTheme.surfaceAlt,
                                    borderRadius: BorderRadius.circular(8),
                                    border: Border.all(color: AppTheme.border),
                                  ),
                                  child: Text(
                                    d,
                                    style: const TextStyle(fontSize: 11),
                                  ),
                                ),
                            ],
                          ),
                        ],
                        const SizedBox(height: 14),
                        SizedBox(
                          width: double.infinity,
                          child: OutlinedButton.icon(
                            onPressed: () =>
                                widget.bridge.openAppSettings(app.packageName),
                            icon: const Icon(
                              Icons.admin_panel_settings_outlined,
                              size: 18,
                            ),
                            label: const Text('Manage / Revoke OS Permissions'),
                          ),
                        ),
                      ],
                    ),
                  ),
                ),

                const SizedBox(height: 12),
                // Zero-Touch Payment / UPI switch
                Card(
                  child: SwitchListTile(
                    value: app.isZeroTouchPayment,
                    activeThumbColor: AppTheme.sky,
                    onChanged: _toggleZeroTouch,
                    title: const Text(
                      'Zero-Touch Payment / Bypass Exclusion',
                      style: TextStyle(
                        fontWeight: FontWeight.w700,
                        fontSize: 14,
                      ),
                    ),
                    subtitle: const Text(
                      'Traffic completely bypasses TrackGuard VPN tunnel at the Android OS level.',
                      style: TextStyle(fontSize: 11.5, color: AppTheme.slate),
                    ),
                  ),
                ),

                if (!app.isZeroTouchPayment) ...[
                  const SizedBox(height: 12),
                  Card(
                    child: Padding(
                      padding: const EdgeInsets.all(14),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Row(
                            children: [
                              const Text(
                                'Per-App Blocking Control',
                                style: TextStyle(
                                  fontSize: 14,
                                  fontWeight: FontWeight.w700,
                                ),
                              ),
                              const Spacer(),
                              if (app.hasCustomMode)
                                TextButton(
                                  onPressed: () => _setMode(null),
                                  child: const Text('Use Global'),
                                ),
                            ],
                          ),
                          const SizedBox(height: 8),
                          Wrap(
                            spacing: 8,
                            runSpacing: 8,
                            children: [
                              _modeBtn(
                                'standard',
                                'Standard',
                                Icons.shield_outlined,
                                AppTheme.emerald,
                                app.effectiveMode,
                              ),
                              _modeBtn(
                                'strict',
                                'Strict',
                                Icons.gpp_maybe_outlined,
                                AppTheme.amber,
                                app.effectiveMode,
                              ),
                              _modeBtn(
                                'firewall',
                                'Block Internet',
                                Icons.wifi_off_rounded,
                                AppTheme.crimson,
                                app.effectiveMode,
                              ),
                              _modeBtn(
                                'bypass',
                                'Allow All',
                                Icons.lock_open_rounded,
                                AppTheme.sky,
                                app.effectiveMode,
                              ),
                            ],
                          ),
                          if (app.isHybridShoppingUpi) ...[
                            const SizedBox(height: 10),
                            const Text(
                              'Tip: This app bundles shopping + UPI in one APK. Trackers stay blocked in Standard mode — tap "Pause 5 min" from the notification shade if a payment screen asks.',
                              style: TextStyle(
                                fontSize: 11,
                                color: AppTheme.amber,
                                height: 1.35,
                              ),
                            ),
                          ],
                        ],
                      ),
                    ),
                  ),
                ],

                // "My App Broke -> 1-Tap Allow" recovery panel
                if (app.recentBlockedDomains.isNotEmpty) ...[
                  const SizedBox(height: 12),
                  Card(
                    child: Padding(
                      padding: const EdgeInsets.all(14),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          const Text(
                            'Recently Blocked — App Broken? Tap Allow',
                            style: TextStyle(
                              fontSize: 14,
                              fontWeight: FontWeight.w700,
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
                                  fontSize: 13,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                              subtitle: Text(
                                '${d.owner.isEmpty ? d.category : d.owner} • ${d.hits}x blocked',
                                style: const TextStyle(
                                  fontSize: 11,
                                  color: AppTheme.slate,
                                ),
                              ),
                              trailing: TextButton(
                                onPressed: () => _allowDomain(d.domain),
                                child: const Text(
                                  'Allow',
                                  style: TextStyle(
                                    color: AppTheme.emerald,
                                    fontWeight: FontWeight.w700,
                                  ),
                                ),
                              ),
                            ),
                        ],
                      ),
                    ),
                  ),
                ],

                const SizedBox(height: 12),
                // Embedded Tracker SDKs
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(14),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          'Embedded Tracker SDKs (${app.trackers.length})',
                          style: const TextStyle(
                            fontSize: 14,
                            fontWeight: FontWeight.w700,
                          ),
                        ),
                        const SizedBox(height: 4),
                        const Text(
                          'Detected statically on-device inside APK DEX files.',
                          style: TextStyle(fontSize: 11, color: AppTheme.slate),
                        ),
                        const SizedBox(height: 8),
                        if (app.trackers.isEmpty)
                          const Text(
                            'No known tracker SDK signatures detected.',
                            style: TextStyle(
                              fontSize: 12.5,
                              color: AppTheme.emerald,
                            ),
                          )
                        else
                          for (final t in app.trackers)
                            Padding(
                              padding: const EdgeInsets.symmetric(vertical: 6),
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Row(
                                    children: [
                                      const Icon(
                                        Icons.track_changes_rounded,
                                        size: 16,
                                        color: AppTheme.amber,
                                      ),
                                      const SizedBox(width: 6),
                                      Expanded(
                                        child: Text(
                                          t.name,
                                          style: const TextStyle(
                                            fontWeight: FontWeight.w700,
                                            fontSize: 13,
                                          ),
                                        ),
                                      ),
                                      Text(
                                        t.category,
                                        style: const TextStyle(
                                          fontSize: 10.5,
                                          color: AppTheme.slate,
                                        ),
                                      ),
                                    ],
                                  ),
                                  if (t.dataCollected.isNotEmpty)
                                    Padding(
                                      padding: const EdgeInsets.only(
                                        left: 22,
                                        top: 2,
                                      ),
                                      child: Text(
                                        'Collects: ${t.dataCollected.join(", ")}',
                                        style: const TextStyle(
                                          fontSize: 11,
                                          color: AppTheme.slate,
                                        ),
                                      ),
                                    ),
                                ],
                              ),
                            ),
                      ],
                    ),
                  ),
                ),

                const SizedBox(height: 12),
                // Granted permissions
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(14),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          'Granted Sensitive Permissions (${app.grantedPermissions.length})',
                          style: const TextStyle(
                            fontSize: 14,
                            fontWeight: FontWeight.w700,
                          ),
                        ),
                        const SizedBox(height: 8),
                        if (app.grantedPermissions.isEmpty)
                          const Text(
                            'No sensitive runtime permissions currently granted.',
                            style: TextStyle(
                              fontSize: 12.5,
                              color: AppTheme.emerald,
                            ),
                          )
                        else
                          for (final p in app.grantedPermissions)
                            ListTile(
                              dense: true,
                              contentPadding: EdgeInsets.zero,
                              title: Text(
                                p.label,
                                style: const TextStyle(
                                  fontWeight: FontWeight.w600,
                                  fontSize: 13,
                                ),
                              ),
                              subtitle: Text(
                                p.detail,
                                style: const TextStyle(
                                  fontSize: 11,
                                  color: AppTheme.slate,
                                ),
                              ),
                              trailing: RiskBadge(level: p.risk),
                            ),
                      ],
                    ),
                  ),
                ),
              ],
            ),
    );
  }

  Widget _modeBtn(
    String mode,
    String label,
    IconData icon,
    Color color,
    String current,
  ) {
    final selected = current == mode;
    return ChoiceChip(
      avatar: Icon(icon, size: 16, color: selected ? color : AppTheme.slate),
      label: Text(label, style: const TextStyle(fontSize: 12)),
      selected: selected,
      onSelected: (_) => _setMode(mode),
      selectedColor: color.withValues(alpha: 0.18),
      side: BorderSide(color: selected ? color : AppTheme.border),
    );
  }
}
