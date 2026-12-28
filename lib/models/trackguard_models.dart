class ProtectionStatus {
  const ProtectionStatus({
    required this.isRunning,
    required this.isPaused,
    required this.pausedUntilMs,
    required this.globalMode,
    required this.blockQuic,
    required this.blockDotDoh,
    required this.routeIpv6,
    required this.otherVpnActive,
    required this.privateDnsHost,
    required this.ignoringBatteryOptimizations,
    required this.hasUsageAccess,
    required this.zeroTouchCount,
    required this.manufacturer,
    required this.androidVersion,
  });

  final bool isRunning;
  final bool isPaused;
  final int pausedUntilMs;
  final String globalMode; // standard | strict
  final bool blockQuic;
  final bool blockDotDoh;
  final bool routeIpv6;
  final bool otherVpnActive;
  final String? privateDnsHost;
  final bool ignoringBatteryOptimizations;
  final bool hasUsageAccess;
  final int zeroTouchCount;
  final String manufacturer;
  final String androidVersion;

  factory ProtectionStatus.initial() => const ProtectionStatus(
    isRunning: false,
    isPaused: false,
    pausedUntilMs: 0,
    globalMode: 'standard',
    blockQuic: true,
    blockDotDoh: true,
    routeIpv6: true,
    otherVpnActive: false,
    privateDnsHost: null,
    ignoringBatteryOptimizations: true,
    hasUsageAccess: false,
    zeroTouchCount: 0,
    manufacturer: 'Android',
    androidVersion: '',
  );

  factory ProtectionStatus.fromMap(Map<Object?, Object?> m) => ProtectionStatus(
    isRunning: m['isRunning'] == true,
    isPaused: m['isPaused'] == true,
    pausedUntilMs: _asInt(m['pausedUntilMs']),
    globalMode: (m['globalMode'] as String?) ?? 'standard',
    blockQuic: m['blockQuic'] != false,
    blockDotDoh: m['blockDotDoh'] != false,
    routeIpv6: m['routeIpv6'] != false,
    otherVpnActive: m['otherVpnActive'] == true,
    privateDnsHost: m['privateDnsHost'] as String?,
    ignoringBatteryOptimizations: m['ignoringBatteryOptimizations'] != false,
    hasUsageAccess: m['hasUsageAccess'] == true,
    zeroTouchCount: _asInt(m['zeroTouchCount']),
    manufacturer: (m['manufacturer'] as String?) ?? 'Android',
    androidVersion: (m['androidVersion'] as String?) ?? '',
  );
}

class PermissionInfo {
  const PermissionInfo({
    required this.permission,
    required this.label,
    required this.risk,
    required this.detail,
  });

  final String permission;
  final String label;
  final String risk; // high | medium | low
  final String detail;

  factory PermissionInfo.fromMap(Map<Object?, Object?> m) => PermissionInfo(
    permission: (m['permission'] as String?) ?? '',
    label: (m['label'] as String?) ?? '',
    risk: (m['risk'] as String?) ?? 'low',
    detail: (m['detail'] as String?) ?? '',
  );
}

class TrackerSdkInfo {
  const TrackerSdkInfo({
    required this.name,
    required this.category,
    required this.dataCollected,
  });

  final String name;
  final String category;
  final List<String> dataCollected;

  factory TrackerSdkInfo.fromMap(Map<Object?, Object?> m) => TrackerSdkInfo(
    name: (m['name'] as String?) ?? '',
    category: (m['category'] as String?) ?? '',
    dataCollected: _asStringList(m['dataCollected']),
  );
}

class BlockedDomainSummary {
  const BlockedDomainSummary({
    required this.domain,
    required this.owner,
    required this.category,
    required this.reason,
    required this.lastSeenMs,
    required this.hits,
  });

  final String domain;
  final String owner;
  final String category;
  final String reason;
  final int lastSeenMs;
  final int hits;

  factory BlockedDomainSummary.fromMap(Map<Object?, Object?> m) =>
      BlockedDomainSummary(
        domain: (m['domain'] as String?) ?? '',
        owner: (m['owner'] as String?) ?? '',
        category: (m['category'] as String?) ?? '',
        reason: (m['reason'] as String?) ?? '',
        lastSeenMs: _asInt(m['lastSeenMs']),
        hits: _asInt(m['hits']),
      );
}

