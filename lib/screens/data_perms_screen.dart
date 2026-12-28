import 'package:flutter/material.dart';

import '../models/trackguard_models.dart';
import '../theme/app_theme.dart';
import '../widgets/risk_badge.dart';

/// Dedicated "Data & Perms" screen:
/// Clearly shows WHAT data each app tracks and WHICH permissions it takes.
/// Includes two simple views:
/// 1. By App — every app card lists "Data tracked" + "Permissions" + Stop Tracking toggle.
/// 2. By Data Type — tap Advertising ID, Camera, Location, SMS, etc. to see every app using it.
class DataPermsScreen extends StatefulWidget {
  const DataPermsScreen({
    super.key,
    required this.apps,
    required this.loading,
    this.scanningTrackers = false,
    this.errorMessage,
    required this.includeSystem,
    required this.onToggleIncludeSystem,
    required this.onRefresh,
    required this.onSelectApp,
    required this.onToggleBlockApp,
  });

  final List<AppAuditItem> apps;
  final bool loading;
  final bool scanningTrackers;
  final String? errorMessage;
  final bool includeSystem;
  final ValueChanged<bool> onToggleIncludeSystem;
  final VoidCallback onRefresh;
  final ValueChanged<AppAuditItem> onSelectApp;
  final Future<void> Function(AppAuditItem app, bool blockTracking)
  onToggleBlockApp;

  @override
  State<DataPermsScreen> createState() => _DataPermsScreenState();
}

class _DataPermsScreenState extends State<DataPermsScreen> {
  String _query = '';
  String _filter = 'all'; // all | tracks | risky | upi
  bool _groupByData = false;

  @override
  Widget build(BuildContext context) {
    final filtered = widget.apps.where((app) {
      if (_query.isNotEmpty) {
        final q = _query.toLowerCase();
        final matchesName =
            app.appLabel.toLowerCase().contains(q) ||
            app.packageName.toLowerCase().contains(q);
        final matchesData = app.dataCategories.any(
          (d) => d.toLowerCase().contains(q),
        );
        final matchesPerm = app.grantedPermissions.any(
          (p) => p.label.toLowerCase().contains(q),
        );
        if (!matchesName && !matchesData && !matchesPerm) return false;
      }
      return switch (_filter) {
        'tracks' => app.trackerCount > 0 || app.blockedCount > 0,
        'risky' => app.highPermCount > 0 || app.riskLevel == 'high',
        'upi' => app.isZeroTouchPayment || app.isLikelyPayment,
        _ => true,
      };
    }).toList();

    return Column(
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 6, 16, 10),
          child: TextField(
            decoration: const InputDecoration(
              hintText: 'Search app, data type, or permission...',
              prefixIcon: Icon(
                Icons.search_rounded,
                color: AppTheme.textSecondary,
              ),
            ),
            onChanged: (v) => setState(() => _query = v.trim()),
          ),
        ),

