from __future__ import annotations

from datetime import datetime, timedelta, timezone

from fastapi.testclient import TestClient

from main import app
from models.schemas import AccelerometerSample, AlertLevel, EarthquakeEvent
from services.ai_predictor import predict_seismic_risk
from services.sensor_detector import clear_triggers_for_test, process_sensor_report

client = TestClient(app)


def test_health_endpoint() -> None:
    resp = client.get("/health")
    assert resp.status_code == 200
    assert resp.json()["status"] == "ok"


def test_ai_predictor_low_risk_on_empty_catalog() -> None:
    forecast = predict_seismic_risk([], active_crowd_triggers=0)
    assert forecast.alert_level == AlertLevel.LOW
    assert forecast.risk_score < 15.0


def test_ai_predictor_high_risk_on_strong_recent_quake() -> None:
    now = datetime.now(timezone.utc)
    events = [
        EarthquakeEvent(
            event_id="eq1",
            magnitude=5.8,
            place="12 km SW of Test City",
            time_utc=now - timedelta(hours=1),
            latitude=37.77,
            longitude=-122.41,
            depth_km=10.0,
            distance_km=15.0,
            estimated_p_wave_sec=3.0,
            estimated_s_wave_sec=5.2,
        ),
        EarthquakeEvent(
            event_id="eq2",
            magnitude=4.2,
            place="14 km SW of Test City",
            time_utc=now - timedelta(minutes=30),
            latitude=37.78,
            longitude=-122.40,
            depth_km=8.0,
            distance_km=14.0,
            estimated_p_wave_sec=2.7,
            estimated_s_wave_sec=4.6,
        ),
    ]
    forecast = predict_seismic_risk(events, active_crowd_triggers=0, now=now)
    assert forecast.risk_score >= 60.0
    assert forecast.alert_level in {AlertLevel.HIGH, AlertLevel.CRITICAL}
    assert forecast.aftershock_probability_24h > 0.25


def test_sensor_p_wave_detection_and_crowd_consensus() -> None:
    clear_triggers_for_test()
    # Quiet baseline followed by sudden P-wave impulse
    samples = [
        AccelerometerSample(timestamp_ms=i * 20, x=0.01, y=0.01, z=9.81)
        for i in range(15)
    ] + [
        AccelerometerSample(timestamp_ms=(15 + i) * 20, x=1.4, y=-1.1, z=10.6)
        for i in range(6)
    ]

    for idx in range(1, 4):
        result = process_sensor_report(
            device_id=f"phone-{idx}",
            latitude=37.7749,
            longitude=-122.4194,
            samples=samples,
        )
        assert result.p_wave_detected is True
        assert result.sta_lta_ratio >= 3.5

    assert result.nearby_trigger_count == 3
    assert result.crowd_alert_triggered is True
