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


def distant_scale(gray):
    """Find the nine regularly spaced labels (90..10) on the demo ruler."""
    h, w = gray.shape
    dark = cv2.morphologyEx(gray, cv2.MORPH_BLACKHAT, np.ones((13, 13), np.uint8))
    for threshold in (27, 38, 20):
        _, _, stats, centers = cv2.connectedComponentsWithStats((dark > threshold).astype(np.uint8))
        widths, heights, areas = stats[:, 2:].T
        valid = ((widths >= 3) & (widths <= 16) & (heights >= 2) & (heights <= 12)
                 & (areas >= 7) & (widths >= heights * .8) & (widths <= heights * 2.2))
        points = centers[valid]
        if not 9 <= len(points) <= 500:
            continue
        for x, y in points:
            dx, dy = (points - (x, y)).T
            for u, v in points[(dy >= 96) & (dy <= 360) & (abs(dx) < dy * .12)]:
                step = (v-y)/8
                if y < step or v+step >= h or min(x,u) < step or max(x,u)+2.4*step >= w:
                    continue
                expected = np.linspace((x,y), (u,v), 9)
                distances = np.linalg.norm(expected[:, None] - points, axis=2)
                if distances.min(axis=1).max() > .24*step:
                    continue
                labels = points[distances.argmin(axis=1)]
                # Check the major tick strokes left of the numbers.
                ticks = []
                for cx, cy in labels:
                    patch = gray[round(cy-.25*step):round(cy+.25*step),
                                 round(cx-.56*step):round(cx-.31*step)]
                    rows = patch.mean(axis=1)
                    if np.median(rows)-rows.min() >= 10:
                        ticks.append((round(cy-.25*step)+rows.argmin(), 90-10*len(ticks)))
                    else:
                        break
                if len(ticks) == 9:
                    return labels, np.array(ticks), step


def distant_level(frame, gray):
    scale = distant_scale(gray)
    if scale is None:
        return result(frame, "未定位完整刻度尺，请靠近并拍全刻度", state="unknown")
    labels, ticks, step = scale
    ys = ticks[:, 0]
    top, bottom = round(ys[0]-step), round(ys[-1]+step)
    # Follow the tilt of the ruler and compare three parts of the liquid window.
    # Stay below the cap seam and above the base, as in the close-up path.
    rows = np.arange(round(top+.28*(bottom-top)), round(top+.77*(bottom-top)))
    xs = np.interp(rows, ys, labels[:, 0])
    columns = np.rint(xs[:, None] + step*np.linspace(.8, 2.25, 24)).astype(int)
    strip = gray[rows[:, None], columns].astype(float)
    smooth = cv2.GaussianBlur(strip, (5, 5), 0)
    gap = max(2, round(step*.16))
    diff = smooth[2*gap:] - smooth[:-2*gap]
    profiles = np.median(diff.reshape(len(diff), 3, -1), axis=2)
    strength = np.abs(np.median(profiles, axis=1))
    peak = int(strength.argmax())
    y = int(rows[peak+gap])
    cv2.rectangle(frame, (round(labels[:,0].min()-step), top),
                  (round(labels[:,0].max()+.28*step), bottom), (255,170,0), 2)
    other = strength[np.abs(np.arange(len(strength))-peak) > .55*step]
    if (strength[peak] < 6 or other.max() > .85*strength[peak]
            or np.ptp(np.abs(profiles).argmax(axis=0)) > .3*step
            or abs(np.sign(profiles[peak]).sum()) != 3):
        return result(frame, "液面边缘不一致，请正对刻度重拍", state="unknown")
    reading = round(float(np.interp(y, ys, ticks[:,1])), 1)
    x = round(xs[peak+gap])
    cv2.line(frame, (round(x-.85*step), y), (round(x+2.35*step), y), (0,40,255), 2)
    return result(frame, "水位估读，请对照红线复核", reading=reading, unit="刻度", state="estimate")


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
        return distant_level(frame, gray)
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
