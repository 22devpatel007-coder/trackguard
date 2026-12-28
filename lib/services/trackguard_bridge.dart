import 'dart:async';

import 'package:flutter/services.dart';

import '../models/trackguard_models.dart';

/// Clean Dart bridge to TrackGuard's native Kotlin engine.
class TrackGuardBridge {
  static const MethodChannel _control = MethodChannel(
    'com.trackguard.app/control',
  );
  static const EventChannel _events = EventChannel('com.trackguard.app/events');

  Stream<Map<Object?, Object?>> get eventsStream => _events
      .receiveBroadcastStream()
      .where((e) => e is Map<Object?, Object?>)
      .cast<Map<Object?, Object?>>();

  Future<ProtectionStatus> getStatus() async {
    final res = await _control.invokeMethod<Map<Object?, Object?>>('getStatus');
    return res == null
        ? ProtectionStatus.initial()
        : ProtectionStatus.fromMap(res);
  }

  Future<bool> startVpn() async =>
      (await _control.invokeMethod<bool>('startVpn')) ?? false;
  Future<void> stopVpn() => _control.invokeMethod<void>('stopVpn');
  Future<void> pause5m() => _control.invokeMethod<void>('pause5m');
  Future<void> resume() => _control.invokeMethod<void>('resume');

  Future<void> setGlobalMode(String mode) =>
      _control.invokeMethod<void>('setGlobalMode', {'mode': mode});

  Future<void> setAppMode(String packageName, String? mode) =>
      _control.invokeMethod<void>('setAppMode', {
        'packageName': packageName,
        'mode': mode,
      });

  Future<void> setZeroTouchPackage(String packageName, bool excluded) =>
      _control.invokeMethod<void>('setZeroTouchPackage', {
        'packageName': packageName,
        'excluded': excluded,
      });

  Future<void> setCategoryEnabled(String categoryId, bool enabled) =>
      _control.invokeMethod<void>('setCategoryEnabled', {
        'categoryId': categoryId,
        'enabled': enabled,
      });

  Future<void> setEngineOption(String key, bool value) => _control
      .invokeMethod<void>('setEngineOption', {'key': key, 'value': value});

  Future<void> allowDomain(String domain) =>
      _control.invokeMethod<void>('allowDomain', {'domain': domain});

  Future<void> blockDomain(String domain) =>
      _control.invokeMethod<void>('blockDomain', {'domain': domain});

  Future<void> removeCustomRule(String domain) =>
      _control.invokeMethod<void>('removeCustomRule', {'domain': domain});

  Future<Map<String, List<String>>> getCustomRules() async {
    final res = await _control.invokeMethod<Map<Object?, Object?>>(
      'getCustomRules',
    );
    if (res == null) {
      return {'allowDomains': [], 'blockDomains': [], 'zeroTouchPackages': []};
    }
    List<String> listOf(String k) {
      final raw = res[k];
      if (raw is List<Object?>) return raw.map((e) => e.toString()).toList();
      return [];
    }

    return {
      'allowDomains': listOf('allowDomains'),
      'blockDomains': listOf('blockDomains'),
      'zeroTouchPackages': listOf('zeroTouchPackages'),
    };
  }

  Future<BlocklistInfo> getBlocklistInfo() async {
    final res = await _control.invokeMethod<Map<Object?, Object?>>(
      'getBlocklistInfo',
    );
    if (res == null) {
      return const BlocklistInfo(
        version: 'offline',
        totalRules: 0,
        externalDomainCount: 0,
        lastUpdatedMs: 0,
        categories: [],
      );
    }
    return BlocklistInfo.fromMap(res);
  }

  Future<Map<String, Object?>> refreshBlocklists() async {
    final res = await _control.invokeMethod<Map<Object?, Object?>>(
      'refreshBlocklists',
    );
    return {
      'ok': res?['ok'] == true,
      'count': res?['count'] ?? 0,
      'error': res?['error']?.toString(),
    };
  }

  Future<List<AppAuditItem>> scanApps({
    bool includeSystem = false,
    bool runDexScan = true,
  }) async {
    final res = await _control.invokeMethod<List<Object?>>('scanApps', {
      'includeSystem': includeSystem,
      'runDexScan': runDexScan,
    });
    if (res == null) return [];
    return res
        .whereType<Map<Object?, Object?>>()
        .map(AppAuditItem.fromMap)
        .toList();
  }

  Future<AppAuditItem?> inspectApp(String packageName) async {
    final res = await _control.invokeMethod<Map<Object?, Object?>>(
      'inspectApp',
      {'packageName': packageName},
    );
    return res == null ? null : AppAuditItem.fromMap(res);
  }

  Future<TodayStats> getTodayStats() async {
    final res = await _control.invokeMethod<Map<Object?, Object?>>(
      'getTodayStats',
    );
    return res == null ? TodayStats.empty() : TodayStats.fromMap(res);
  }

  Future<List<TrafficLogEvent>> getRecentLogs({
    int limit = 150,
    String? packageName,
    String action = 'all',
  }) async {
    final res = await _control.invokeMethod<List<Object?>>('getRecentLogs', {
      'limit': limit,
      'packageName': packageName,
      'action': action,
    });
    if (res == null) return [];
    return res
        .whereType<Map<Object?, Object?>>()
        .map(TrafficLogEvent.fromMap)
        .toList();
  }

  Future<void> clearLogs() => _control.invokeMethod<void>('clearLogs');

  Future<void> openAppSettings(String packageName) => _control
      .invokeMethod<void>('openAppSettings', {'packageName': packageName});
  Future<void> openVpnSettings() =>
      _control.invokeMethod<void>('openVpnSettings');
  Future<void> openPrivacyDashboard() =>
      _control.invokeMethod<void>('openPrivacyDashboard');
  Future<void> openAdsSettings() =>
      _control.invokeMethod<void>('openAdsSettings');
  Future<void> openUsageAccessSettings() =>
      _control.invokeMethod<void>('openUsageAccessSettings');
  Future<void> requestBatteryOptimizationExemption() =>
      _control.invokeMethod<void>('requestBatteryOptimizationExemption');
}
