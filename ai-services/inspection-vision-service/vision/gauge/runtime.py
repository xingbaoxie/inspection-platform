import json
import os
from pathlib import Path
from threading import Lock

import numpy as np
from pydantic import BaseModel, FiniteFloat

from .fixed_view import FixedView
from .reference import DialReference

HERE = Path(__file__).resolve().parent


class Calibration(BaseModel):
    min_value: FiniteFloat
    max_value: FiniteFloat
    start_angle_deg: FiniteFloat
    end_angle_deg: FiniteFloat
    unit: str
    front_ticks: list[tuple[FiniteFloat, FiniteFloat]] | None = None

    @property
    def sweep(self) -> float:
        return (self.end_angle_deg - self.start_angle_deg) % 360


class GaugeRuntime:
    def __init__(self):
        self.model = None
        self.device = "cpu"
        mode = os.getenv("GAUGE_NEEDLE_MODE", "radial")
        if mode not in {"pose", "radial", "fixed"}:
            raise ValueError("GAUGE_NEEDLE_MODE must be pose, radial, or fixed")
        default_config = "front.json" if mode == "radial" else "calibration.json"
        config = Path(os.getenv("GAUGE_CALIBRATION", HERE / default_config))
        calibration = Calibration(**json.loads(config.read_text(encoding="utf-8-sig")))
        if calibration.max_value <= calibration.min_value or calibration.sweep == 0:
            raise ValueError("Calibration needs an increasing range and a nonzero sweep")
        if not calibration.unit.strip():
            raise ValueError("Calibration unit is required")
        if calibration.front_ticks is not None:
            ticks = np.asarray(calibration.front_ticks)
            if (mode != "radial" or len(ticks) < 2 or not (np.diff(ticks, axis=0) > 0).all()
                    or not np.allclose(ticks[[0,-1]], [[calibration.start_angle_deg, calibration.min_value],
                        [calibration.start_angle_deg + calibration.sweep, calibration.max_value]])):
                raise ValueError("Front ticks require radial mode and increasing unwrapped angles and values matching endpoints")
        self.calibration = calibration
        self.needle_mode = mode
        reference = os.getenv("GAUGE_DIAL_REFERENCE")
        self.reference = DialReference(reference) if reference and calibration.front_ticks else None
        if mode == "fixed":
            path = Path(os.getenv("GAUGE_FIXED_VIEW", str(HERE / "fixed_view.json")))
            self.fixed_view = FixedView(path)
        else:
            from ultralytics import YOLO

            path = Path(os.getenv("GAUGE_WEIGHTS", str(HERE / "best.pt")))
            if not path.is_file():
                raise RuntimeError(f"Trained gauge pose weights missing: {path}")
            model = YOLO(str(path))
            if model.task != "pose":
                raise ValueError("GAUGE_WEIGHTS must point to a gauge pose model")
            device = os.getenv("GAUGE_DEVICE", "cuda:0")
            model.to(device)
            # Initialize the CUDA kernels and predictor before accepting the first photo.
            if device.startswith("cuda"):
                model.predict(np.zeros((640, 640, 3), dtype=np.uint8), device=device,
                              imgsz=640, conf=0.4, verbose=False)
            self.device = device
            self.model = model
            self.inference_lock = Lock()