        // View switch: By App vs By Data Type
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 16),
          child: Row(
            children: [
              Expanded(
                child: _SegmentButton(
                  label: 'By App',
                  selected: !_groupByData,
                  onTap: () => setState(() => _groupByData = false),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: _SegmentButton(
                  label: 'By Data & Permission',
                  selected: _groupByData,
                  onTap: () => setState(() => _groupByData = true),
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 10),

        // Simple filters
        SizedBox(
          height: 38,
          child: ListView(
            scrollDirection: Axis.horizontal,
            padding: const EdgeInsets.symmetric(horizontal: 16),
            children: [
              _filterChip('all', 'All (${widget.apps.length})'),
              _filterChip('tracks', 'Tracks Data'),
              _filterChip('risky', 'Risky Perms'),
              _filterChip('upi', 'UPI Safe'),
              const SizedBox(width: 4),
              FilterChip(
                label: const Text('System'),
                selected: widget.includeSystem,
                onSelected: widget.onToggleIncludeSystem,
              ),
            ],
          ),
        ),
        if (widget.scanningTrackers && widget.apps.isNotEmpty) ...[
          const SizedBox(height: 8),
          const Padding(
            padding: EdgeInsets.symmetric(horizontal: 16),
            child: Row(
              children: [
                SizedBox(
                  width: 12,
                  height: 12,
                  child: CircularProgressIndicator(
                    strokeWidth: 1.8,
                    color: AppTheme.white,
                  ),
                ),
                SizedBox(width: 8),
                Text(
                  'Scanning apps for hidden trackers...',
                  style: TextStyle(fontSize: 12, color: AppTheme.textSecondary),
                ),
              ],
            ),
          ),
        ],
        const SizedBox(height: 8),

        Expanded(
          child: widget.loading && widget.apps.isEmpty
              ? const Center(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      CircularProgressIndicator(color: AppTheme.white),
                      SizedBox(height: 12),
                      Text(
                        'Loading installed apps...',
                        style: TextStyle(color: AppTheme.textSecondary),
                      ),
                    ],
                  ),
                )
              : widget.errorMessage != null && widget.apps.isEmpty
              ? Center(
                  child: Padding(
                    padding: const EdgeInsets.all(24),
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Text(
                          widget.errorMessage!,
                          textAlign: TextAlign.center,
                          style: const TextStyle(
                            color: AppTheme.textSecondary,
                            fontSize: 13.5,
                          ),
                        ),
                        const SizedBox(height: 14),
                        FilledButton(
                          onPressed: widget.onRefresh,
                          child: const Text('Try Again'),
                        ),
                      ],
                    ),
                  ),
                )
              : RefreshIndicator(
                  color: AppTheme.white,
                  backgroundColor: AppTheme.surface,
                  onRefresh: () async => widget.onRefresh(),
                  child: filtered.isEmpty
                      ? ListView(
                          children: [
                            const SizedBox(height: 80),
                            Center(
                              child: Column(
                                children: [
                                  const Text(
                                    'No apps found.',
                                    style: TextStyle(
                                      color: AppTheme.textSecondary,
                                    ),
                                  ),
                                  const SizedBox(height: 12),
                                  OutlinedButton(
                                    onPressed: widget.onRefresh,
                                    child: const Text('Refresh'),
                                  ),
                                ],
                              ),
                            ),
                          ],
                        )
                      : _groupByData
                      ? _buildGroupedByDataView(filtered)
                      : _buildByAppView(filtered),
                ),
        ),
      ],
    );
  }

  Widget _buildByAppView(List<AppAuditItem> apps) {
    return ListView.separated(
      padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
      itemCount: apps.length,
      separatorBuilder: (_, __) => const SizedBox(height: 10),
      itemBuilder: (_, i) => _AppDataPermCard(
        app: apps[i],
        onTap: () => widget.onSelectApp(apps[i]),
        onToggleBlock: (block) => widget.onToggleBlockApp(apps[i], block),
      ),
    );
  }

  Widget _buildGroupedByDataView(List<AppAuditItem> apps) {
    final Map<String, List<AppAuditItem>> dataGroups = {};
    final Map<String, List<AppAuditItem>> permGroups = {};

    for (final app in apps) {
      final seenData = <String>{};
      for (final tracker in app.trackers) {
        for (final item in tracker.dataCollected) {
          if (seenData.add(item)) {
            dataGroups.putIfAbsent(item, () => []).add(app);
          }
        }
      }
      final seenPerms = <String>{};
      for (final perm in app.grantedPermissions) {
        if (seenPerms.add(perm.label)) {
          permGroups.putIfAbsent(perm.label, () => []).add(app);
        }
      }
    }

    final sortedData = dataGroups.entries.toList()
      ..sort((a, b) => b.value.length.compareTo(a.value.length));
    final sortedPerms = permGroups.entries.toList()
      ..sort((a, b) => b.value.length.compareTo(a.value.length));

    return ListView(
      padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
      children: [
        const _GroupHeader(title: 'Data Tracked by Apps'),
        if (sortedData.isEmpty)
          const Padding(
            padding: EdgeInsets.symmetric(vertical: 12),
            child: Text(
              'No embedded tracker data found in these apps.',
              style: TextStyle(color: AppTheme.textSecondary, fontSize: 13),
            ),
          )
        else
          for (final entry in sortedData)
            _ExpandableCategoryCard(
              title: entry.key,
              subtitle: '${entry.value.length} apps track this',
              apps: entry.value,
              onSelectApp: widget.onSelectApp,
            ),
        const SizedBox(height: 16),
        const _GroupHeader(title: 'Permissions Taken by Apps'),
        if (sortedPerms.isEmpty)
          const Padding(
            padding: EdgeInsets.symmetric(vertical: 12),
            child: Text(
              'No sensitive permissions granted in these apps.',
              style: TextStyle(color: AppTheme.textSecondary, fontSize: 13),
            ),
          )
        else
          for (final entry in sortedPerms)
            _ExpandableCategoryCard(
              title: entry.key,
              subtitle: '${entry.value.length} apps have this access',
              apps: entry.value,
              onSelectApp: widget.onSelectApp,
            ),
      ],
    );
  }

  Widget _filterChip(String id, String label) {
    final selected = _filter == id;
    return Padding(
      padding: const EdgeInsets.only(right: 6),
      child: ChoiceChip(
        label: Text(label),
        selected: selected,
        onSelected: (_) => setState(() => _filter = id),
      ),
    );
  }
}

