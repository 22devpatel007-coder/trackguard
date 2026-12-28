import 'package:flutter/material.dart';

import '../models/trackguard_models.dart';
import '../services/trackguard_bridge.dart';
import '../theme/app_theme.dart';
import '../widgets/risk_badge.dart';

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
          padding: const EdgeInsets.fromLTRB(16, 8, 16, 8),
          child: Row(
            children: [
              _pill('all', 'All (${events.length})'),
              const SizedBox(width: 6),
              _pill('block', 'Blocked'),
              const SizedBox(width: 6),
              _pill('allow', 'Allowed'),
              const Spacer(),
              IconButton(
                tooltip: 'Clear local logs',
                onPressed: events.isEmpty ? null : onClear,
                icon: const Icon(
                  Icons.delete_outline_rounded,
                  color: AppTheme.slate,
                ),
              ),
            ],
          ),
        ),
        Expanded(
          child: visible.isEmpty
              ? const Center(
                  child: Padding(
                    padding: EdgeInsets.all(24),
                    child: Text(
                      'No live activity yet.\nStart TrackGuard Shield and open apps to see real-time tracker requests here.',
                      textAlign: TextAlign.center,
                      style: TextStyle(color: AppTheme.slate, height: 1.45),
                    ),
                  ),
                )
              : ListView.separated(
                  padding: const EdgeInsets.fromLTRB(16, 0, 16, 24),
                  itemCount: visible.length,
                  separatorBuilder: (_, __) => const SizedBox(height: 8),
                  itemBuilder: (ctx, i) {
                    final e = visible[i];
                    return Card(
                      child: InkWell(
                        borderRadius: BorderRadius.circular(18),
                        onTap: () => _showEventActions(ctx, e),
                        child: Padding(
                          padding: const EdgeInsets.all(12),
                          child: Row(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Padding(
                                padding: const EdgeInsets.only(top: 2),
                                child: Icon(
                                  e.isBlocked
                                      ? Icons.block_rounded
                                      : Icons.check_circle_outline_rounded,
                                  color: e.isBlocked
                                      ? AppTheme.crimson
                                      : AppTheme.emerald,
                                  size: 19,
                                ),
                              ),
                              const SizedBox(width: 10),
                              Expanded(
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
                                              fontSize: 13.5,
                                            ),
                                            maxLines: 1,
                                            overflow: TextOverflow.ellipsis,
                                          ),
                                        ),
                                        Text(
                                          _formatTime(e.timestampMs),
                                          style: const TextStyle(
                                            fontSize: 10.5,
                                            color: AppTheme.slate,
                                          ),
                                        ),
                                      ],
                                    ),
                                    const SizedBox(height: 2),
                                    Text(
                                      e.domain.isNotEmpty
                                          ? e.domain
                                          : '${e.remoteIp}:${e.remotePort}',
                                      style: TextStyle(
                                        fontSize: 12.5,
                                        color: e.isBlocked
                                            ? AppTheme.crimson
                                            : AppTheme.textPrimary,
                                        fontWeight: FontWeight.w500,
                                      ),
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                    ),
                                    const SizedBox(height: 4),
                                    Wrap(
                                      spacing: 6,
                                      runSpacing: 4,
                                      children: [
                                        RiskBadge(
                                          level: e.isBlocked ? 'high' : 'low',
                                          labelOverride: e.isBlocked
                                              ? 'BLOCKED'
                                              : 'ALLOWED',
                                        ),
                                        if (e.viaCname)
                                          const RiskBadge(
                                            level: 'medium',
                                            labelOverride: 'CNAME',
                                          ),
                                        if (e.owner.isNotEmpty)
                                          Text(
                                            e.owner,
                                            style: const TextStyle(
                                              fontSize: 11,
                                              color: AppTheme.slate,
                                            ),
                                          ),
                                        Text(
                                          '${e.protocol}:${e.remotePort}',
                                          style: const TextStyle(
                                            fontSize: 11,
                                            color: AppTheme.slate,
                                          ),
                                        ),
                                      ],
                                    ),
                                  ],
                                ),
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

  Widget _pill(String id, String label) {
    final selected = filter == id;
    return ChoiceChip(
      label: Text(label, style: const TextStyle(fontSize: 12)),
      selected: selected,
      onSelected: (_) => onChangeFilter(id),
      selectedColor: AppTheme.emerald.withValues(alpha: 0.2),
      side: BorderSide(color: selected ? AppTheme.emerald : AppTheme.border),
    );
  }

  void _showEventActions(BuildContext context, TrafficLogEvent e) {
    showModalBottomSheet<void>(
      context: context,
      backgroundColor: AppTheme.surface,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(22)),
      ),
      builder: (ctx) => Padding(
        padding: const EdgeInsets.fromLTRB(20, 20, 20, 28),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              e.domain.isNotEmpty ? e.domain : e.remoteIp,
              style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w800),
            ),
            const SizedBox(height: 6),
            Text(
              'App: ${e.appLabel} (${e.packageName})',
              style: const TextStyle(fontSize: 12, color: AppTheme.slate),
            ),
            Text(
              'Remote: ${e.remoteIp}:${e.remotePort} (${e.protocol})',
              style: const TextStyle(fontSize: 12, color: AppTheme.slate),
            ),
            if (e.owner.isNotEmpty)
              Text(
                'Owner: ${e.owner}',
                style: const TextStyle(fontSize: 12, color: AppTheme.slate),
              ),
            if (e.reason.isNotEmpty)
              Text(
                'Reason: ${e.reason}',
                style: const TextStyle(fontSize: 12, color: AppTheme.slate),
              ),
            if (e.dataCollected.isNotEmpty) ...[
              const SizedBox(height: 6),
              Text(
                'Typical data: ${e.dataCollected}',
                style: const TextStyle(fontSize: 12, color: AppTheme.amber),
              ),
            ],
            if (e.domain.isNotEmpty) ...[
              const SizedBox(height: 16),
              Row(
                children: [
                  Expanded(
                    child: OutlinedButton.icon(
                      onPressed: () async {
                        await bridge.allowDomain(e.domain);
                        if (ctx.mounted) Navigator.pop(ctx);
                        onRuleUpdated();
                      },
                      icon: const Icon(
                        Icons.check_rounded,
                        color: AppTheme.emerald,
                      ),
                      label: const Text('Allow Domain'),
                    ),
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                    child: FilledButton.icon(
                      style: FilledButton.styleFrom(
                        backgroundColor: AppTheme.crimson,
                        foregroundColor: Colors.white,
                      ),
                      onPressed: () async {
                        await bridge.blockDomain(e.domain);
                        if (ctx.mounted) Navigator.pop(ctx);
                        onRuleUpdated();
                      },
                      icon: const Icon(Icons.block_rounded),
                      label: const Text('Block Domain'),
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
    return '${two(dt.hour)}:${two(dt.minute)}:${two(dt.second)}';
  }
}
