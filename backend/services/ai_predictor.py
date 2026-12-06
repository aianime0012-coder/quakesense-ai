from __future__ import annotations

import math
from datetime import datetime, timezone
from typing import List

from models.schemas import AlertLevel, EarthquakeEvent, SeismicForecast


def _estimate_b_value(magnitudes: List[float], mc: float = 2.0) -> float:
    """
    Estimate Gutenberg-Richter b-value using Aki's maximum likelihood estimator:
    b = log10(e) / (mean(M) - (Mc - delta_M / 2))
    Lower b-values (< 0.8) often correlate with higher differential stress.
    """
    filtered = [m for m in magnitudes if m >= mc]
    if len(filtered) < 3:
        return 1.0  # Global tectonic average fallback
    mean_mag = sum(filtered) / len(filtered)
    denom = max(mean_mag - (mc - 0.05), 0.15)
    b_val = math.log10(math.e) / denom
    return round(max(0.4, min(2.0, b_val)), 2)


def _compute_energy_index(events: List[EarthquakeEvent], now: datetime) -> float:
    """
    Compute distance-attenuated, time-decayed seismic energy release index.
    Uses log10(E) ~ 4.8 + 1.5 * M with spatial and temporal decay.
    """
    if not events:
        return 0.0

    total = 0.0
    for ev in events:
        age_hours = max((now - ev.time_utc).total_seconds() / 3600.0, 0.25)
        time_weight = 1.0 / (1.0 + age_hours / 12.0)
        dist_weight = 1.0 / (1.0 + (ev.distance_km / 50.0) ** 1.5)
        # Normalized energy proxy
        mag_factor = 10.0 ** (0.75 * max(ev.magnitude - 2.0, 0.0))
        total += mag_factor * time_weight * dist_weight

    # Map smoothly into 0-100 scale
    score = 100.0 * (1.0 - math.exp(-total / 8.0))
    return round(min(100.0, max(0.0, score)), 1)


def _aftershock_probability_24h(
    events: List[EarthquakeEvent],
    now: datetime,
    energy_idx: float = 0.0,
    b_val: float = 1.0,
    active_crowd_triggers: int = 0,
) -> float:
    """
    Estimate 24-hour seismic / aftershock probability combining:
    1. Background + swarm rate from recent M1.5+ activity and seismic energy index.
    2. Gutenberg-Richter b-value stress anomaly (lower b-value => higher stress).
    3. Omori-Utsu mainshock-aftershock decay for M>=3.0 events.
    4. Live crowdsourced phone P-wave triggers.
    """
    # Baseline tectonic + swarm probability from recent local energy & event density
    base_prob = 0.015 + 0.0035 * energy_idx + min(0.12, len(events) * 0.004)
    if len(events) >= 3 and b_val < 1.0:
        base_prob += (1.0 - b_val) * 0.18

    omori_prob = 0.0
    for ev in events:
        if ev.magnitude < 3.0:
            continue
        age_hours = max((now - ev.time_utc).total_seconds() / 3600.0, 0.1)
        mag_boost = min(0.85, 0.09 * (1.75 ** (ev.magnitude - 3.0)))
        omori_decay = 1.0 / ((1.0 + age_hours / 8.0) ** 0.85)
        dist_factor = 1.0 / (1.0 + (ev.distance_km / 150.0) ** 2)
        omori_prob = max(omori_prob, mag_boost * omori_decay * dist_factor)

    crowd_prob = min(0.75, active_crowd_triggers * 0.22)
    combined = 1.0 - (1.0 - min(0.95, base_prob)) * (1.0 - min(0.95, omori_prob)) * (1.0 - crowd_prob)
    return round(min(0.97, max(0.015, combined)), 3)


def predict_seismic_risk(
    events: List[EarthquakeEvent],
    active_crowd_triggers: int = 0,
    now: datetime | None = None,
) -> SeismicForecast:
    """
    Combine recent seismic catalog features, Gutenberg-Richter b-value,
    aftershock decay, and crowdsourced phone sensor triggers into an
    actionable risk score (0-100) and alert level.
    """
    now = now or datetime.now(timezone.utc)
    magnitudes = [ev.magnitude for ev in events]
    max_mag = round(max(magnitudes), 1) if magnitudes else 0.0
    b_val = _estimate_b_value(magnitudes)
    energy_idx = _compute_energy_index(events, now)
    aftershock_prob = _aftershock_probability_24h(
        events,
        now,
        energy_idx=energy_idx,
        b_val=b_val,
        active_crowd_triggers=active_crowd_triggers,
    )

    # Low b-value penalty (higher stress regime)
    stress_bonus = max(0.0, (1.0 - b_val) * 20.0) if len(events) >= 3 else 0.0
    # Crowdsourced P-wave triggers from nearby phones
    crowd_boost = min(55.0, active_crowd_triggers * 18.0)

    raw_score = 0.55 * energy_idx + 30.0 * aftershock_prob + stress_bonus + crowd_boost
    risk_score = round(min(100.0, max(0.0, raw_score)), 1)

    if active_crowd_triggers >= 3 or risk_score >= 80.0:
        alert_level = AlertLevel.CRITICAL
        advisory = (
            "CRITICAL: Strong shaking or multiple nearby phone P-wave triggers detected. "
            "Take immediate protective action."
        )
        actions = [
            "DROP to your hands and knees immediately.",
            "COVER your head and neck under a sturdy table or against an interior wall.",
            "HOLD ON until shaking stops. Stay away from glass and heavy furniture.",
        ]
    elif risk_score >= 60.0:
        alert_level = AlertLevel.HIGH
        advisory = (
            "HIGH: Significant recent seismic activity or aftershock risk in your area. "
            "Keep emergency supplies ready."
        )
        actions = [
            "Secure heavy objects and check gas/water shutoff valves.",
            "Keep shoes, flashlight, and charged phone near your bed.",
            "Prepare to Drop, Cover, and Hold On if shaking begins.",
        ]
    elif risk_score >= 35.0:
        alert_level = AlertLevel.ELEVATED
        advisory = (
            "ELEVATED: Notable seismic cluster or moderate earthquake nearby within the past 7 days."
        )
        actions = [
            "Review your household evacuation and communication plan.",
            "Keep your phone's seismic sensor monitor active.",
        ]
    elif risk_score >= 15.0:
        alert_level = AlertLevel.MODERATE
        advisory = "MODERATE: Minor background seismic activity detected near your region."
        actions = [
            "Stay aware of local alerts and keep location services enabled.",
        ]
    else:
        alert_level = AlertLevel.LOW
        advisory = "LOW: Normal background seismicity in your area."
        actions = [
            "No immediate action needed. Background sensor monitoring is ready.",
        ]

    return SeismicForecast(
        risk_score=risk_score,
        alert_level=alert_level,
        aftershock_probability_24h=aftershock_prob,
        estimated_b_value=b_val,
        seismic_energy_index=energy_idx,
        recent_event_count=len(events),
        max_recent_magnitude=max_mag,
        advisory=advisory,
        safety_actions=actions,
    )
