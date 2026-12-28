import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'models/trackguard_models.dart';
import 'screens/app_detail_screen.dart';
import 'screens/dashboard_screen.dart';
import 'screens/data_perms_screen.dart';
import 'screens/live_log_screen.dart';
import 'screens/settings_screen.dart';
import 'services/trackguard_bridge.dart';
import 'theme/app_theme.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  SystemChrome.setSystemUIOverlayStyle(
    const SystemUiOverlayStyle(
      statusBarColor: AppTheme.bg,
      statusBarIconBrightness: Brightness.light,
      systemNavigationBarColor: AppTheme.bg,
      systemNavigationBarIconBrightness: Brightness.light,
    ),
  );
  runApp(const TrackGuardApp());
}

class TrackGuardApp extends StatelessWidget {
  const TrackGuardApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'TrackGuard',
      debugShowCheckedModeBanner: false,
      theme: AppTheme.blackWhiteTheme(),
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
  bool _scanningTrackers = false;
  String? _appsError;
  int _scanGeneration = 0;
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
    _eventSub = _bridge.eventsStream.listen((msg) {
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
    }, onError: (_) {});
  }

  Future<void> _refreshAll({required bool includeAppScan}) async {
    // Run app scan in parallel so Data & Perms never waits on stats/logs.
    final futures = <Future<void>>[
      _refreshStatusAndStats(),
      _refreshLogs(),
      if (includeAppScan) _scanApps(),
    ];
    await Future.wait(futures);
  }

  Future<void> _refreshStatusAndStats() async {
    try {
      final s = await _bridge.getStatus().timeout(const Duration(seconds: 8));
      final st = await _bridge.getTodayStats().timeout(
        const Duration(seconds: 8),
      );
      if (!mounted) return;
      setState(() {
        _status = s;
        _stats = st;
      });
    } catch (_) {}
  }

  Future<void> _refreshLogs() async {
    try {
      final l = await _bridge
          .getRecentLogs(limit: 200)
          .timeout(const Duration(seconds: 8));
      if (!mounted) return;
      setState(() => _logs = l);
    } catch (_) {}
  }

  Future<void> _scanApps() async {
    if (!mounted) return;
    final gen = ++_scanGeneration;
    setState(() {
      if (_apps.isEmpty) _appsLoading = true;
      _appsError = null;
      _scanningTrackers = false;
    });

    // Phase 1: INSTANT list of apps + granted permissions (uses cached DEX results if any).
    try {
      final fastList = await _bridge
          .scanApps(includeSystem: _includeSystem, runDexScan: false)
          .timeout(const Duration(seconds: 15));
      if (!mounted || gen != _scanGeneration) return;
      setState(() {
        _apps = fastList;
        _appsLoading = false;
        _appsError = null;
        _scanningTrackers = true;
      });
    } catch (e) {
      if (!mounted || gen != _scanGeneration) return;
      setState(() {
        _appsLoading = false;
        _scanningTrackers = false;
        _appsError = _apps.isEmpty ? 'Could not load installed apps: $e' : null;
      });
      return;
    }

    // Phase 2: Fast single-pass DEX tracker scan in background (never blocks viewing apps).
    try {
      final fullList = await _bridge
          .scanApps(includeSystem: _includeSystem, runDexScan: true)
          .timeout(const Duration(seconds: 60));
      if (!mounted || gen != _scanGeneration) return;
      setState(() {
        _apps = fullList;
        _scanningTrackers = false;
      });
    } catch (_) {
      if (!mounted || gen != _scanGeneration) return;
      setState(() => _scanningTrackers = false);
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

  Future<void> _toggleBlockApp(AppAuditItem app, bool blockTracking) async {
    await _bridge.setAppMode(
      app.packageName,
      blockTracking ? 'standard' : 'bypass',
    );
    await _refreshAll(includeAppScan: true);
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
    final titles = ['TrackGuard', 'Data & Perms', 'Activity', 'Settings'];

    return Scaffold(
      appBar: AppBar(
        title: Text(titles[_tab]),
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
            totalScannedApps: _apps.length,
            busy: _vpnBusy,
            bridge: _bridge,
            onToggleVpn: _toggleVpn,
            onPause5m: _pause5m,
            onResume: _resume,
            onChangeGlobalMode: _changeGlobalMode,
            onOpenDataPermsTab: () => setState(() => _tab = 1),
            onOpenAppByPackage: _openAppDetail,
          ),
          DataPermsScreen(
            apps: _apps,
            loading: _appsLoading,
            scanningTrackers: _scanningTrackers,
            errorMessage: _appsError,
            includeSystem: _includeSystem,
            onToggleIncludeSystem: (v) {
              setState(() => _includeSystem = v);
              _scanApps();
            },
            onRefresh: _scanApps,
            onSelectApp: (app) => _openAppDetail(app.packageName),
            onToggleBlockApp: _toggleBlockApp,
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
      bottomNavigationBar: Container(
        decoration: const BoxDecoration(
          border: Border(top: BorderSide(color: AppTheme.border, width: 1)),
        ),
        child: NavigationBar(
          selectedIndex: _tab,
          onDestinationSelected: (i) {
            setState(() => _tab = i);
            if (i == 1 && _apps.isEmpty && !_appsLoading) _scanApps();
            if (i == 2) _refreshLogs();
            if (i == 0) _refreshStatusAndStats();
          },
          destinations: const [
            NavigationDestination(
              icon: Icon(Icons.shield_outlined),
              selectedIcon: Icon(Icons.shield_rounded),
              label: 'Home',
            ),
            NavigationDestination(
              icon: Icon(Icons.visibility_outlined),
              selectedIcon: Icon(Icons.visibility_rounded),
              label: 'Data & Perms',
            ),
            NavigationDestination(
              icon: Icon(Icons.list_rounded),
              selectedIcon: Icon(Icons.list_rounded),
              label: 'Activity',
            ),
            NavigationDestination(
              icon: Icon(Icons.settings_outlined),
              selectedIcon: Icon(Icons.settings_rounded),
              label: 'Settings',
            ),
          ],
        ),
      ),
    );
  }
}
