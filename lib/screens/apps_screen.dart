import 'package:flutter/material.dart';

import '../models/trackguard_models.dart';
import '../theme/app_theme.dart';
import '../widgets/risk_badge.dart';

class AppsScreen extends StatefulWidget {
  const AppsScreen({
    super.key,
    required this.apps,
    required this.loading,
    required this.includeSystem,
    required this.onToggleIncludeSystem,
    required this.onRefresh,
    required this.onSelectApp,
  });

  final List<AppAuditItem> apps;
  final bool loading;
  final bool includeSystem;
  final ValueChanged<bool> onToggleIncludeSystem;
  final VoidCallback onRefresh;
  final ValueChanged<AppAuditItem> onSelectApp;

  @override
  State<AppsScreen> createState() => _AppsScreenState();
}

class _AppsScreenState extends State<AppsScreen> {
  String _query = '';
  String _filter = 'all'; // all | high | trackers | upi | firewall

  @override
  Widget build(BuildContext context) {
    final filtered = widget.apps.where((app) {
      if (_query.isNotEmpty) {
        final q = _query.toLowerCase();
        if (!app.appLabel.toLowerCase().contains(q) &&
            !app.packageName.toLowerCase().contains(q)) {
          return false;
        }
      }
      return switch (_filter) {
        'high' => app.riskLevel == 'high',
        'trackers' => app.trackerCount > 0 || app.blockedCount > 0,
        'upi' => app.isZeroTouchPayment || app.isLikelyPayment,
        'firewall' => app.effectiveMode == 'firewall',
        _ => true,
      };
    }).toList();

    return Column(
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 8, 16, 8),
          child: TextField(
            decoration: const InputDecoration(
              hintText: 'Search installed apps...',
              prefixIcon: Icon(Icons.search_rounded, color: AppTheme.slate),
            ),
            onChanged: (v) => setState(() => _query = v.trim()),
          ),
        ),
        SizedBox(
          height: 42,
          child: ListView(
            scrollDirection: Axis.horizontal,
            padding: const EdgeInsets.symmetric(horizontal: 16),
            children: [
              _chip('all', 'All (${widget.apps.length})'),
              _chip('high', 'High Risk'),
              _chip('trackers', 'Has Trackers'),
              _chip('upi', 'UPI Safe'),
              _chip('firewall', 'Firewall'),
              const SizedBox(width: 6),
              FilterChip(
                label: const Text('System'),
                selected: widget.includeSystem,
                onSelected: widget.onToggleIncludeSystem,
                selectedColor: AppTheme.sky.withValues(alpha: 0.2),
                side: const BorderSide(color: AppTheme.border),
              ),
            ],
          ),
        ),
        const SizedBox(height: 6),
        Expanded(
          child: widget.loading && widget.apps.isEmpty
              ? const Center(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      CircularProgressIndicator(color: AppTheme.emerald),
                      SizedBox(height: 12),
                      Text(
                        'Scanning permissions & embedded tracker SDKs...',
                        style: TextStyle(color: AppTheme.slate, fontSize: 13),
                      ),
                    ],
                  ),
                )
              : RefreshIndicator(
                  color: AppTheme.emerald,
                  onRefresh: () async => widget.onRefresh(),
                  child: filtered.isEmpty
                      ? ListView(
                          children: const [
                            SizedBox(height: 80),
                            Center(
                              child: Text(
                                'No apps match this filter.',
                                style: TextStyle(color: AppTheme.slate),
                              ),
                            ),
                          ],
                        )
                      : ListView.separated(
                          padding: const EdgeInsets.fromLTRB(16, 4, 16, 24),
                          itemCount: filtered.length,
                          separatorBuilder: (_, __) =>
                              const SizedBox(height: 8),
                          itemBuilder: (_, i) => _AppRowCard(
                            app: filtered[i],
                            onTap: () => widget.onSelectApp(filtered[i]),
                          ),
                        ),
                ),
        ),
      ],
    );
  }

  Widget _chip(String id, String label) {
    final selected = _filter == id;
    return Padding(
      padding: const EdgeInsets.only(right: 6),
      child: ChoiceChip(
        label: Text(label, style: const TextStyle(fontSize: 12)),
        selected: selected,
        onSelected: (_) => setState(() => _filter = id),
        selectedColor: AppTheme.emerald.withValues(alpha: 0.2),
        side: BorderSide(color: selected ? AppTheme.emerald : AppTheme.border),
      ),
    );
  }
}

class _AppRowCard extends StatelessWidget {
  const _AppRowCard({required this.app, required this.onTap});

  final AppAuditItem app;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final scoreColor = switch (app.riskLevel) {
      'high' => AppTheme.crimson,
      'medium' => AppTheme.amber,
      _ => AppTheme.emerald,
    };

    return Card(
      child: InkWell(
        borderRadius: BorderRadius.circular(18),
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.all(14),
          child: Row(
            children: [
              // Risk score circle
              Container(
                width: 44,
                height: 44,
                decoration: BoxDecoration(
                  color: (app.isZeroTouchPayment ? AppTheme.sky : scoreColor)
                      .withValues(alpha: 0.14),
                  shape: BoxShape.circle,
                  border: Border.all(
                    color: (app.isZeroTouchPayment ? AppTheme.sky : scoreColor)
                        .withValues(alpha: 0.55),
                  ),
                ),
                alignment: Alignment.center,
                child: app.isZeroTouchPayment
                    ? const Icon(
                        Icons.verified_user_rounded,
                        color: AppTheme.sky,
                        size: 20,
                      )
                    : Text(
                        '${app.riskScore}',
                        style: TextStyle(
                          color: scoreColor,
                          fontWeight: FontWeight.w800,
                          fontSize: 13.5,
                        ),
                      ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Expanded(
                          child: Text(
                            app.appLabel,
                            style: const TextStyle(
                              fontSize: 14.5,
                              fontWeight: FontWeight.w700,
                            ),
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                          ),
                        ),
                        const SizedBox(width: 8),
                        ModeChipLabel(
                          mode: app.effectiveMode,
                          isZeroTouch: app.isZeroTouchPayment,
                        ),
                      ],
                    ),
                    const SizedBox(height: 4),
                    Text(
                      '${app.grantedPermCount} perms (${app.highPermCount} high) • '
                      '${app.trackerCount} SDKs'
                      '${app.blockedCount > 0 ? ' • ${app.blockedCount} blocked' : ''}',
                      style: const TextStyle(
                        fontSize: 11.5,
                        color: AppTheme.slate,
                      ),
                    ),
                    if (app.isHybridShoppingUpi) ...[
                      const SizedBox(height: 4),
                      const Text(
                        'Contains built-in UPI — use "Pause 5 min" if paying inside app.',
                        style: TextStyle(fontSize: 10.5, color: AppTheme.amber),
                      ),
                    ] else if (app.isLikelyPayment &&
                        !app.isZeroTouchPayment) ...[
                      const SizedBox(height: 4),
                      const Text(
                        'Looks like a banking/UPI app — tap to enable Zero-Touch bypass.',
                        style: TextStyle(fontSize: 10.5, color: AppTheme.sky),
                      ),
                    ],
                  ],
                ),
              ),
              const Icon(Icons.chevron_right_rounded, color: AppTheme.slate),
            ],
          ),
        ),
      ),
    );
  }
}
