import 'dart:convert';
import 'package:http/http.dart' as http;
import '../models/seismic_models.dart';

class ApiService {
  /// Default uses Android emulator loopback; override via --dart-define=API_BASE_URL=...
  static const String baseUrl = String.fromEnvironment(
    'API_BASE_URL',
    defaultValue: 'http://10.0.2.2:8000',
  );

  Future<AlertDashboard> fetchDashboard({
    required double latitude,
    required double longitude,
    double radiusKm = 300,
  }) async {
    final uri = Uri.parse(
      '$baseUrl/api/v1/alerts/dashboard?latitude=$latitude&longitude=$longitude&radius_km=$radiusKm',
    );
    final resp = await http.get(uri).timeout(const Duration(seconds: 10));
    if (resp.statusCode != 200) {
      throw Exception('Failed to load seismic dashboard (${resp.statusCode})');
    }
    return AlertDashboard.fromJson(
      jsonDecode(resp.body) as Map<String, dynamic>,
    );
  }

  Future<SensorReportResult> sendSensorWindow({
    required String deviceId,
    required double latitude,
    required double longitude,
    required List<Map<String, dynamic>> samples,
  }) async {
    final uri = Uri.parse('$baseUrl/api/v1/sensors/report');
    final resp = await http
        .post(
          uri,
          headers: {'Content-Type': 'application/json'},
          body: jsonEncode({
            'device_id': deviceId,
            'latitude': latitude,
            'longitude': longitude,
            'samples': samples,
          }),
        )
        .timeout(const Duration(seconds: 8));

    if (resp.statusCode != 200) {
      throw Exception('Failed to report sensor window (${resp.statusCode})');
    }
    return SensorReportResult.fromJson(
      jsonDecode(resp.body) as Map<String, dynamic>,
    );
  }

  Future<({String name, double latitude, double longitude})> geocodeLocation(
    String query,
  ) async {
    final uri = Uri.parse(
      '$baseUrl/api/v1/location/geocode?q=${Uri.encodeQueryComponent(query)}',
    );
    final resp = await http.get(uri).timeout(const Duration(seconds: 8));
    if (resp.statusCode != 200) {
      throw Exception('Location not found (${resp.statusCode})');
    }
    final data = jsonDecode(resp.body) as Map<String, dynamic>;
    return (
      name: data['name'] as String,
      latitude: (data['latitude'] as num).toDouble(),
      longitude: (data['longitude'] as num).toDouble(),
    );
  }
}
