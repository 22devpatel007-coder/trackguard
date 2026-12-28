import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

class RiskBadge extends StatelessWidget {
  const RiskBadge({super.key, required this.level, this.labelOverride});

  final String level; // high | medium | low | safe | info
  final String? labelOverride;

  @override
  Widget build(BuildContext context) {
    final (Color color, String text) = switch (level) {
      'high' => (AppTheme.crimson, labelOverride ?? 'HIGH'),
      'medium' => (AppTheme.amber, labelOverride ?? 'MEDIUM'),
      'safe' => (AppTheme.sky, labelOverride ?? 'UPI SAFE'),
      'info' => (AppTheme.slate, labelOverride ?? 'INFO'),
      _ => (AppTheme.emerald, labelOverride ?? 'LOW'),
    };

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.14),
        borderRadius: BorderRadius.circular(999),
        border: Border.all(color: color.withValues(alpha: 0.45), width: 1),
      ),
      child: Text(
        text,
        style: TextStyle(
          color: color,
          fontSize: 10.5,
          fontWeight: FontWeight.w700,
          letterSpacing: 0.4,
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
      return const RiskBadge(level: 'safe', labelOverride: 'ZERO-TOUCH');
    }
    return switch (mode) {
      'firewall' => const RiskBadge(
        level: 'high',
        labelOverride: 'NO INTERNET',
      ),
      'strict' => const RiskBadge(level: 'medium', labelOverride: 'STRICT'),
      'bypass' => const RiskBadge(level: 'info', labelOverride: 'BYPASS'),
      _ => const RiskBadge(level: 'low', labelOverride: 'STANDARD'),
    };
  }
}
