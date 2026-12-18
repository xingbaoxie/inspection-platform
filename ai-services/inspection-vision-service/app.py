from contextlib import asynccontextmanager

import cv2
from fastapi import FastAPI, HTTPException, Request

from vision.floor.router import router as floor_router
from vision.gauge.router import router as gauge_router
from vision.gauge.runtime import GaugeRuntime
from vision.lamp.router import router as lamp_router
from vision.level.router import router as level_router


@asynccontextmanager
async def lifespan(app: FastAPI):
    cv2.setNumThreads(1)
    app.state.gauge = GaugeRuntime()
    yield


app = FastAPI(title="Inspection Vision API", lifespan=lifespan)
app.include_router(gauge_router)
app.include_router(lamp_router)
app.include_router(level_router)
app.include_router(floor_router)


@app.get("/health")
def health(request: Request):
    gauge = request.app.state.gauge
    device = str(gauge.model.device) if gauge.model is not None else "cpu"
    if device != gauge.device:
        raise HTTPException(503, "Gauge model is on an unexpected device")
    return {"gauge_device": device, "needle_mode": gauge.needle_mode}
