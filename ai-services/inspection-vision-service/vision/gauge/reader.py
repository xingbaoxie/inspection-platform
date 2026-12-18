import math

import cv2
import numpy as np
from fastapi import HTTPException

from .needle import REFERENCE_RIM, locate_dark_needle
from .runtime import Calibration, GaugeRuntime

MIN_KEYPOINT_CONFIDENCE = 0.5
# Order: center, tip, 12 o'clock, 3 o'clock, 6 o'clock, 9 o'clock.
FACE_KEYPOINTS = [0, 2, 3, 4, 5]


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


def predict_pose(frame, gauge: GaugeRuntime, retry_small=True):
    calibration = gauge.calibration
    mode = gauge.needle_mode
    with gauge.inference_lock:
        result = gauge.model.predict(frame, device=gauge.device, imgsz=640, conf=0.4, verbose=False)[0]
    if result.boxes is None or len(result.boxes) == 0:
        raise HTTPException(422, "Gauge not detected")
    if mode == "pose" and len(result.boxes) != 1:
        raise HTTPException(422, "Expected exactly one gauge")
    if result.keypoints is None or tuple(result.keypoints.data.shape) != (len(result.boxes), 6, 3):
        raise HTTPException(500, "Model must output six gauge keypoints with confidence")
    candidates = []
    reasons = []
    reference = gauge.reference
    if retry_small and mode == "radial" and len(result.boxes) == 1:
        box = result.boxes.xyxy[0].cpu().numpy()
        size = box[2:] - box[:2]
        if 75 <= min(size) < 155:
            origin = np.maximum(0, np.floor(box[:2] - size * .25)).astype(int)
            end = np.minimum(frame.shape[1::-1], np.ceil(box[2:] + size * .25)).astype(int)
            crop = frame[origin[1]:end[1], origin[0]:end[0]]
            zoom = cv2.resize(crop, None, fx=4, fy=4, interpolation=cv2.INTER_CUBIC)
            pts, angle, reading, _, confidence = predict_pose(zoom, gauge, retry_small=False)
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
