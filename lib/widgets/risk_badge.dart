import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

/// Minimal black & white pill label.
class RiskBadge extends StatelessWidget {
  const RiskBadge({super.key, required this.level, this.labelOverride});

  final String level; // high | medium | low | safe | info
  final String? labelOverride;

  @override
  Widget build(BuildContext context) {
    final bool filled = level == 'high' || level == 'safe';
    final String text = switch (level) {
      'high' => labelOverride ?? 'HIGH RISK',
      'medium' => labelOverride ?? 'MEDIUM',
      'safe' => labelOverride ?? 'UPI SAFE',
      'info' => labelOverride ?? 'INFO',
      _ => labelOverride ?? 'LOW',
    };

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: filled ? AppTheme.white : AppTheme.bg,
        borderRadius: BorderRadius.circular(999),
        border: Border.all(
          color: filled ? AppTheme.white : AppTheme.borderStrong,
          width: 1,
        ),
      ),
      child: Text(
        text,
        style: TextStyle(
          color: filled ? AppTheme.black : AppTheme.textPrimary,
          fontSize: 10.5,
          fontWeight: FontWeight.w700,
          letterSpacing: 0.3,
        ),
      ),
    );
  }
}

class ModeChipLabel extends StatelessWidget {
  const ModeChipLabel({
    super.key,
    required this.mode,
    this.isZeroTouch = false,
  });

  final String mode;
  final bool isZeroTouch;

  @override
  Widget build(BuildContext context) {
    if (isZeroTouch) {
      return const RiskBadge(level: 'safe', labelOverride: 'UPI SAFE');
    }
    return switch (mode) {
      'firewall' => const RiskBadge(
        level: 'high',
        labelOverride: 'NO INTERNET',
      ),
      'strict' => const RiskBadge(level: 'medium', labelOverride: 'STRONG'),
      'bypass' => const RiskBadge(level: 'info', labelOverride: 'ALLOWED'),
      _ => const RiskBadge(level: 'low', labelOverride: 'BLOCKING'),
    };
  }
}
