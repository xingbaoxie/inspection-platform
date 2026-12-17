"""Photo tests for the demo indicator and the printed 0–100 bottle scale."""
import base64
import json
from pathlib import Path

import cv2
import numpy as np
from fastapi import APIRouter, Form, HTTPException, UploadFile

if __package__:
    from .floor_water import inspect
else:
    from floor_water import inspect

cv2.setNumThreads(1)
router = APIRouter()


def decode(image):
    payload = image.file.read(10 * 1024 * 1024 + 1)
    if not payload or len(payload) > 10 * 1024 * 1024:
        raise HTTPException(400, "请选择 10 MB 以内的图片")
    frame = cv2.imdecode(np.frombuffer(payload, np.uint8), cv2.IMREAD_COLOR)
    if frame is None or min(frame.shape[:2]) < 100:
        raise HTTPException(422, "图片无法解码或尺寸过小")
    return frame


def result(frame, message, **fields):
    jpg = cv2.imencode(".jpg", frame)[1]
    return dict(message=message, annotated_jpeg_base64=base64.b64encode(jpg).decode(), **fields)


@router.post("/v1/floor/read")
def read_floor(image: UploadFile, attempt: int = Form(1, ge=1, le=2)):
    directory = Path(__file__).parent
    frame = decode(image)
    if __package__:
        from .b2_samples import simulation_reference, ROI
    else:
        from b2_samples import simulation_reference, ROI
    sample = simulation_reference(frame)
    if sample is not None:
        data, preview = inspect(frame, sample, ROI, .025, attempt)
        data["message"] = "【模拟】" + data["message"]
        return result(preview, **data, detected=data["state"] == "wet_candidate", simulation=True)
    if not all((directory / f).is_file() for f in ("floor.json", "floor_dry.jpg")):
        return result(frame, "B2 待标定：缺少现场干地参考图或检测区域，请人工复核",
                      state="unknown", action="review", detected=False, alarm=False, simulation=False)
    try:
        config = json.loads((directory / "floor.json").read_text(encoding="utf-8"))
        raw = (directory / "floor_dry.jpg").read_bytes()
        reference = cv2.imdecode(np.frombuffer(raw, np.uint8), cv2.IMREAD_COLOR)
        if reference is None:
            raise ValueError("invalid reference")
        data, preview = inspect(frame, reference, config["roi"], config["min_fraction"], attempt)
    except (OSError, ValueError, KeyError, TypeError, cv2.error) as error:
        raise HTTPException(422, "请检查 B2 干地参考图、检测区域和标定参数") from error
    return result(preview, **data, detected=data["state"] == "wet_candidate", simulation=False)