class _SegmentButton extends StatelessWidget {
  const _SegmentButton({
    required this.label,
    required this.selected,
    required this.onTap,
  });

  final String label;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return InkWell(
      borderRadius: BorderRadius.circular(10),
      onTap: onTap,
      child: Container(
        padding: const EdgeInsets.symmetric(vertical: 10),
        decoration: BoxDecoration(
          color: selected ? AppTheme.white : AppTheme.surface,
          borderRadius: BorderRadius.circular(10),
          border: Border.all(
            color: selected ? AppTheme.white : AppTheme.border,
          ),
        ),
        alignment: Alignment.center,
        child: Text(
          label,
          style: TextStyle(
            fontSize: 13,
            fontWeight: FontWeight.w700,
            color: selected ? AppTheme.black : AppTheme.textPrimary,
          ),
        ),
      ),
    );
  }
}

class _AppDataPermCard extends StatelessWidget {
  const _AppDataPermCard({
    required this.app,
    required this.onTap,
    required this.onToggleBlock,
  });

  final AppAuditItem app;
  final VoidCallback onTap;
  final ValueChanged<bool> onToggleBlock;

  @override
  Widget build(BuildContext context) {
    final bool isBlockedMode =
        !app.isZeroTouchPayment &&
        (app.effectiveMode == 'standard' ||
            app.effectiveMode == 'strict' ||
            app.effectiveMode == 'firewall');

    final dataLabels = <String>{};
    for (final t in app.trackers) {
      dataLabels.addAll(t.dataCollected);
    }
    final dataSummary = dataLabels.isEmpty
        ? 'No known trackers found'
        : dataLabels.take(4).join(', ');

    final permLabels = app.grantedPermissions.map((p) => p.label).toList();
    final permSummary = permLabels.isEmpty
        ? 'No sensitive permissions'
        : permLabels.take(4).join(', ');

    return Card(
      child: InkWell(
        borderRadius: BorderRadius.circular(16),
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.all(14),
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
                            fontSize: 15.5,
                            fontWeight: FontWeight.w700,
                            color: AppTheme.textPrimary,
                          ),
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                        ),
                        const SizedBox(height: 2),
                        Text(
                          app.isZeroTouchPayment
                              ? 'Payment / UPI safe (never touched)'
                              : '${app.trackerCount} trackers • ${app.grantedPermCount} permissions'
                                    '${app.blockedCount > 0 ? ' • ${app.blockedCount} blocked' : ''}',
                          style: const TextStyle(
                            fontSize: 12,
                            color: AppTheme.textSecondary,
                          ),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(width: 8),
                  if (app.isZeroTouchPayment)
                    const RiskBadge(level: 'safe', labelOverride: 'UPI SAFE')
                  else
                    Switch(value: isBlockedMode, onChanged: onToggleBlock),
                ],
              ),
              const SizedBox(height: 10),
              const Divider(),
              const SizedBox(height: 10),
              _InfoLine(
                label: 'Data tracked',
                value: dataSummary,
                extraCount: dataLabels.length > 4 ? dataLabels.length - 4 : 0,
              ),
              const SizedBox(height: 6),
              _InfoLine(
                label: 'Permissions',
                value: permSummary,
                extraCount: permLabels.length > 4 ? permLabels.length - 4 : 0,
              ),
              if (app.isHybridShoppingUpi) ...[
                const SizedBox(height: 8),
                const Text(
                  'Tip: Has built-in UPI — tap "Pause 5 min" on Home when paying.',
                  style: TextStyle(
                    fontSize: 11.5,
                    color: AppTheme.textSecondary,
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}

class _InfoLine extends StatelessWidget {
  const _InfoLine({
    required this.label,
    required this.value,
    this.extraCount = 0,
  });

  final String label;
  final String value;
  final int extraCount;

  @override
  Widget build(BuildContext context) {
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        SizedBox(
          width: 92,
          child: Text(
            label,
            style: const TextStyle(
              fontSize: 12,
              fontWeight: FontWeight.w600,
              color: AppTheme.textSecondary,
            ),
          ),
        ),
        Expanded(
          child: Text(
            extraCount > 0 ? '$value +$extraCount more' : value,
            style: const TextStyle(
              fontSize: 12.5,
              color: AppTheme.textPrimary,
              height: 1.3,
            ),
          ),
        ),
      ],
    );
  }
}

class _GroupHeader extends StatelessWidget {
  const _GroupHeader({required this.title});

