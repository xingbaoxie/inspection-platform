import cv2
import numpy as np
from fastapi import APIRouter, UploadFile

from ..images import decode, result

router = APIRouter()


def small_red_indicator(frame):
    """Confirm a small red spot by the surrounding circular button rim."""
    scale = min(1., 1600 / max(frame.shape[:2]))
    view = cv2.resize(frame, None, fx=scale, fy=scale, interpolation=cv2.INTER_AREA) if scale < 1 else frame
    h, w = view.shape[:2]
    hue, sat, val = cv2.split(cv2.cvtColor(view, cv2.COLOR_BGR2HSV))
    mask = ((hue <= 12) | (hue >= 158)) & (sat >= 90) & (val >= 75)
    _, _, stats, centers = cv2.connectedComponentsWithStats(mask.astype(np.uint8))
    angles = np.arange(64) * (2 * np.pi / 64)
    gray = cv2.cvtColor(view, cv2.COLOR_BGR2GRAY)
    hits = []
    for i in np.argsort(stats[1:, 4])[::-1][:64] + 1:
        _, _, bw, bh, area = stats[i]
        x, y = centers[i]
        d = (int(bw) + int(bh)) / 2
        if not (5 <= d <= .055 * max(h, w) and .65 <= bw / bh <= 1.55 and area >= .4 * bw * bh):
            continue
        if abs(x-w/2) > .32*w or abs(y-h/2) > .36*h or min(x, y, w-x-1, h-y-1) < 3*d:
            continue
        # A printed LED may be darker than its background. Look for a dark
        # concentric rim with lighter material on both sides, not absolute glare.
        radii = np.arange(round(.8*d), round(3*d))[:, None]
        xs = np.rint(x + radii*np.cos(angles)).astype(int)
        ys = np.rint(y + radii*np.sin(angles)).astype(int)
        profile = gray[ys, xs].astype(float)
        if np.median(profile) < 80 or np.median(sat[ys, xs]) > 75:
            continue
        gap = max(2, round(.35*d))
        depth = np.minimum(profile[:-2*gap], profile[2*gap:]) - profile[gap:-gap]
        width = max(2, round(.35*d))
        support = max(np.mean(depth[j:j+width].max(axis=0) >= 8)
                      for j in range(len(depth)-width+1))
        if support >= .58:
            hits.append((round(x/scale), round(y/scale), round(d/scale)))
    return hits


@router.post("/v1/lamp/read")
def read_lamp(image: UploadFile):
    frame = decode(image)
    hits = small_red_indicator(frame)
    if len(hits) > 1:
        return result(frame, "存在多个指示灯，请单独拍摄", state="unknown")
    if hits:
        x, y, diameter = hits[0]
        cv2.circle(frame, (x, y), diameter, (30, 190, 40), 2)
        return result(frame, "亮灯", state="on")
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
