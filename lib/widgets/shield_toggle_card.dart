import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

class ShieldToggleCard extends StatelessWidget {
  const ShieldToggleCard({
    super.key,
    required this.isRunning,
    required this.isPaused,
    required this.globalMode,
    required this.zeroTouchCount,
    required this.busy,
    required this.onToggle,
    required this.onPause5m,
    required this.onResume,
  });

  final bool isRunning;
  final bool isPaused;
  final String globalMode;
  final int zeroTouchCount;
  final bool busy;
  final VoidCallback onToggle;
  final VoidCallback onPause5m;
  final VoidCallback onResume;

  @override
  Widget build(BuildContext context) {
    final Color statusColor = isRunning
        ? (isPaused ? AppTheme.amber : AppTheme.emerald)
        : AppTheme.slate;

    final String title = isRunning
        ? (isPaused ? 'Paused for 5 Minutes' : 'Protection Active')
        : 'Protection Off';

    final String subtitle = isRunning
        ? (isPaused
              ? 'Payment-safe pause active. Tap Resume anytime.'
              : '100% on-device • ${globalMode.toUpperCase()} mode • $zeroTouchCount payment apps untouched')
        : 'Tap to start local VPN tracker blocking (no remote server).';

    return Container(
      decoration: BoxDecoration(
        gradient: LinearGradient(
          colors: [statusColor.withValues(alpha: 0.18), AppTheme.surface],
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
        ),
        borderRadius: BorderRadius.circular(22),
        border: Border.all(
          color: statusColor.withValues(alpha: 0.45),
          width: 1.2,
        ),
      ),
      padding: const EdgeInsets.all(20),
      child: Column(
        children: [
          Row(
            children: [
              GestureDetector(
                onTap: busy ? null : onToggle,
                child: AnimatedContainer(
                  duration: const Duration(milliseconds: 220),
                  width: 68,
                  height: 68,
                  decoration: BoxDecoration(
                    color: statusColor.withValues(alpha: 0.16),
                    shape: BoxShape.circle,
                    border: Border.all(color: statusColor, width: 2),
                  ),
                  child: busy
                      ? Padding(
                          padding: const EdgeInsets.all(20),
                          child: CircularProgressIndicator(
                            strokeWidth: 2.5,
                            color: statusColor,
                          ),
                        )
                      : Icon(
                          isRunning
                              ? (isPaused
                                    ? Icons.pause_rounded
                                    : Icons.shield_rounded)
                              : Icons.power_settings_new_rounded,
                          color: statusColor,
                          size: 32,
                        ),
                ),
              ),
              const SizedBox(width: 16),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      title,
                      style: const TextStyle(
                        fontSize: 19,
                        fontWeight: FontWeight.w800,
                        color: AppTheme.textPrimary,
                      ),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      subtitle,
                      style: const TextStyle(
                        fontSize: 12.5,
                        color: AppTheme.slate,
                        height: 1.35,
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
          const SizedBox(height: 16),
          Row(
            children: [
              Expanded(
                child: FilledButton.icon(
                  style: FilledButton.styleFrom(
                    backgroundColor: isRunning
                        ? AppTheme.surfaceAlt
                        : AppTheme.emerald,
                    foregroundColor: isRunning
                        ? AppTheme.textPrimary
                        : AppTheme.bg,
                    padding: const EdgeInsets.symmetric(vertical: 12),
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(12),
                    ),
                  ),
                  onPressed: busy ? null : onToggle,
                  icon: Icon(
                    isRunning
                        ? Icons.stop_circle_outlined
                        : Icons.shield_outlined,
                    size: 19,
                  ),
                  label: Text(
                    isRunning ? 'Stop Shield' : 'Start Blocking',
                    style: const TextStyle(fontWeight: FontWeight.w700),
                  ),
                ),
              ),
              if (isRunning) ...[
                const SizedBox(width: 10),
                Expanded(
                  child: OutlinedButton.icon(
                    style: OutlinedButton.styleFrom(
                      foregroundColor: isPaused
                          ? AppTheme.emerald
                          : AppTheme.amber,
                      side: BorderSide(
                        color: (isPaused ? AppTheme.emerald : AppTheme.amber)
                            .withValues(alpha: 0.6),
                      ),
                      padding: const EdgeInsets.symmetric(vertical: 12),
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(12),
                      ),
                    ),
                    onPressed: busy ? null : (isPaused ? onResume : onPause5m),
                    icon: Icon(
                      isPaused
                          ? Icons.play_arrow_rounded
                          : Icons.timer_outlined,
                      size: 19,
                    ),
                    label: Text(
                      isPaused ? 'Resume Now' : 'Pause 5 min',
                      style: const TextStyle(fontWeight: FontWeight.w700),
                    ),
                  ),
                ),
              ],
            ],
          ),
        ],
      ),
    );
  }
}