  final String title;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.only(left: 2, bottom: 8, top: 4),
      child: Text(
        title,
        style: const TextStyle(
          fontSize: 14.5,
          fontWeight: FontWeight.w700,
          color: AppTheme.textPrimary,
        ),
      ),
    );
  }
}

class _ExpandableCategoryCard extends StatelessWidget {
  const _ExpandableCategoryCard({
    required this.title,
    required this.subtitle,
    required this.apps,
    required this.onSelectApp,
  });

  final String title;
  final String subtitle;
  final List<AppAuditItem> apps;
  final ValueChanged<AppAuditItem> onSelectApp;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: Card(
        child: Theme(
          data: Theme.of(context).copyWith(dividerColor: Colors.transparent),
          child: ExpansionTile(
            tilePadding: const EdgeInsets.symmetric(
              horizontal: 14,
              vertical: 2,
            ),
            childrenPadding: const EdgeInsets.fromLTRB(14, 0, 14, 10),
            iconColor: AppTheme.white,
            collapsedIconColor: AppTheme.textSecondary,
            title: Text(
              title,
              style: const TextStyle(
                fontWeight: FontWeight.w700,
                fontSize: 14.5,
                color: AppTheme.textPrimary,
              ),
            ),
            subtitle: Text(
              subtitle,
              style: const TextStyle(
                fontSize: 12,
                color: AppTheme.textSecondary,
              ),
            ),
            children: [
              const Divider(),
              for (final app in apps)
                ListTile(
                  dense: true,
                  contentPadding: EdgeInsets.zero,
                  title: Text(
                    app.appLabel,
                    style: const TextStyle(
                      fontSize: 13.5,
                      color: AppTheme.textPrimary,
                      fontWeight: FontWeight.w500,
                    ),
                  ),
                  trailing: ModeChipLabel(
                    mode: app.effectiveMode,
                    isZeroTouch: app.isZeroTouchPayment,
                  ),
                  onTap: () => onSelectApp(app),
                ),
            ],
          ),
        ),
      ),
    );
  }
}
