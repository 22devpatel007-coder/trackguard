import 'dart:async';

import 'package:flutter/material.dart';

import 'models/trackguard_models.dart';
import 'screens/app_detail_screen.dart';
import 'screens/apps_screen.dart';
import 'screens/dashboard_screen.dart';
import 'screens/live_log_screen.dart';
import 'screens/settings_screen.dart';
import 'services/trackguard_bridge.dart';
import 'theme/app_theme.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const TrackGuardApp());
}

class TrackGuardApp extends StatelessWidget {
  const TrackGuardApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'TrackGuard',
      debugShowCheckedModeBanner: false,
      theme: AppTheme.darkTheme(),
      home: const HomeShell(),
    );
  }
}

class HomeShell extends StatefulWidget {
  const HomeShell({super.key});

  @override
  State<HomeShell> createState() => _HomeShellState();
}

class _HomeShellState extends State<HomeShell> with WidgetsBindingObserver {
  final TrackGuardBridge _bridge = TrackGuardBridge();

  int _tab = 0;
  bool _vpnBusy = false;
  bool _appsLoading = false;
  bool _includeSystem = false;
  String _logFilter = 'all';

  ProtectionStatus _status = ProtectionStatus.initial();
  TodayStats _stats = TodayStats.empty();
  List<AppAuditItem> _apps = [];
  List<TrafficLogEvent> _logs = [];

