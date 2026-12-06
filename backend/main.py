from __future__ import annotations

from datetime import datetime, timezone
import json
from pathlib import Path

from fastapi import FastAPI, HTTPException, Query
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse
import httpx

from models.schemas import (
    AlertDashboardResponse,
    ApiModelSettings,
    LocationInput,
    ModelInfo,
    SensorReportRequest,
    SensorReportResponse,
)
from services.ai_predictor import predict_seismic_risk
from services.sensor_detector import count_nearby_triggers, process_sensor_report
from services.usgs_client import fetch_global_recent_earthquakes, fetch_recent_earthquakes

app = FastAPI(
    title="QuakeSense AI Backend",
    description=(
        "Location-aware earthquake early warning and AI seismic hazard forecasting "
        "combining USGS seismic catalogs and crowdsourced phone accelerometer P-wave detection."
    ),
    version="1.0.0",
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


_MODELS_DIR = Path(__file__).parent / "models_store"
_MODELS_DIR.mkdir(exist_ok=True)

_SETTINGS = ApiModelSettings()

_MODEL_CATALOG = [
    {
        "model_id": "gutenberg-omori-v1",
        "name": "Gutenberg-Richter + Omori-Utsu (Built-in)",
        "description": "Fast statistical b-value and aftershock decay model.",
        "size_kb": 18,
        "downloaded": True,
    },
    {
        "model_id": "pwave-stalta-cnn-lite",
        "name": "P-Wave STA/LTA + Neural Classifier Lite",
        "description": "Enhanced P-wave onset & false-positive motion filter.",
        "size_kb": 420,
        "downloaded": (_MODELS_DIR / "pwave-stalta-cnn-lite.json").exists(),
    },
    {
        "model_id": "regional-aftershock-gbm-v2",
        "name": "Regional Aftershock Hazard GBM v2",
        "description": "High-resolution 24h aftershock & energy release forecaster.",
        "size_kb": 860,
        "downloaded": (_MODELS_DIR / "regional-aftershock-gbm-v2.json").exists(),
    },
    {
        "model_id": "gemma-2-2b-it-gguf",
        "name": "Google Gemma 2 2B Instruct (Free Open-Weight LM)",
        "description": "Lightweight local LM for plain-language seismic advisories (~1.6 GB GGUF / Ollama: ollama pull gemma2:2b).",
        "size_kb": 1638400,
        "downloaded": (_MODELS_DIR / "gemma-2-2b-it-gguf.json").exists(),
    },
    {
        "model_id": "llama-3.2-1b-instruct-gguf",
        "name": "Meta Llama 3.2 1B Instruct (Free Open-Weight LM)",
        "description": "Ultra-fast mobile-friendly LM for alert explanations (~0.8 GB GGUF / Ollama: ollama pull llama3.2:1b).",
        "size_kb": 819200,
        "downloaded": (_MODELS_DIR / "llama-3.2-1b-instruct-gguf.json").exists(),
    },
    {
        "model_id": "qwen2.5-1.5b-instruct-gguf",
        "name": "Qwen 2.5 1.5B Instruct (Free Open-Weight LM)",
        "description": "Multilingual free LM for localized safety guidance (~1.0 GB GGUF / Ollama: ollama pull qwen2.5:1.5b).",
        "size_kb": 1024000,
        "downloaded": (_MODELS_DIR / "qwen2.5-1.5b-instruct-gguf.json").exists(),
    },
    {
        "model_id": "phi-3.5-mini-instruct-gguf",
        "name": "Microsoft Phi-3.5 Mini 3.8B (Free Open-Weight LM)",
        "description": "Strong reasoning LM for seismic report summaries (~2.2 GB GGUF / Ollama: ollama pull phi3.5).",
        "size_kb": 2252800,
        "downloaded": (_MODELS_DIR / "phi-3.5-mini-instruct-gguf.json").exists(),
    },
]


@app.get("/", include_in_schema=False)
async def web_dashboard() -> FileResponse:
    return FileResponse(Path(__file__).parent / "static" / "index.html")


@app.get("/health")
async def health() -> dict[str, str]:
    return {"status": "ok", "service": "quakesense-ai"}


@app.get("/api/v1/location/geocode")
async def geocode_location(q: str = Query(..., min_length=2, max_length=120)) -> dict[str, object]:
    """Resolve a city or place name to latitude/longitude via OpenStreetMap Nominatim."""
    url = "https://nominatim.openstreetmap.org/search"
    params = {"q": q, "format": "json", "limit": 1}
    headers = {"User-Agent": "QuakeSenseAI/1.0"}
    try:
        async with httpx.AsyncClient(timeout=6.0) as client:
            resp = await client.get(url, params=params, headers=headers)
            resp.raise_for_status()
            results = resp.json()
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Geocoding failed: {exc}") from exc

    if not results:
        raise HTTPException(status_code=404, detail="Location not found")

    top = results[0]
    return {
        "name": top.get("display_name", q),
        "latitude": float(top["lat"]),
        "longitude": float(top["lon"]),
    }


@app.get("/api/v1/location/ip")
async def ip_location() -> dict[str, object]:
    """Fallback approximate location from public IP when browser GPS is unavailable."""
    try:
        async with httpx.AsyncClient(timeout=5.0) as client:
            resp = await client.get("http://ip-api.com/json/?fields=status,city,countryCode,lat,lon")
            resp.raise_for_status()
            data = resp.json()
            if data.get("status") == "success":
                return {
                    "name": f"{data.get('city', 'Unknown')}, {data.get('countryCode', '')}".strip(", "),
                    "latitude": float(data["lat"]),
                    "longitude": float(data["lon"]),
                }
    except Exception:
        pass
    raise HTTPException(status_code=502, detail="IP geolocation unavailable")


@app.get("/api/v1/config/settings", response_model=ApiModelSettings)
async def get_settings() -> ApiModelSettings:
    return _SETTINGS


@app.post("/api/v1/config/settings", response_model=ApiModelSettings)
async def update_settings(payload: ApiModelSettings) -> ApiModelSettings:
    global _SETTINGS
    _SETTINGS = payload
    return _SETTINGS


@app.get("/api/v1/models", response_model=list[ModelInfo])
async def list_models() -> list[ModelInfo]:
    items: list[ModelInfo] = []
    for m in _MODEL_CATALOG:
        downloaded = bool(m["downloaded"]) or (_MODELS_DIR / f"{m['model_id']}.json").exists()
        items.append(
            ModelInfo(
                model_id=str(m["model_id"]),
                name=str(m["name"]),
                description=str(m["description"]),
                size_kb=int(m["size_kb"]),
                downloaded=downloaded,
                active=(m["model_id"] == _SETTINGS.active_model_id),
            )
        )
    return items


@app.post("/api/v1/models/{model_id}/download")
async def download_model(model_id: str) -> dict[str, object]:
    entry = next((m for m in _MODEL_CATALOG if m["model_id"] == model_id), None)
    if entry is None:
        raise HTTPException(status_code=404, detail="Unknown model_id")

    target = _MODELS_DIR / f"{model_id}.json"
    artifact = {
        "model_id": model_id,
        "name": entry["name"],
        "downloaded_at_utc": datetime.now(timezone.utc).isoformat(),
        "weights": {
            "energy_weight": 0.55 if model_id == "gutenberg-omori-v1" else 0.60,
            "aftershock_weight": 30.0 if model_id == "gutenberg-omori-v1" else 34.0,
            "sta_lta_threshold": 3.5 if model_id != "pwave-stalta-cnn-lite" else 3.2,
        },
    }
    target.write_text(json.dumps(artifact, indent=2), encoding="utf-8")
    entry["downloaded"] = True
    _SETTINGS.active_model_id = model_id
    return {"status": "downloaded", "model_id": model_id, "active": True, "path": str(target)}


@app.get("/api/v1/alerts/dashboard", response_model=AlertDashboardResponse)
async def get_alert_dashboard(
    latitude: float = Query(..., ge=-90.0, le=90.0),
    longitude: float = Query(..., ge=-180.0, le=180.0),
    radius_km: float = Query(default=300.0, ge=10.0, le=2000.0),
) -> AlertDashboardResponse:
    events, source = await fetch_recent_earthquakes(
        latitude=latitude,
        longitude=longitude,
        radius_km=radius_km,
        days=7,
        min_magnitude=1.5,
        provider=_SETTINGS.seismic_provider,
        custom_url=_SETTINGS.custom_api_url,
        api_key=_SETTINGS.custom_api_key,
    )
    active_triggers = count_nearby_triggers(latitude, longitude)
    forecast = predict_seismic_risk(events, active_crowd_triggers=active_triggers)

    return AlertDashboardResponse(
        location=LocationInput(
            latitude=latitude,
            longitude=longitude,
            radius_km=radius_km,
        ),
        generated_at_utc=datetime.now(timezone.utc),
        forecast=forecast,
        recent_earthquakes=events,
        active_crowd_triggers=active_triggers,
        data_source=source,
    )


@app.get("/api/v1/earthquakes/global")
async def get_global_earthquakes(
    min_magnitude: float = Query(default=4.0, ge=2.5, le=8.0),
) -> dict[str, object]:
    events = await fetch_global_recent_earthquakes(days=7, min_magnitude=min_magnitude, limit=120)
    return {"count": len(events), "events": events}


@app.post("/api/v1/sensors/report", response_model=SensorReportResponse)
async def report_sensor_window(payload: SensorReportRequest) -> SensorReportResponse:
    return process_sensor_report(
        device_id=payload.device_id,
        latitude=payload.latitude,
        longitude=payload.longitude,
        samples=payload.samples,
    )
