from typing import Annotated

import cv2
import numpy as np
from fastapi import APIRouter, File, Form, HTTPException, Request, UploadFile
from pydantic import FiniteFloat

from ..images import MAX_UPLOAD_BYTES, encode_jpeg
from .reader import predict_pose, read_pointer

router = APIRouter()


@router.post("/v1/gauge/read")
def read_gauge(
    request: Request,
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

    gauge = request.app.state.gauge
    calibration = gauge.calibration
    mode = gauge.needle_mode
    if mode == "fixed":
        fixed_view = gauge.fixed_view
        try:
            points = fixed_view.read_points(frame)
            angle, reading = read_pointer(points, calibration)
        except ValueError as exc:
            raise HTTPException(422, str(exc)) from exc
        bbox, confidence = fixed_view.box, None
    else:
        points, angle, reading, bbox, confidence = predict_pose(frame, gauge)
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
        response["annotated_jpeg_base64"] = encode_jpeg(frame)
    return response
