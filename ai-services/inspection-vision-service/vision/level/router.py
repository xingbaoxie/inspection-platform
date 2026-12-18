from pathlib import Path

import cv2
import numpy as np
from fastapi import APIRouter, UploadFile

from ..images import decode, result

router = APIRouter()

TEMPLATES = Path(__file__).parent / "templates"
SCALES = [cv2.imdecode(np.frombuffer(path.read_bytes(), np.uint8), 0)
          for path in sorted(TEMPLATES.glob("scale*.png"))]
if not SCALES or any(scale is None for scale in SCALES):
    raise RuntimeError(f"Missing or invalid level templates in {TEMPLATES}")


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
