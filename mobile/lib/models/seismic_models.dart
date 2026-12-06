class EarthquakeEvent {
  final String eventId;
  final double magnitude;
  final String place;
  final DateTime timeUtc;
  final double latitude;
  final double longitude;
  final double depthKm;
  final double distanceKm;
  final double estimatedPWaveSec;
  final double estimatedSWaveSec;

  EarthquakeEvent({
    required this.eventId,
    required this.magnitude,
    required this.place,
    required this.timeUtc,
    required this.latitude,
    required this.longitude,
    required this.depthKm,
    required this.distanceKm,
    required this.estimatedPWaveSec,
    required this.estimatedSWaveSec,
  });

  factory EarthquakeEvent.fromJson(Map<String, dynamic> json) {
    return EarthquakeEvent(
      eventId: json['event_id'] as String,
      magnitude: (json['magnitude'] as num).toDouble(),
      place: json['place'] as String,
      timeUtc: DateTime.parse(json['time_utc'] as String),
      latitude: (json['latitude'] as num).toDouble(),
      longitude: (json['longitude'] as num).toDouble(),
      depthKm: (json['depth_km'] as num).toDouble(),
      distanceKm: (json['distance_km'] as num).toDouble(),
      estimatedPWaveSec: (json['estimated_p_wave_sec'] as num).toDouble(),
      estimatedSWaveSec: (json['estimated_s_wave_sec'] as num).toDouble(),
    );
  }
}

class SeismicForecast {
  final double riskScore;
  final String alertLevel;
  final double aftershockProbability24h;
  final double estimatedBValue;
  final double seismicEnergyIndex;
  final int recentEventCount;
  final double maxRecentMagnitude;
  final String advisory;
  final List<String> safetyActions;

  SeismicForecast({
    required this.riskScore,
    required this.alertLevel,
    required this.aftershockProbability24h,
    required this.estimatedBValue,
    required this.seismicEnergyIndex,
    required this.recentEventCount,
    required this.maxRecentMagnitude,
    required this.advisory,
    required this.safetyActions,
  });

  factory SeismicForecast.fromJson(Map<String, dynamic> json) {
    return SeismicForecast(
      riskScore: (json['risk_score'] as num).toDouble(),
      alertLevel: json['alert_level'] as String,
      aftershockProbability24h:
          (json['aftershock_probability_24h'] as num).toDouble(),
      estimatedBValue: (json['estimated_b_value'] as num).toDouble(),
      seismicEnergyIndex: (json['seismic_energy_index'] as num).toDouble(),
      recentEventCount: json['recent_event_count'] as int,
      maxRecentMagnitude: (json['max_recent_magnitude'] as num).toDouble(),
      advisory: json['advisory'] as String,
      safetyActions: List<String>.from(json['safety_actions'] as List),
    );
  }
}

class AlertDashboard {
  final double latitude;
  final double longitude;
  final double radiusKm;
  final DateTime generatedAtUtc;
  final SeismicForecast forecast;
  final List<EarthquakeEvent> recentEarthquakes;
  final int activeCrowdTriggers;
  final String dataSource;

  AlertDashboard({
    required this.latitude,
    required this.longitude,
    required this.radiusKm,
    required this.generatedAtUtc,
    required this.forecast,
    required this.recentEarthquakes,
    required this.activeCrowdTriggers,
    required this.dataSource,
  });

  factory AlertDashboard.fromJson(Map<String, dynamic> json) {
    final loc = json['location'] as Map<String, dynamic>;
    return AlertDashboard(
      latitude: (loc['latitude'] as num).toDouble(),
      longitude: (loc['longitude'] as num).toDouble(),
      radiusKm: (loc['radius_km'] as num).toDouble(),
      generatedAtUtc: DateTime.parse(json['generated_at_utc'] as String),
      forecast:
          SeismicForecast.fromJson(json['forecast'] as Map<String, dynamic>),
      recentEarthquakes: (json['recent_earthquakes'] as List)
          .map((e) => EarthquakeEvent.fromJson(e as Map<String, dynamic>))
          .toList(),
      activeCrowdTriggers: json['active_crowd_triggers'] as int,
      dataSource: json['data_source'] as String,
    );
  }
}

class SensorReportResult {
  final bool pWaveDetected;
  final double staLtaRatio;
  final double peakAccelerationG;
  final int nearbyTriggerCount;
  final bool crowdAlertTriggered;
  final String message;

  SensorReportResult({
    required this.pWaveDetected,
    required this.staLtaRatio,
    required this.peakAccelerationG,
    required this.nearbyTriggerCount,
    required this.crowdAlertTriggered,
    required this.message,
  });

  factory SensorReportResult.fromJson(Map<String, dynamic> json) {
    return SensorReportResult(
      pWaveDetected: json['p_wave_detected'] as bool,
      staLtaRatio: (json['sta_lta_ratio'] as num).toDouble(),
      peakAccelerationG: (json['peak_acceleration_g'] as num).toDouble(),
      nearbyTriggerCount: json['nearby_trigger_count'] as int,
      crowdAlertTriggered: json['crowd_alert_triggered'] as bool,
      message: json['message'] as String,
    );
  }
}
