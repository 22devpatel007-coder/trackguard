import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

/// Ultra-simple ON/OFF shield control for the Home screen.
class ShieldToggleCard extends StatelessWidget {
  const ShieldToggleCard({
    super.key,
    required this.isRunning,
    required this.isPaused,
    required this.busy,
    required this.onToggle,
    required this.onPause5m,
    required this.onResume,
  });

  final bool isRunning;
  final bool isPaused;
  final bool busy;
  final VoidCallback onToggle;
  final VoidCallback onPause5m;
  final VoidCallback onResume;

  @override
  Widget build(BuildContext context) {
    final bool active = isRunning && !isPaused;

    final String statusText = isRunning
        ? (isPaused ? 'Paused for 5 min' : 'Protection is ON')
        : 'Protection is OFF';

    final String helperText = isRunning
        ? (isPaused
              ? 'Safe window for payments inside shopping apps.'
              : 'Trackers and ads are being blocked on your phone.')
        : 'Tap the button below to stop app tracking.';

    return Card(
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 28),
        child: Column(
          children: [
            GestureDetector(
              onTap: busy ? null : onToggle,
              child: AnimatedContainer(
                duration: const Duration(milliseconds: 180),
                width: 112,
                height: 112,
                decoration: BoxDecoration(
                  color: active ? AppTheme.white : AppTheme.bg,
                  shape: BoxShape.circle,
                  border: Border.all(
                    color: active ? AppTheme.white : AppTheme.borderStrong,
                    width: 2,
                  ),
                ),
                alignment: Alignment.center,
                child: busy
                    ? CircularProgressIndicator(
                        strokeWidth: 2.5,
                        color: active ? AppTheme.black : AppTheme.white,
                      )
                    : Column(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Icon(
                            isRunning
                                ? (isPaused
                                      ? Icons.pause_rounded
                                      : Icons.shield_rounded)
                                : Icons.power_settings_new_rounded,
                            color: active ? AppTheme.black : AppTheme.white,
                            size: 36,
                          ),
                          const SizedBox(height: 4),
                          Text(
                            isRunning ? (isPaused ? 'PAUSED' : 'ON') : 'OFF',
                            style: TextStyle(
                              fontSize: 13,
                              fontWeight: FontWeight.w800,
                              letterSpacing: 1.0,
                              color: active ? AppTheme.black : AppTheme.white,
                            ),
                          ),
                        ],
                      ),
              ),
            ),
            const SizedBox(height: 20),
            Text(
              statusText,
              textAlign: TextAlign.center,
              style: const TextStyle(
                fontSize: 22,
                fontWeight: FontWeight.w800,
                color: AppTheme.textPrimary,
                letterSpacing: -0.4,
              ),
            ),
            const SizedBox(height: 6),
            Text(
              helperText,
              textAlign: TextAlign.center,
              style: const TextStyle(
                fontSize: 13.5,
                color: AppTheme.textSecondary,
                height: 1.35,
              ),
            ),
            const SizedBox(height: 22),
            Row(
              children: [
                Expanded(
                  child: active
                      ? OutlinedButton(
                          onPressed: busy ? null : onToggle,
                          child: const Text(
                            'Turn OFF',
                            style: TextStyle(fontWeight: FontWeight.w700),
                          ),
                        )
                      : FilledButton(
                          onPressed: busy
                              ? null
                              : (isPaused ? onResume : onToggle),
                          child: Text(isPaused ? 'Resume Now' : 'Turn ON'),
                        ),
                ),
                if (isRunning && !isPaused) ...[
                  const SizedBox(width: 10),
                  Expanded(
                    child: OutlinedButton(
                      onPressed: busy ? null : onPause5m,
                      child: const Text(
                        'Pause 5 min',
                        style: TextStyle(fontWeight: FontWeight.w700),
                      ),
                    ),
                  ),
                ],
                if (isPaused) ...[
                  const SizedBox(width: 10),
                  Expanded(
                    child: OutlinedButton(
                      onPressed: busy ? null : onToggle,
                      child: const Text(
                        'Turn OFF',
                        style: TextStyle(fontWeight: FontWeight.w700),
                      ),
                    ),
                  ),
                ],
              ],
            ),
          ],
        ),
      ),
    );
  }
}
