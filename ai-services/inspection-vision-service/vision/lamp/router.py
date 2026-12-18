import cv2
import numpy as np
from fastapi import APIRouter, UploadFile

from ..images import decode, result

router = APIRouter()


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
