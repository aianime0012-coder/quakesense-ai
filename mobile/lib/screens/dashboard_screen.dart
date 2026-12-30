import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import '../models/seismic_models.dart';
import '../services/api_service.dart';
import '../services/location_service.dart';
import '../services/seismic_sensor_service.dart';
import '../widgets/quake_list.dart';
import '../widgets/risk_card.dart';

class DashboardScreen extends StatefulWidget {
  const DashboardScreen({super.key});

  @override
  State<DashboardScreen> createState() => _DashboardScreenState();
}

class _DashboardScreenState extends State<DashboardScreen> {
  final _api = ApiService();
  final _locationService = LocationService();
  final _sensorService = SeismicSensorService();
  final _locationController = TextEditingController();

  AlertDashboard? _dashboard;
  bool _loading = true;
  String? _error;
  bool _sensorActive = false;
  double _liveG = 0.0;
  String _sensorStatus = 'Accelerometer monitor paused';
  String _locationLabel = 'Detecting GPS...';

  double? _lat;
  double? _lon;

  @override
  void initState() {
    super.initState();
    _detectAndLoad();
  }

  @override
  void dispose() {
    _sensorService.stopListening();
    _locationController.dispose();
    super.dispose();
  }

  Future<void> _detectAndLoad() async {
    setState(() {
      _loading = true;
      _error = null;
    });

    try {
      final pos = await _locationService.getCurrentLocation();
      _lat = pos.latitude;
      _lon = pos.longitude;
      _locationLabel = 'Live GPS';
    } catch (_) {
      if (_lat == null || _lon == null) {
        if (!mounted) return;
        setState(() {
          _loading = false;
          _locationLabel = 'GPS unavailable — enter city or lat, lon';
        });
        return;
      }
    }

    await _loadData();
  }

