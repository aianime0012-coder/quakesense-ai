from __future__ import annotations

import math
from datetime import datetime, timedelta, timezone
from typing import Dict, List

import numpy as np

from models.schemas import AccelerometerSample, SensorReportResponse
from services.usgs_client import haversine_km

# In-memory store of recent phone P-wave triggers: device_id -> (lat, lon, timestamp)
_RECENT_TRIGGERS: Dict[str, tuple[float, float, datetime]] = {}
_TRIGGER_TTL_SECONDS = 90
_CROWD_RADIUS_KM = 50.0
_CROWD_THRESHOLD = 3


def analyze_accelerometer_window(
    samples: List[AccelerometerSample],
) -> tuple[bool, float, float]:
    """
    Run STA/LTA (Short-Term Average / Long-Term Average) on high-pass filtered
    3-axis accelerometer magnitude to detect sudden P-wave onset.
    """
    if not samples:
        return False, 0.0, 0.0

    ordered = sorted(samples, key=lambda s: s.timestamp_ms)
    mags = np.array(
        [math.sqrt(s.x**2 + s.y**2 + s.z**2) for s in ordered],
        dtype=np.float64,
    )
    if len(mags) < 4:
        return False, 0.0, 0.0

    # Exclude the STA window from LTA baseline & denominator so 5-9 sample windows
    # can still reach the >= 3.5 trigger threshold.
    split = min(25, max(3, len(mags) // 4)) if len(mags) >= 10 else min(3, len(mags) // 2)
    baseline = float(np.median(mags[:-split]))
    dynamic = np.abs(mags - baseline)
    sta = float(np.mean(dynamic[-split:]))
    lta = float(np.mean(dynamic[:-split]) + 1e-6)
    peak_g = float(np.max(dynamic) / 9.80665)

    sta_lta_ratio = round(sta / lta, 2)
    # Trigger if sudden impulse (>3.5x background) AND > 0.015g dynamic acceleration
    detected = sta_lta_ratio >= 3.5 and peak_g >= 0.015
    return detected, sta_lta_ratio, round(peak_g, 4)


def _prune_expired(now: datetime) -> None:
    cutoff = now - timedelta(seconds=_TRIGGER_TTL_SECONDS)
    expired = [k for k, (_, _, ts) in _RECENT_TRIGGERS.items() if ts < cutoff]
    for k in expired:
        _RECENT_TRIGGERS.pop(k, None)


def count_nearby_triggers(latitude: float, longitude: float, now: datetime | None = None) -> int:
    now = now or datetime.now(timezone.utc)
    _prune_expired(now)
    count = 0
    for lat, lon, _ in _RECENT_TRIGGERS.values():
        if haversine_km(latitude, longitude, lat, lon) <= _CROWD_RADIUS_KM:
            count += 1
    return count


def process_sensor_report(
    device_id: str,
    latitude: float,
    longitude: float,
    samples: List[AccelerometerSample],
) -> SensorReportResponse:
    now = datetime.now(timezone.utc)
    detected, sta_lta, peak_g = analyze_accelerometer_window(samples)

    if detected:
        _RECENT_TRIGGERS[device_id] = (latitude, longitude, now)

    nearby = count_nearby_triggers(latitude, longitude, now)
    crowd_alert = nearby >= _CROWD_THRESHOLD

    if crowd_alert:
        msg = "Multiple nearby devices detected seismic P-wave motion! Immediate alert issued."
    elif detected:
        msg = "Local P-wave anomaly detected; cross-checking with nearby devices."
    else:
        msg = "Normal motion profile."

    return SensorReportResponse(
        p_wave_detected=detected,
        sta_lta_ratio=sta_lta,
        peak_acceleration_g=peak_g,
        nearby_trigger_count=nearby,
        crowd_alert_triggered=crowd_alert,
        message=msg,
    )


def clear_triggers_for_test() -> None:
    _RECENT_TRIGGERS.clear()
