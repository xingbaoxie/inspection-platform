import base64
import json
import math
import os
from contextlib import asynccontextmanager
from pathlib import Path
from threading import Lock
from typing import Annotated

import cv2
import numpy as np
from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from pydantic import BaseModel, FiniteFloat
from fixed_view import FixedView
from reference import DialReference
from needle import REFERENCE_RIM, locate_dark_needle


HERE = Path(__file__).resolve().parent
MAX_UPLOAD_BYTES = 10 * 1024 * 1024
MIN_KEYPOINT_CONFIDENCE = 0.5
# Order: center, tip, 12 o'clock, 3 o'clock, 6 o'clock, 9 o'clock.
FACE_KEYPOINTS = [0, 2, 3, 4, 5]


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


@asynccontextmanager
async def lifespan(app: FastAPI):
    mode = os.getenv("GAUGE_NEEDLE_MODE", "pose")
    if mode not in {"pose", "radial", "fixed"}:
        raise ValueError("GAUGE_NEEDLE_MODE must be pose, radial, or fixed")
    config = Path(os.getenv("GAUGE_CALIBRATION", str(HERE / "calibration.json")))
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
    app.state.calibration = calibration
    app.state.needle_mode = mode
    reference = os.getenv("GAUGE_DIAL_REFERENCE")
    app.state.reference = DialReference(reference) if reference and calibration.front_ticks else None
    if mode == "fixed":
        path = Path(os.getenv("GAUGE_FIXED_VIEW", str(HERE / "fixed_view.json")))
        app.state.fixed_view = FixedView(path)
    else:
        from ultralytics import YOLO

        path = Path(os.getenv("GAUGE_WEIGHTS", str(HERE / "best.pt")))
        if not path.is_file():
            raise RuntimeError(f"Trained gauge pose weights missing: {path}")
        model = YOLO(str(path))
        if model.task != "pose":
            raise ValueError("GAUGE_WEIGHTS must point to a gauge pose model")
        app.state.model = model
        app.state.inference_lock = Lock()
    yield


app = FastAPI(title="Analog Gauge Reader", lifespan=lifespan)
from training_dashboard import router as training_router
app.include_router(training_router)


def read_pointer(points: np.ndarray, calibration: Calibration, aligned=False) -> tuple[float, float]:
    rim = points[2:]
    contour = rim.reshape(-1, 1, 2)
    if not cv2.isContourConvex(contour) or cv2.contourArea(contour, oriented=True) <= 0:
        raise ValueError("Rim keypoints do not form a clockwise convex quadrilateral")
    if cv2.pointPolygonTest(contour, tuple(map(float, points[0])), False) <= 0:
        raise ValueError("Gauge center falls outside the rim reference quadrilateral")
    transform = cv2.getPerspectiveTransform(rim, REFERENCE_RIM)
    center, tip = cv2.perspectiveTransform(points[:2].reshape(1, 2, 2), transform)[0]
    if not np.isfinite([center, tip]).all() or np.linalg.norm(center) > 0.15:
        raise ValueError("Rim and center are inconsistent")
    dx, dy = tip - center
    if not 0.15 <= math.hypot(dx, dy) <= 1.15:
        raise ValueError("Rectified needle length is implausible")
    angle = math.degrees(math.atan2(float(dy), float(dx))) % 360
    if calibration.front_ticks and not aligned:
        # A fixed upright camera is calibrated in image coordinates.
        dx, dy = points[1] - points[0]
        angle = math.degrees(math.atan2(float(dy), float(dx))) % 360
    offset = (angle - calibration.start_angle_deg) % 360
    if offset > calibration.sweep:
        raise ValueError("Pointer lies outside the calibrated scale")
    if calibration.front_ticks:
        angles, values = zip(*calibration.front_ticks)
        return angle, float(np.interp(calibration.start_angle_deg + offset, angles, values))
    reading = calibration.min_value + offset / calibration.sweep * (
        calibration.max_value - calibration.min_value
    )
    return angle, reading


def gauge_points(frame, keypoints, mode):
    indices = FACE_KEYPOINTS if mode == "radial" else slice(None)
    required = keypoints[indices]
    if not np.isfinite(required).all() or (required[:, 2] < MIN_KEYPOINT_CONFIDENCE).any():
        raise ValueError("Gauge keypoints are unreliable")
    points = keypoints[:, :2].astype(np.float32)
    height, width = frame.shape[:2]
    if (points[indices] < 0).any() or (points[indices] >= [width, height]).any():
        raise ValueError("Gauge keypoints are outside the image")
    if mode == "radial":
        points[:2] = locate_dark_needle(frame, points[2:], points[0])
        if not np.isfinite(points[:2]).all() or (points[:2] < 0).any() or (points[:2] >= [width, height]).any():
            raise ValueError("Image-based needle is outside the image")
    return points