  Future<void> _applyManualLocation() async {
    final raw = _locationController.text.trim();
    if (raw.isEmpty) return;

    final coordMatch = RegExp(
      r'^\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*$',
    ).firstMatch(raw);

    if (coordMatch != null) {
      _lat = double.parse(coordMatch.group(1)!);
      _lon = double.parse(coordMatch.group(2)!);
      _locationLabel = 'Manual Coordinates';
      await _loadData();
      return;
    }

    setState(() => _loading = true);
    try {
      final loc = await _api.geocodeLocation(raw);
      _lat = loc.latitude;
      _lon = loc.longitude;
      _locationLabel = loc.name.split(',').take(2).join(', ');
      await _loadData();
    } catch (e) {
      if (!mounted) return;
      setState(() => _loading = false);
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('Could not find "$raw": $e')),
      );
    }
  }

  Future<void> _loadData() async {
    if (_lat == null || _lon == null) {
      await _detectAndLoad();
      return;
    }
    setState(() {
      _loading = true;
      _error = null;
    });

    try {
      final dash = await _api.fetchDashboard(
        latitude: _lat!,
        longitude: _lon!,
      );
      if (!mounted) return;
      setState(() {
        _dashboard = dash;
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _error = e.toString();
        _loading = false;
      });
    }
  }

  void _toggleSensor(bool enabled) {
    setState(() {
      _sensorActive = enabled;
      _sensorStatus = enabled
          ? 'Listening for P-wave acceleration spikes...'
          : 'Accelerometer monitor paused';
    });

    if (enabled) {
      _sensorService.startListening(
        onSample: (g) {
          if (mounted) {
            setState(() => _liveG = g);
          }
        },
        onCandidateTrigger: (window, staLta) async {
          if (_lat == null || _lon == null) return;
          try {
            final res = await _api.sendSensorWindow(
              deviceId: 'flutter-device-local',
              latitude: _lat!,
              longitude: _lon!,
              samples: window,
            );
            if (!mounted) return;
            setState(() => _sensorStatus = res.message);
            if (res.crowdAlertTriggered) {
              _showAlertDialog(res.message);
            }
          } catch (e) {
            if (mounted) {
              setState(() => _sensorStatus = 'Sensor upload failed: $e');
            }
          }
        },
      );
    } else {
      _sensorService.stopListening();
    }
  }

  Future<void> _simulatePWaveTest() async {
    if (_lat == null || _lon == null) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('Set a location or enable GPS first.')),
      );
      return;
    }
    final now = DateTime.now().millisecondsSinceEpoch;
    final samples = <Map<String, dynamic>>[
      for (var i = 0; i < 15; i++)
        {'timestamp_ms': now + i * 20, 'x': 0.01, 'y': 0.01, 'z': 9.81},
      for (var i = 0; i < 6; i++)
        {'timestamp_ms': now + (15 + i) * 20, 'x': 1.5, 'y': -1.2, 'z': 10.7},
    ];
    try {
      final res = await _api.sendSensorWindow(
        deviceId: 'sim-test-${now % 10000}',
        latitude: _lat!,
        longitude: _lon!,
        samples: samples,
      );
      if (!mounted) return;
      setState(() => _sensorStatus = res.message);
      await _loadData();
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('Simulation failed: $e')),
        );
      }
    }
  }

  void _showAlertDialog(String message) {
    showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('EARTHQUAKE EARLY WARNING'),
        content: Text('$message\n\nDrop, Cover, and Hold On immediately!'),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(),
            child: const Text('OK'),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('QuakeSense AI'),
        actions: [
          IconButton(
            icon: const Icon(Icons.refresh),
            onPressed: _loadData,
            tooltip: 'Refresh seismic data',
          ),
        ],
      ),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : _error != null
              ? Center(
                  child: Padding(
                    padding: const EdgeInsets.all(24),
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        const Icon(Icons.cloud_off, size: 48),
                        const SizedBox(height: 12),
                        Text(_error!, textAlign: TextAlign.center),
                        const SizedBox(height: 16),
                        FilledButton(
                          onPressed: _loadData,
                          child: const Text('Retry'),
                        ),
                      ],
                    ),
                  ),
                )
              : RefreshIndicator(
                  onRefresh: _loadData,
                  child: ListView(
                    padding: const EdgeInsets.all(16),
                    children: [
                      Row(
                        children: [
                          Expanded(
                            child: TextField(
                              controller: _locationController,
                              decoration: const InputDecoration(
                                hintText: 'Enter city or lat, lon',
                                isDense: true,
                                border: OutlineInputBorder(),
                              ),
                              onSubmitted: (_) => _applyManualLocation(),
                            ),
                          ),
                          const SizedBox(width: 8),
                          FilledButton(
                            onPressed: _applyManualLocation,
                            child: const Text('Set'),
                          ),
                          const SizedBox(width: 6),
                          IconButton(
                            onPressed: _detectAndLoad,
                            icon: const Icon(Icons.my_location),
                            tooltip: 'Use Live GPS',
                          ),
                        ],
                      ),
                      const SizedBox(height: 8),
                      if (_dashboard != null) ...[
                        Text(
                          '$_locationLabel: ${_lat!.toStringAsFixed(4)}, ${_lon!.toStringAsFixed(4)} '
                          '(${_dashboard!.dataSource})',
                          style: Theme.of(context).textTheme.labelMedium,
                        ),
                        const SizedBox(height: 12),
                        RiskCard(
                          forecast: _dashboard!.forecast,
                          activeCrowdTriggers: _dashboard!.activeCrowdTriggers,
                        ),
                      ] else
                        Card(
                          child: Padding(
                            padding: const EdgeInsets.all(16),
                            child: Text(_locationLabel),
                          ),
                        ),
                      const SizedBox(height: 12),
                      Card(
                        child: Padding(
                          padding: const EdgeInsets.all(16),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              SwitchListTile(
                                contentPadding: EdgeInsets.zero,
                                title: const Text('Phone Seismic Sensor Monitor'),
                                subtitle: Text(
                                  '$_sensorStatus (Live: ${_liveG.toStringAsFixed(4)} g)',
                                ),
                                value: _sensorActive,
                                onChanged: _toggleSensor,
                              ),
                              Align(
                                alignment: Alignment.centerRight,
                                child: OutlinedButton.icon(
                                  onPressed: _simulatePWaveTest,
                                  icon: const Icon(Icons.sensors),
                                  label: const Text('Simulate P-Wave Trigger'),
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                      const SizedBox(height: 16),
                      if (_dashboard != null) ...[
                        Text(
                          'Recent Nearby Seismic Activity (7d)',
                          style: Theme.of(context)
                              .textTheme
                              .titleMedium
                              ?.copyWith(fontWeight: FontWeight.bold),
                        ),
                        const SizedBox(height: 8),
                        QuakeList(events: _dashboard!.recentEarthquakes),
                      ],
                      const SizedBox(height: 16),
                      Card(
                        child: Padding(
                          padding: const EdgeInsets.all(16),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                'About & Support',
                                style: Theme.of(context)
                                    .textTheme
                                    .titleMedium
                                    ?.copyWith(fontWeight: FontWeight.bold),
                              ),
                              const SizedBox(height: 4),
                              Text(
                                'QuakeSense AI • Open-source seismic early warning & P-wave detector.',
                                style: Theme.of(context).textTheme.bodySmall,
                              ),
                              const SizedBox(height: 12),
                              Row(
                                children: [
                                  Expanded(
                                    child: OutlinedButton.icon(
                                      onPressed: () {
                                        Clipboard.setData(
                                          const ClipboardData(
                                            text: 'https://github.com/aianime0012-coder/quakesense-ai',
                                          ),
                                        );
                                        ScaffoldMessenger.of(context).showSnackBar(
                                          const SnackBar(
                                            content: Text('GitHub link copied to clipboard'),
                                          ),
                                        );
                                      },
                                      icon: const Icon(Icons.code, size: 18),
                                      label: const Text('GitHub'),
                                    ),
                                  ),
                                  const SizedBox(width: 8),
                                  Expanded(
                                    child: FilledButton.icon(
                                      onPressed: () {
                                        Clipboard.setData(
                                          const ClipboardData(
                                            text: 'https://buymeacoffee.com/aianimecoder',
                                          ),
                                        );
                                        ScaffoldMessenger.of(context).showSnackBar(
                                          const SnackBar(
                                            content: Text('Buy Me a Coffee link copied to clipboard'),
                                          ),
                                        );
                                      },
                                      icon: const Icon(Icons.favorite, size: 18),
                                      label: const Text('Buy Me a Coffee'),
                                    ),
                                  ),
                                ],
                              ),
                            ],
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
    );
  }
}
