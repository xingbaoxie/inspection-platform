"""Register known printed faces using stationary features outside the needle."""
from pathlib import Path
import cv2
import numpy as np


class DialReference:
    def __init__(self, path):
        self.templates = []
        # Axis locations measured on the three upright reference photographs.
        for filename, center, radius, tip in [
            ("photo_01.jpg", (627, 896), 542, (1120, 843)),
            ("photo_02.jpg", (603, 764), 467, (641, 413)),
            ("photo_03.jpg", (560, 809), 418, (173, 771)),
        ]:
            im = cv2.imdecode(np.fromfile(Path(path) / filename, np.uint8), 0)
            if im is None or im.shape != (1706, 1280):
                raise ValueError(f"Incorrect dial reference: {filename}")
            mask = np.zeros_like(im)
            cv2.circle(mask, center, radius, 255, -1)
            cv2.circle(mask, center, int(radius * .46), 0, -1)
            cv2.line(mask, center, tip, 0, 90)
            keys, desc = cv2.SIFT_create().detectAndCompute(im, mask)
            self.templates.append((keys, desc, center, radius))

    def match(self, im):
        gray = cv2.cvtColor(im, cv2.COLOR_BGR2GRAY)
        keys, desc = cv2.SIFT_create(nfeatures=3500).detectAndCompute(gray, None)
        if desc is None or len(keys) < 2:
            return None
        best, score = None, 11
        matcher = cv2.BFMatcher()
        for ref, features, center, radius in self.templates:
            pairs = matcher.knnMatch(features, desc, k=2)
            good = [a for a, b in pairs if a.distance < .75 * b.distance]
            # Repeated scale ticks must not all vote for one destination.
            good = list({a.trainIdx: a for a in sorted(good, key=lambda a: -a.distance)}.values())
            if len(good) <= score:
                continue
            src = np.float32([ref[a.queryIdx].pt for a in good])
            dst = np.float32([keys[a.trainIdx].pt for a in good])
            H, m = cv2.findHomography(src, dst, cv2.RANSAC, 4)
            if H is None or m.sum() <= score:
                continue
            if cv2.contourArea(cv2.convexHull(src[m.ravel() > 0])) < .48 * radius**2:
                continue
            axes = np.float32([[0, 0], [0, -1], [1, 0], [0, 1], [-1, 0]])
            pts = cv2.perspectiveTransform((axes * radius + np.float32(center))[None], H)[0]
            if not np.isfinite(pts).all() or (pts < 0).any() or (pts >= im.shape[1::-1]).any():
                continue
            if not cv2.isContourConvex(pts[1:]) or cv2.contourArea(pts[1:], oriented=True) < 7200:
                continue
            best, score = pts, int(m.sum())
        return best