  StreamSubscription<Map<Object?, Object?>>? _eventSub;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _subscribeLiveEvents();
    _refreshAll(includeAppScan: true);
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      _refreshAll(includeAppScan: false);
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _eventSub?.cancel();
    super.dispose();
  }

  void _subscribeLiveEvents() {
    _eventSub = _bridge.eventsStream.listen(
      (msg) {
        final type = msg['type'];
        if (type == 'state') {
          _refreshStatusAndStats();
        } else if (type == 'traffic_batch') {
          final rawEvents = msg['events'];
          if (rawEvents is List<Object?>) {
            final incoming = rawEvents
                .whereType<Map<Object?, Object?>>()
                .map(TrafficLogEvent.fromMap)
                .toList();
            if (incoming.isNotEmpty && mounted) {
              setState(() {
                _logs = [...incoming.reversed, ..._logs].take(250).toList();
              });
              _refreshStatusAndStats();
            }
          }
        }
      },
      onError: (_) {
        // Ignore gracefully when running outside Android device.
      },
    );
  }

  Future<void> _refreshAll({required bool includeAppScan}) async {
    await _refreshStatusAndStats();
    await _refreshLogs();
    if (includeAppScan) {
      await _scanApps();
    }
  }

  Future<void> _refreshStatusAndStats() async {
    try {
      final s = await _bridge.getStatus();
      final st = await _bridge.getTodayStats();
      if (!mounted) return;
      setState(() {
        _status = s;
        _stats = st;
      });
    } catch (_) {
      // Graceful no-op outside Android runtime.
    }
  }

  Future<void> _refreshLogs() async {
    try {
      final l = await _bridge.getRecentLogs(limit: 200);
      if (!mounted) return;
      setState(() => _logs = l);
    } catch (_) {}
  }

  Future<void> _scanApps() async {
    if (!mounted) return;
    setState(() => _appsLoading = true);
    try {
      final list = await _bridge.scanApps(
        includeSystem: _includeSystem,
        runDexScan: true,
      );
      if (!mounted) return;
      setState(() {
        _apps = list;
        _appsLoading = false;
      });
    } catch (_) {
      if (mounted) setState(() => _appsLoading = false);
    }
  }

  Future<void> _toggleVpn() async {
    setState(() => _vpnBusy = true);
    try {
      if (_status.isRunning) {
        await _bridge.stopVpn();
      } else {
        final started = await _bridge.startVpn();
        if (!started && mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(content: Text('VPN permission was cancelled.')),
          );
        }
      }
      await Future<void>.delayed(const Duration(milliseconds: 350));
      await _refreshStatusAndStats();
    } finally {
      if (mounted) setState(() => _vpnBusy = false);
    }
  }

  Future<void> _pause5m() async {
    await _bridge.pause5m();
    await _refreshStatusAndStats();
  }

  Future<void> _resume() async {
    await _bridge.resume();
    await _refreshStatusAndStats();
  }

  Future<void> _changeGlobalMode(String mode) async {
    await _bridge.setGlobalMode(mode);
    await _refreshStatusAndStats();
  }

  void _openAppDetail(String packageName) {
    Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => AppDetailScreen(
          packageName: packageName,
          bridge: _bridge,
          onChanged: () => _refreshAll(includeAppScan: true),
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final highRiskCount = _apps.where((a) => a.riskLevel == 'high').length;
    final titles = ['TrackGuard', 'App Auditor', 'Live Traffic', 'Settings'];

    return Scaffold(
      appBar: AppBar(
        title: Row(
          children: [
            const Icon(Icons.shield_rounded, color: AppTheme.emerald, size: 22),
            const SizedBox(width: 8),
            Text(titles[_tab]),
          ],
        ),
        actions: [
          if (_tab == 0 || _tab == 1)
            IconButton(
              tooltip: 'Refresh',
              onPressed: () => _refreshAll(includeAppScan: _tab == 1),
              icon: const Icon(Icons.refresh_rounded),
            ),
        ],
      ),
      body: IndexedStack(
        index: _tab,
        children: [
          DashboardScreen(
            status: _status,
            stats: _stats,
            highRiskAppCount: highRiskCount,
            totalScannedApps: _apps.length,
            busy: _vpnBusy,
            bridge: _bridge,
            onToggleVpn: _toggleVpn,
            onPause5m: _pause5m,
            onResume: _resume,
            onChangeGlobalMode: _changeGlobalMode,
            onOpenAppByPackage: _openAppDetail,
          ),
          AppsScreen(
            apps: _apps,
            loading: _appsLoading,
            includeSystem: _includeSystem,
            onToggleIncludeSystem: (v) {
              setState(() => _includeSystem = v);
              _scanApps();
            },
            onRefresh: _scanApps,
            onSelectApp: (app) => _openAppDetail(app.packageName),
          ),
          LiveLogScreen(
            events: _logs,
            filter: _logFilter,
            bridge: _bridge,
            onChangeFilter: (f) => setState(() => _logFilter = f),
            onClear: () async {
              await _bridge.clearLogs();
              await _refreshLogs();
              await _refreshStatusAndStats();
            },
            onRuleUpdated: () => _refreshAll(includeAppScan: false),
          ),
          SettingsScreen(
            status: _status,
            bridge: _bridge,
            onRefreshAll: () => _refreshAll(includeAppScan: false),
          ),
        ],
      ),
      bottomNavigationBar: NavigationBar(
        selectedIndex: _tab,
        onDestinationSelected: (i) {
          setState(() => _tab = i);
          if (i == 2) _refreshLogs();
          if (i == 0) _refreshStatusAndStats();
        },
        destinations: const [
          NavigationDestination(
            icon: Icon(Icons.shield_outlined),
            selectedIcon: Icon(Icons.shield_rounded),
            label: 'Shield',
          ),
          NavigationDestination(
            icon: Icon(Icons.apps_outlined),
            selectedIcon: Icon(Icons.apps_rounded),
            label: 'Apps',
          ),
          NavigationDestination(
            icon: Icon(Icons.list_alt_outlined),
            selectedIcon: Icon(Icons.list_alt_rounded),
            label: 'Live Log',
          ),
          NavigationDestination(
            icon: Icon(Icons.tune_rounded),
            selectedIcon: Icon(Icons.tune_rounded),
            label: 'Settings',
          ),
        ],
      ),
    );
  }
}
