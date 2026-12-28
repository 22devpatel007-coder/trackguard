import 'package:flutter/material.dart';

import '../models/trackguard_models.dart';
import '../services/trackguard_bridge.dart';
import '../theme/app_theme.dart';
import '../widgets/risk_badge.dart';

/// Clean Black & White activity feed.
class LiveLogScreen extends StatelessWidget {
  const LiveLogScreen({
    super.key,
    required this.events,
    required this.filter,
    required this.bridge,
    required this.onChangeFilter,
    required this.onClear,
    required this.onRuleUpdated,
  });

  final List<TrafficLogEvent> events;
  final String filter; // all | block | allow
  final TrackGuardBridge bridge;
  final ValueChanged<String> onChangeFilter;
  final VoidCallback onClear;
  final VoidCallback onRuleUpdated;

  @override
  Widget build(BuildContext context) {
    final visible = events.where((e) {
      if (filter == 'block') return e.action == 'block';
      if (filter == 'allow') return e.action != 'block';
      return true;
    }).toList();

    return Column(
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 6, 16, 10),
          child: Row(
            children: [
              _chip('all', 'All (${events.length})'),
              const SizedBox(width: 6),
              _chip('block', 'Blocked'),
              const SizedBox(width: 6),
              _chip('allow', 'Allowed'),
              const Spacer(),
              IconButton(
                tooltip: 'Clear activity',
                onPressed: events.isEmpty ? null : onClear,
                icon: const Icon(
                  Icons.delete_outline_rounded,
                  color: AppTheme.textSecondary,
                ),
              ),
            ],
          ),
        ),
        Expanded(
          child: visible.isEmpty
              ? const Center(
                  child: Padding(
                    padding: EdgeInsets.all(28),
                    child: Text(
                      'No activity yet.\nTurn ON protection on Home and open any app to see blocked trackers here.',
                      textAlign: TextAlign.center,
                      style: TextStyle(
                        color: AppTheme.textSecondary,
                        height: 1.5,
                        fontSize: 13.5,
                      ),
                    ),
                  ),
                )
              : ListView.separated(
                  padding: const EdgeInsets.fromLTRB(16, 0, 16, 28),
                  itemCount: visible.length,
                  separatorBuilder: (_, __) => const SizedBox(height: 8),
                  itemBuilder: (ctx, i) {
                    final e = visible[i];
                    return Card(
                      child: InkWell(
                        borderRadius: BorderRadius.circular(16),
                        onTap: () => _showDetails(ctx, e),
                        child: Padding(
                          padding: const EdgeInsets.all(14),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Row(
                                children: [
                                  Expanded(
                                    child: Text(
                                      e.appLabel,
                                      style: const TextStyle(
                                        fontWeight: FontWeight.w700,
                                        fontSize: 14.5,
                                        color: AppTheme.textPrimary,
                                      ),
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                    ),
                                  ),
                                  const SizedBox(width: 8),
                                  RiskBadge(
                                    level: e.isBlocked ? 'high' : 'low',
                                    labelOverride: e.isBlocked
                                        ? 'BLOCKED'
                                        : 'ALLOWED',
                                  ),
                                ],
                              ),
                              const SizedBox(height: 4),
                              Text(
                                e.domain.isNotEmpty
                                    ? e.domain
                                    : '${e.remoteIp}:${e.remotePort}',
                                style: const TextStyle(
                                  fontSize: 13,
                                  color: AppTheme.textPrimary,
                                ),
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                              ),
                              const SizedBox(height: 4),
                              Row(
                                children: [
                                  if (e.owner.isNotEmpty)
                                    Expanded(
                                      child: Text(
                                        e.owner,
                                        style: const TextStyle(
                                          fontSize: 11.5,
                                          color: AppTheme.textSecondary,
                                        ),
                                        maxLines: 1,
                                        overflow: TextOverflow.ellipsis,
                                      ),
                                    )
                                  else
                                    const Spacer(),
                                  Text(
                                    _formatTime(e.timestampMs),
                                    style: const TextStyle(
                                      fontSize: 11.5,
                                      color: AppTheme.textMuted,
                                    ),
                                  ),
                                ],
                              ),
                            ],
                          ),
                        ),
                      ),
                    );
                  },
                ),
        ),
      ],
    );
  }

  Widget _chip(String id, String label) {
    final selected = filter == id;
    return ChoiceChip(
      label: Text(label),
      selected: selected,
      onSelected: (_) => onChangeFilter(id),
    );
  }

  void _showDetails(BuildContext context, TrafficLogEvent e) {
    showModalBottomSheet<void>(
      context: context,
      backgroundColor: AppTheme.surface,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(20)),
        side: BorderSide(color: AppTheme.border),
      ),
      builder: (ctx) => Padding(
        padding: const EdgeInsets.fromLTRB(20, 22, 20, 28),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              e.domain.isNotEmpty ? e.domain : e.remoteIp,
              style: const TextStyle(
                fontSize: 17,
                fontWeight: FontWeight.w800,
                color: AppTheme.textPrimary,
              ),
            ),
            const SizedBox(height: 8),
            Text(
              'App: ${e.appLabel}',
              style: const TextStyle(
                fontSize: 13,
                color: AppTheme.textSecondary,
              ),
            ),
            if (e.owner.isNotEmpty)
              Text(
                'Company: ${e.owner}',
                style: const TextStyle(
                  fontSize: 13,
                  color: AppTheme.textSecondary,
                ),
              ),
            if (e.dataCollected.isNotEmpty) ...[
              const SizedBox(height: 8),
              Text(
                'Data typically collected: ${e.dataCollected}',
                style: const TextStyle(
                  fontSize: 13,
                  color: AppTheme.textPrimary,
                ),
              ),
            ],
            if (e.domain.isNotEmpty) ...[
              const SizedBox(height: 18),
              Row(
                children: [
                  Expanded(
                    child: OutlinedButton(
                      onPressed: () async {
                        await bridge.allowDomain(e.domain);
                        if (ctx.mounted) Navigator.pop(ctx);
                        onRuleUpdated();
                      },
                      child: const Text('Allow Site'),
                    ),
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                    child: FilledButton(
                      onPressed: () async {
                        await bridge.blockDomain(e.domain);
                        if (ctx.mounted) Navigator.pop(ctx);
                        onRuleUpdated();
                      },
                      child: const Text('Block Site'),
                    ),
                  ),
                ],
              ),
            ],
          ],
        ),
      ),
    );
  }

  String _formatTime(int ms) {
    final dt = DateTime.fromMillisecondsSinceEpoch(ms);
    String two(int n) => n.toString().padLeft(2, '0');
    return '${two(dt.hour)}:${two(dt.minute)}';
  }
}
