from __future__ import annotations

from datetime import datetime
from enum import Enum
from typing import List, Optional

from pydantic import BaseModel, Field


class AlertLevel(str, Enum):
    LOW = "LOW"
    MODERATE = "MODERATE"
    ELEVATED = "ELEVATED"
    HIGH = "HIGH"
    CRITICAL = "CRITICAL"


class LocationInput(BaseModel):
    latitude: float = Field(..., ge=-90.0, le=90.0)
    longitude: float = Field(..., ge=-180.0, le=180.0)
    radius_km: float = Field(default=300.0, ge=10.0, le=2000.0)


class AccelerometerSample(BaseModel):
    timestamp_ms: int
    x: float
    y: float
    z: float


class SensorReportRequest(BaseModel):
    device_id: str = Field(..., min_length=1, max_length=128)
    latitude: float = Field(..., ge=-90.0, le=90.0)
    longitude: float = Field(..., ge=-180.0, le=180.0)
    samples: List[AccelerometerSample] = Field(..., min_length=5, max_length=500)


class SensorReportResponse(BaseModel):
    p_wave_detected: bool
    sta_lta_ratio: float
    peak_acceleration_g: float
    nearby_trigger_count: int
    crowd_alert_triggered: bool
    message: str


class EarthquakeEvent(BaseModel):
    event_id: str
    magnitude: float
    place: str
    time_utc: datetime
    latitude: float
    longitude: float
    depth_km: float
    distance_km: float
    estimated_p_wave_sec: float
    estimated_s_wave_sec: float


class SeismicForecast(BaseModel):
    risk_score: float = Field(..., ge=0.0, le=100.0)
    alert_level: AlertLevel
    aftershock_probability_24h: float = Field(..., ge=0.0, le=1.0)
    estimated_b_value: float
    seismic_energy_index: float
    recent_event_count: int
    max_recent_magnitude: float
    advisory: str
    safety_actions: List[str]


class AlertDashboardResponse(BaseModel):
    location: LocationInput
    generated_at_utc: datetime
    forecast: SeismicForecast
    recent_earthquakes: List[EarthquakeEvent]
    active_crowd_triggers: int
    data_source: str


class ApiModelSettings(BaseModel):
    seismic_provider: str = Field(default="USGS", pattern="^(USGS|EMSC|CUSTOM)$")
    custom_api_url: Optional[str] = None
    custom_api_key: Optional[str] = None
    active_model_id: str = Field(default="gutenberg-omori-v1")


class ModelInfo(BaseModel):
    model_id: str
    name: str
    description: str
    size_kb: int
    downloaded: bool
    active: bool
