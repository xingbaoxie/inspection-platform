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
SCALES = [cv2.imdecode(np.frombuffer(path.read_bytes(), np.uint8), 0)
          for path in sorted(Path(__file__).parent.glob("scale*.png"))]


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


@router.post("/v1/lamp/read")
def read_lamp(image: UploadFile):
    frame = decode(image)
    factor = 480 / max(frame.shape[:2])
    frame = cv2.resize(frame, None, fx=factor, fy=factor, interpolation=cv2.INTER_AREA)
    gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
    h, w = gray.shape
    circles = cv2.HoughCircles(gray, cv2.HOUGH_GRADIENT, 1, 25, param1=45, param2=16,
                               minRadius=37, maxRadius=90)
    if circles is not None:
        for x, y, radius in np.round(circles[0]).astype(int):
            if abs(x-w/2) > w*.24 or abs(y-h/2) > h*.24:
                continue
            patch = frame[y-radius:y+radius, x-radius:x+radius]
            if patch.shape[:2] != (2*radius, 2*radius):
                continue
            yy, xx = np.indices(patch.shape[:2])
            distance = np.hypot(xx-radius, yy-radius) / radius
            ring = patch[(distance > .55) & (distance < .85)]
            if ring.std() > 25 or ring.mean() < 90:
                continue
            center = patch[distance < .38].astype(float)
            contrast = float(np.percentile((center - np.median(ring, axis=0)).max(axis=1), 90))
            if contrast < 30 and np.percentile(center, 10) < ring.mean()-35:
                continue
            if 22 < contrast < 35:
                continue
            lit = contrast >= 35
            cv2.circle(frame, (x, y), radius, (30, 190, 40) if lit else (0, 130, 255), 2)
            return result(frame, "亮灯" if lit else "灭灯", state="on" if lit else "off")
    return result(frame, "无法确认灯位，请正对灯面重拍", state="unknown")


@router.post("/v1/level/read")
def read_level(image: UploadFile):
    frame = decode(image)
    factor = 720 / max(frame.shape[:2])
    frame = cv2.resize(frame, None, fx=factor, fy=factor, interpolation=cv2.INTER_AREA)
    gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
    best = 0
    for template in SCALES:
        for height in range(520, gray.shape[0]+1, 8):
            ratio = height / len(template)
            ruler = cv2.resize(template, None, fx=ratio, fy=ratio)
            if ruler.shape[1] >= gray.shape[1]:
                continue
            scores = cv2.matchTemplate(gray, ruler, cv2.TM_CCOEFF_NORMED)
            _, score, _, (x, y) = cv2.minMaxLoc(scores)
            if y + height >= .91 * gray.shape[0] and score > best:
                best = score
                left, top, width, span = x, y, ruler.shape[1], height
    if best < .43 or left + width*2 > gray.shape[1]:
        return result(frame, "刻度尺不完整或不清晰，请拍全刻度", state="unknown")
    # The cutout next to the scale exposes the liquid. Ignore shoulder and base.
    start = left + int(width*1.17)
    end = left + int(width*1.86)
    strip = gray[top:top+span, start:end].astype(float)
    smooth = cv2.GaussianBlur(strip, (5, 5), 0)
    edges = np.abs(smooth[6:] - smooth[:-6])
    profile = np.median(edges, axis=1)
    profile[:int(.28*span)] = 0
    profile[int(.77*span):] = 0
    peak = int(profile.argmax())
    strength = profile[peak]
    profile[max(0,peak-18):peak+19] = 0
    if strength < 5 or profile.max() > .92*strength:
        return result(frame, "液面不清晰，请正对刻度重拍", state="unknown")
    # Printed ticks are foreshortened towards the bottom.
    fraction = (peak+3)/span
    reading = round(100*(1-fraction)/(1-.29*fraction), 1)
    y = top + peak + 3
    cv2.rectangle(frame, (left, top), (left+width, top+span), (255, 170, 0), 2)
    cv2.line(frame, (left, y), (end, y), (0, 40, 255), 3)
    return result(frame, "水位估读，请对照红线复核", reading=reading, unit="刻度", state="estimate")