class AppAuditItem {
  const AppAuditItem({
    required this.packageName,
    required this.appLabel,
    required this.versionName,
    required this.isSystem,
    required this.hasInternet,
    required this.isZeroTouchPayment,
    required this.isLikelyPayment,
    required this.isHybridShoppingUpi,
    required this.effectiveMode,
    required this.hasCustomMode,
    required this.riskScore,
    required this.riskLevel,
    required this.highPermCount,
    required this.grantedPermCount,
    required this.grantedPermissions,
    required this.trackerCount,
    required this.trackers,
    required this.dataCategories,
    required this.blockedCount,
    required this.lastUsedMs,
    this.recentBlockedDomains = const [],
  });

  final String packageName;
  final String appLabel;
  final String versionName;
  final bool isSystem;
  final bool hasInternet;
  final bool isZeroTouchPayment;
  final bool isLikelyPayment;
  final bool isHybridShoppingUpi;
  final String effectiveMode; // standard | strict | firewall | bypass
  final bool hasCustomMode;
  final int riskScore;
  final String riskLevel; // high | medium | low
  final int highPermCount;
  final int grantedPermCount;
  final List<PermissionInfo> grantedPermissions;
  final int trackerCount;
  final List<TrackerSdkInfo> trackers;
  final List<String> dataCategories;
  final int blockedCount;
  final int lastUsedMs;
  final List<BlockedDomainSummary> recentBlockedDomains;

  factory AppAuditItem.fromMap(Map<Object?, Object?> m) => AppAuditItem(
    packageName: (m['packageName'] as String?) ?? '',
    appLabel: (m['appLabel'] as String?) ?? '',
    versionName: (m['versionName'] as String?) ?? '',
    isSystem: m['isSystem'] == true,
    hasInternet: m['hasInternet'] == true,
    isZeroTouchPayment: m['isZeroTouchPayment'] == true,
    isLikelyPayment: m['isLikelyPayment'] == true,
    isHybridShoppingUpi: m['isHybridShoppingUpi'] == true,
    effectiveMode: (m['effectiveMode'] as String?) ?? 'standard',
    hasCustomMode: m['hasCustomMode'] == true,
    riskScore: _asInt(m['riskScore']),
    riskLevel: (m['riskLevel'] as String?) ?? 'low',
    highPermCount: _asInt(m['highPermCount']),
    grantedPermCount: _asInt(m['grantedPermCount']),
    grantedPermissions: _asMapList(m['grantedPermissions'])
        .map(PermissionInfo.fromMap)
        .toList(),
    trackerCount: _asInt(m['trackerCount']),
    trackers: _asMapList(m['trackers']).map(TrackerSdkInfo.fromMap).toList(),
    dataCategories: _asStringList(m['dataCategories']),
    blockedCount: _asInt(m['blockedCount']),
    lastUsedMs: _asInt(m['lastUsedMs']),
    recentBlockedDomains: _asMapList(m['recentBlockedDomains'])
        .map(BlockedDomainSummary.fromMap)
        .toList(),
  );
}

class TrafficLogEvent {
  const TrafficLogEvent({
    required this.timestampMs,
    required this.packageName,
    required this.appLabel,
    required this.domain,
    required this.remoteIp,
    required this.remotePort,
    required this.protocol,
    required this.action,
    required this.category,
    required this.owner,
    required this.reason,
    required this.dataCollected,
    required this.viaCname,
  });

  final int timestampMs;
  final String packageName;
  final String appLabel;
  final String domain;
  final String remoteIp;
  final int remotePort;
  final String protocol;
  final String action; // block | allow | bypass_zero_touch
  final String category;
  final String owner;
  final String reason;
  final String dataCollected;
  final bool viaCname;

  bool get isBlocked => action == 'block';

  factory TrafficLogEvent.fromMap(Map<Object?, Object?> m) => TrafficLogEvent(
    timestampMs: _asInt(m['timestampMs']),
    packageName: (m['packageName'] as String?) ?? '',
    appLabel: (m['appLabel'] as String?) ?? '',
    domain: (m['domain'] as String?) ?? '',
    remoteIp: (m['remoteIp'] as String?) ?? '',
    remotePort: _asInt(m['remotePort']),
    protocol: (m['protocol'] as String?) ?? 'TCP',
    action: (m['action'] as String?) ?? 'allow',
    category: (m['category'] as String?) ?? '',
    owner: (m['owner'] as String?) ?? '',
    reason: (m['reason'] as String?) ?? '',
    dataCollected: (m['dataCollected'] as String?) ?? '',
    viaCname: m['viaCname'] == true,
  );
}

