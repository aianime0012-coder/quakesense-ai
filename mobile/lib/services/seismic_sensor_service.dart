import 'dart:async';
import 'dart:math';
import 'package:sensors_plus/sensors_plus.dart';

class AccelerometerPoint {
  final int timestampMs;
  final double x;
  final double y;
  final double z;

  AccelerometerPoint({
    required this.timestampMs,
    required this.x,
    required this.y,
    required this.z,
  });

  Map<String, dynamic> toJson() => {
        'timestamp_ms': timestampMs,
        'x': x,
        'y': y,
        'z': z,
      };
}

/// Monitors the phone's 3-axis accelerometer in real time using an on-device
/// STA/LTA pre-filter before uploading candidate P-wave windows to the AI backend.
class SeismicSensorService {
  StreamSubscription<AccelerometerEvent>? _sub;
  final List<AccelerometerPoint> _buffer = [];
  static const int _windowSize = 25;

  bool get isListening => _sub != null;

  void startListening({
    required void Function(List<Map<String, dynamic>> window, double staLta)
        onCandidateTrigger,
    void Function(double liveDynamicG)? onSample,
    void Function(Object error)? onError,
  }) {
    stopListening();
    _buffer.clear();

    _sub = accelerometerEventStream(
      samplingPeriod: const Duration(milliseconds: 40),
    ).listen((event) {
      final point = AccelerometerPoint(
        timestampMs: DateTime.now().millisecondsSinceEpoch,
        x: event.x,
        y: event.y,
        z: event.z,
      );
      _buffer.add(point);
      if (_buffer.length > _windowSize) {
        _buffer.removeAt(0);
      }

      final result = _computeStaLta(_buffer);
      onSample?.call(result.peakG);

      if (_buffer.length == _windowSize &&
          result.staLta >= 3.2 &&
          result.peakG >= 0.015) {
        onCandidateTrigger(
          _buffer.map((e) => e.toJson()).toList(),
          result.staLta,
        );
        _buffer.clear();
      }
    }, onError: (Object err) {
      onError?.call(err);
    });
  }

  void stopListening() {
    _sub?.cancel();
    _sub = null;
  }

  ({double staLta, double peakG}) _computeStaLta(
    List<AccelerometerPoint> samples,
  ) {
    if (samples.isEmpty) return (staLta: 1.0, peakG: 0.0);

    final mags = samples
        .map((s) => sqrt(s.x * s.x + s.y * s.y + s.z * s.z))
        .toList();

    if (mags.length < 10) {
      final mean = mags.reduce((a, b) => a + b) / mags.length;
      final dynamic = mags.map((m) => (m - mean).abs()).toList();
      final peakG = dynamic.reduce(max) / 9.80665;
      return (staLta: 1.0, peakG: peakG);
    }

    final split = max(3, mags.length ~/ 4);
    final ltaMags = mags.sublist(0, mags.length - split);
    final baseline = ltaMags.reduce((a, b) => a + b) / ltaMags.length;
    final dynamic = mags.map((m) => (m - baseline).abs()).toList();
    final peakG = dynamic.reduce(max) / 9.80665;

    final ltaSlice = dynamic.sublist(0, dynamic.length - split);
    final staSlice = dynamic.sublist(dynamic.length - split);

    final lta = (ltaSlice.reduce((a, b) => a + b) / ltaSlice.length) + 1e-6;
    final sta = staSlice.reduce((a, b) => a + b) / staSlice.length;

    return (staLta: sta / lta, peakG: peakG);
  }
}
