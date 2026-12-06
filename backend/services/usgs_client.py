from __future__ import annotations

import math
from datetime import datetime, timedelta, timezone
from typing import List, Tuple

import httpx

from models.schemas import EarthquakeEvent

USGS_QUERY_URL = "https://earthquake.usgs.gov/fdsnws/event/1/query"
EMSC_QUERY_URL = "https://www.seismicportal.eu/fdsnws/event/1/query"


def haversine_km(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    """Calculate great-circle distance between two WGS84 coordinates in km."""
    r = 6371.0
    phi1 = math.radians(lat1)
    phi2 = math.radians(lat2)
    dphi = math.radians(lat2 - lat1)
    dlambda = math.radians(lon2 - lon1)

    a = (
        math.sin(dphi / 2.0) ** 2
        + math.cos(phi1) * math.cos(phi2) * math.sin(dlambda / 2.0) ** 2
    )
    a = min(1.0, max(0.0, a))
    return 2.0 * r * math.atan2(math.sqrt(a), math.sqrt(1.0 - a))


def estimate_wave_arrival_seconds(distance_km: float, depth_km: float) -> Tuple[float, float]:
    """Estimate P-wave (~6.0 km/s) and S-wave (~3.5 km/s) travel times."""
    hypocentral_km = math.sqrt(distance_km**2 + max(depth_km, 1.0) ** 2)
    p_sec = round(hypocentral_km / 6.0, 1)
    s_sec = round(hypocentral_km / 3.5, 1)
    return p_sec, s_sec


async def fetch_recent_earthquakes(
    latitude: float,
    longitude: float,
    radius_km: float = 300.0,
    days: int = 7,
    min_magnitude: float = 1.5,
    provider: str = "USGS",
    custom_url: str | None = None,
    api_key: str | None = None,
) -> Tuple[List[EarthquakeEvent], str]:
    """Fetch recent earthquakes near the user from USGS, EMSC, or a custom FDSNWS API."""
    end_time = datetime.now(timezone.utc)
    start_time = end_time - timedelta(days=days)

    query_url = USGS_QUERY_URL
    source_label = "USGS_LIVE"
    if provider == "EMSC":
        query_url = EMSC_QUERY_URL
        source_label = "EMSC_LIVE"
    elif provider == "CUSTOM" and custom_url:
        query_url = custom_url
        source_label = "CUSTOM_API"

    params = {
        "format": "geojson",
        "starttime": start_time.strftime("%Y-%m-%dT%H:%M:%S"),
        "endtime": end_time.strftime("%Y-%m-%dT%H:%M:%S"),
        "latitude": latitude,
        "longitude": longitude,
        "maxradiuskm": radius_km,
        "minmagnitude": min_magnitude,
        "orderby": "time",
        "limit": 50,
    }
    headers = {"Authorization": f"Bearer {api_key}"} if (provider == "CUSTOM" and api_key) else {}

    try:
        async with httpx.AsyncClient(timeout=8.0) as client:
            resp = await client.get(query_url, params=params, headers=headers)
            resp.raise_for_status()
            payload = resp.json()
    except Exception:
        return [], f"{source_label}_UNAVAILABLE_FALLBACK"

    events: List[EarthquakeEvent] = []
    for feat in payload.get("features", []):
        props = feat.get("properties") or {}
        geom = feat.get("geometry") or {}
        coords = geom.get("coordinates") or [0.0, 0.0, 10.0]

        mag = props.get("mag")
        time_ms = props.get("time")
        if mag is None or time_ms is None or len(coords) < 2:
            continue

        ev_lon = float(coords[0])
        ev_lat = float(coords[1])
        ev_depth = float(coords[2]) if len(coords) > 2 and coords[2] is not None else 10.0
        dist_km = round(haversine_km(latitude, longitude, ev_lat, ev_lon), 1)
        p_sec, s_sec = estimate_wave_arrival_seconds(dist_km, ev_depth)

        events.append(
            EarthquakeEvent(
                event_id=str(feat.get("id", "")),
                magnitude=float(mag),
                place=str(props.get("place") or "Unknown region"),
                time_utc=datetime.fromtimestamp(time_ms / 1000.0, tz=timezone.utc),
                latitude=ev_lat,
                longitude=ev_lon,
                depth_km=round(ev_depth, 1),
                distance_km=dist_km,
                estimated_p_wave_sec=p_sec,
                estimated_s_wave_sec=s_sec,
            )
        )

    return events, source_label


async def fetch_global_recent_earthquakes(
    days: int = 7,
    min_magnitude: float = 4.0,
    limit: int = 120,
) -> List[EarthquakeEvent]:
    """Fetch recent significant earthquakes worldwide for zoomed-out map display."""
    end_time = datetime.now(timezone.utc)
    start_time = end_time - timedelta(days=days)
    params = {
        "format": "geojson",
        "starttime": start_time.strftime("%Y-%m-%dT%H:%M:%S"),
        "endtime": end_time.strftime("%Y-%m-%dT%H:%M:%S"),
        "minmagnitude": min_magnitude,
        "orderby": "time",
        "limit": limit,
    }
    try:
        async with httpx.AsyncClient(timeout=8.0) as client:
            resp = await client.get(USGS_QUERY_URL, params=params)
            resp.raise_for_status()
            payload = resp.json()
    except Exception:
        return []

    events: List[EarthquakeEvent] = []
    for feat in payload.get("features", []):
        props = feat.get("properties") or {}
        geom = feat.get("geometry") or {}
        coords = geom.get("coordinates") or [0.0, 0.0, 10.0]
        mag = props.get("mag")
        time_ms = props.get("time")
        if mag is None or time_ms is None or len(coords) < 2:
            continue
        ev_lon = float(coords[0])
        ev_lat = float(coords[1])
        ev_depth = float(coords[2]) if len(coords) > 2 and coords[2] is not None else 10.0
        events.append(
            EarthquakeEvent(
                event_id=str(feat.get("id", "")),
                magnitude=float(mag),
                place=str(props.get("place") or "Unknown region"),
                time_utc=datetime.fromtimestamp(time_ms / 1000.0, tz=timezone.utc),
                latitude=ev_lat,
                longitude=ev_lon,
                depth_km=round(ev_depth, 1),
                distance_km=0.0,
                estimated_p_wave_sec=0.0,
                estimated_s_wave_sec=0.0,
            )
        )
    return events