class TodayStats {
  const TodayStats({
    required this.blockedToday,
    required this.allowedToday,
    required this.appsTrackedToday,
    required this.cnameCaughtToday,
    required this.topApps,
    required this.topOwners,
  });

  final int blockedToday;
  final int allowedToday;
  final int appsTrackedToday;
  final int cnameCaughtToday;
  final List<TopAppStat> topApps;
  final List<TopOwnerStat> topOwners;

  factory TodayStats.empty() => const TodayStats(
    blockedToday: 0,
    allowedToday: 0,
    appsTrackedToday: 0,
    cnameCaughtToday: 0,
    topApps: [],
    topOwners: [],
  );

  factory TodayStats.fromMap(Map<Object?, Object?> m) => TodayStats(
    blockedToday: _asInt(m['blockedToday']),
    allowedToday: _asInt(m['allowedToday']),
    appsTrackedToday: _asInt(m['appsTrackedToday']),
    cnameCaughtToday: _asInt(m['cnameCaughtToday']),
    topApps: _asMapList(m['topApps']).map(TopAppStat.fromMap).toList(),
    topOwners: _asMapList(m['topOwners']).map(TopOwnerStat.fromMap).toList(),
  );
}

class TopAppStat {
  const TopAppStat({
    required this.packageName,
    required this.appLabel,
    required this.blockedCount,
  });
  final String packageName;
  final String appLabel;
  final int blockedCount;

  factory TopAppStat.fromMap(Map<Object?, Object?> m) => TopAppStat(
    packageName: (m['packageName'] as String?) ?? '',
    appLabel: (m['appLabel'] as String?) ?? '',
    blockedCount: _asInt(m['blockedCount']),
  );
}

class TopOwnerStat {
  const TopOwnerStat({required this.owner, required this.blockedCount});
  final String owner;
  final int blockedCount;

  factory TopOwnerStat.fromMap(Map<Object?, Object?> m) => TopOwnerStat(
    owner: (m['owner'] as String?) ?? '',
    blockedCount: _asInt(m['blockedCount']),
  );
}

class BlocklistCategory {
  const BlocklistCategory({
    required this.id,
    required this.label,
    required this.defaultStrictOnly,
    required this.enabled,
    required this.dataCollected,
  });

  final String id;
  final String label;
  final bool defaultStrictOnly;
  final bool enabled;
  final List<String> dataCollected;

  factory BlocklistCategory.fromMap(Map<Object?, Object?> m) =>
      BlocklistCategory(
        id: (m['id'] as String?) ?? '',
        label: (m['label'] as String?) ?? '',
        defaultStrictOnly: m['defaultStrictOnly'] == true,
        enabled: m['enabled'] != false,
        dataCollected: _asStringList(m['dataCollected']),
      );
}

class BlocklistInfo {
  const BlocklistInfo({
    required this.version,
    required this.totalRules,
    required this.externalDomainCount,
    required this.lastUpdatedMs,
    required this.categories,
  });

  final String version;
  final int totalRules;
  final int externalDomainCount;
  final int lastUpdatedMs;
  final List<BlocklistCategory> categories;

  factory BlocklistInfo.fromMap(Map<Object?, Object?> m) => BlocklistInfo(
    version: (m['version'] as String?) ?? '',
    totalRules: _asInt(m['totalRules']),
    externalDomainCount: _asInt(m['externalDomainCount']),
    lastUpdatedMs: _asInt(m['lastUpdatedMs']),
    categories: _asMapList(m['categories'])
        .map(BlocklistCategory.fromMap)
        .toList(),
  );
}

int _asInt(Object? v) => v is int ? v : (v is num ? v.toInt() : 0);

List<String> _asStringList(Object? v) {
  if (v is List<Object?>) {
    return v
        .map((e) => e?.toString() ?? '')
        .where((s) => s.isNotEmpty)
        .toList();
  }
  return const [];
}

List<Map<Object?, Object?>> _asMapList(Object? v) {
  if (v is List<Object?>) {
    return v.whereType<Map<Object?, Object?>>().toList();
  }
  return const [];
}