def predict_pose(frame, calibration, mode, retry_small=True):
    with app.state.inference_lock:
        result = app.state.model.predict(frame, imgsz=640, conf=0.4, verbose=False)[0]
    if result.boxes is None or len(result.boxes) == 0:
        raise HTTPException(422, "Gauge not detected")
    if mode == "pose" and len(result.boxes) != 1:
        raise HTTPException(422, "Expected exactly one gauge")
    if result.keypoints is None or tuple(result.keypoints.data.shape) != (len(result.boxes), 6, 3):
        raise HTTPException(500, "Model must output six gauge keypoints with confidence")
    candidates = []
    reasons = []
    reference = getattr(app.state, "reference", None)
    if retry_small and mode == "radial" and len(result.boxes) == 1:
        box = result.boxes.xyxy[0].cpu().numpy()
        size = box[2:] - box[:2]
        if 75 <= min(size) < 155:
            origin = np.maximum(0, np.floor(box[:2] - size * .25)).astype(int)
            end = np.minimum(frame.shape[1::-1], np.ceil(box[2:] + size * .25)).astype(int)
            crop = frame[origin[1]:end[1], origin[0]:end[0]]
            zoom = cv2.resize(crop, None, fx=4, fy=4, interpolation=cv2.INTER_CUBIC)
            pts, angle, reading, _, confidence = predict_pose(zoom, calibration, mode, False)
            pts = pts / 4 + origin
            if not ((pts[0] > box[:2]).all() and (pts[0] < box[2:]).all()):
                raise HTTPException(422, "Zoomed pivot outside original detection")
            return pts, angle, reading, box.tolist(), min(confidence, float(result.boxes.conf[0].item()))
    if reference and len(result.boxes) == 1 and mode == "radial":
        matched = reference.match(frame)
        if matched is not None:
            box = result.boxes.xyxy[0].cpu().numpy()
            if (matched[0] > box[:2]).all() and (matched[0] < box[2:]).all():
                try:
                    needle = locate_dark_needle(frame, matched[1:], matched[0])
                    points = np.vstack([needle, matched[1:]])
                    angle, reading = read_pointer(points, calibration, aligned=True)
                    return points, angle, reading, box.tolist(), float(result.boxes.conf[0].item())
                except ValueError as exc:
                    raise HTTPException(422, str(exc)) from exc
    for index, keypoints in enumerate(result.keypoints.data.cpu().numpy()):
        try:
            points = gauge_points(frame, keypoints, mode)
            angle, reading = read_pointer(points, calibration)
        except ValueError as exc:
            reasons.append(str(exc))
            continue
        candidates.append((index, points, angle, reading))

    if not candidates:
        raise HTTPException(422, reasons[0] if len(reasons) == 1 else "No gauge passed needle validation")
    if len(candidates) != 1:
        raise HTTPException(422, "Expected exactly one reliable gauge")
    index, points, angle, reading = candidates[0]

    return points, angle, reading, result.boxes.xyxy[index].cpu().tolist(), float(result.boxes.conf[index].item())


@app.post("/v1/gauge/read")
def read_gauge(
    image: Annotated[UploadFile, File()],
    threshold: Annotated[FiniteFloat, Form()],
    annotate: Annotated[bool, Form()] = False,
):
    payload = image.file.read(MAX_UPLOAD_BYTES + 1)
    if len(payload) > MAX_UPLOAD_BYTES:
        raise HTTPException(413, "Image exceeds 10 MiB")
    if not payload:
        raise HTTPException(400, "Image is empty")
    try:
        frame = cv2.imdecode(np.frombuffer(payload, dtype=np.uint8), cv2.IMREAD_COLOR)
    except cv2.error as exc:
        raise HTTPException(400, "Image cannot be decoded") from exc
    if frame is None:
        raise HTTPException(400, "Image cannot be decoded")

    calibration = app.state.calibration
    mode = app.state.needle_mode
    if mode == "fixed":
        fixed_view = app.state.fixed_view
        try:
            points = fixed_view.read_points(frame)
            angle, reading = read_pointer(points, calibration)
        except ValueError as exc:
            raise HTTPException(422, str(exc)) from exc
        bbox, confidence = fixed_view.box, None
    else:
        points, angle, reading, bbox, confidence = predict_pose(frame, calibration, mode)
    exceeded = reading > threshold
    response = {
        "bbox_xyxy": bbox,
        "center_xy": points[0].tolist(),
        "tip_xy": points[1].tolist(),
        "angle_deg": angle,
        "reading": reading,
        "unit": calibration.unit,
        "threshold": threshold,
        "over_threshold": exceeded,
        "detection_confidence": confidence,
    }
    if annotate:
        x1, y1, x2, y2 = map(round, bbox)
        center, tip = [tuple(map(round, point)) for point in points[:2]]
        color = (0, 0, 255) if exceeded else (0, 200, 0)
        cv2.rectangle(frame, (x1, y1), (x2, y2), color, 2)
        cv2.arrowedLine(frame, center, tip, color, 2, tipLength=0.2)
        state = "OVER" if exceeded else "OK"
        unit = calibration.unit.replace("°", " deg ")
        label = f"{reading:.2f} {unit} | {state} (limit {threshold:g})"
        origin = (x1, max(18, y1 - 6))
        cv2.putText(frame, label, origin, cv2.FONT_HERSHEY_SIMPLEX, 0.5, (0, 0, 0), 3)
        cv2.putText(frame, label, origin, cv2.FONT_HERSHEY_SIMPLEX, 0.5, color, 1)
        ok, jpg = cv2.imencode(".jpg", frame)
        if not ok:
            raise HTTPException(500, "Could not encode annotated image")
        response["annotated_jpeg_base64"] = base64.b64encode(jpg.tobytes()).decode("ascii")
    return response
