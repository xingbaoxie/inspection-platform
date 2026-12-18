import json
from pathlib import Path

import cv2
import numpy as np

from .needle import REFERENCE_RIM, locate_dark_needle


class FixedView:
    """A stored dial pose and stationary image features for one camera."""

    def __init__(self, path: Path):
        config = json.loads(path.read_text(encoding="utf-8-sig"))
        reference = path.parent / config["reference_image"]
        frame = cv2.imdecode(np.fromfile(reference, np.uint8), cv2.IMREAD_COLOR)
        if frame is None:
            raise ValueError("Fixed-view reference image could not be decoded")
        self.size = frame.shape[:2]
        self.center = np.float32(config["center_xy"]).reshape(2)
        self.rim = np.float32(config["rim_xy"]).reshape(4, 2)
        bounds = np.float32(config["bbox_xyxy"]).reshape(2, 2)
        points = np.vstack([self.center, self.rim, bounds])
        if not np.isfinite(points).all() or (points < 0).any() or (points > self.size[::-1]).any():
            raise ValueError("Fixed-view landmarks lie outside the reference image")
        if (bounds[0] >= bounds[1]).any():
            raise ValueError("Invalid fixed-view box")
        self.box = bounds.ravel().tolist()
        contour = self.rim.reshape(-1, 1, 2)
        if not cv2.isContourConvex(contour) or cv2.contourArea(contour, oriented=True) <= 0:
            raise ValueError("Invalid fixed-view rim")
        transform = cv2.getPerspectiveTransform(self.rim, REFERENCE_RIM)
        self.transform = np.float64([[130, 0, 160], [0, 130, 160], [0, 0, 1]]) @ transform
        y, x = np.ogrid[-160:160, -160:160]
        squared_radius = (x * x + y * y) / 130**2
        self.ring = (squared_radius >= 0.88**2) & (squared_radius <= 1.10**2)
        self.reference_features = self._edge_signature(frame)

    def _edge_signature(self, frame):
        gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
        face = cv2.warpPerspective(gray, self.transform, (320, 320)).astype(np.float32)
        edges = face - cv2.GaussianBlur(face, (0, 0), 2)
        vector = edges[self.ring]
        length = np.linalg.norm(vector)
        if length < 1:
            raise ValueError("Dial edge is not visible")
        return vector / length

    def read_points(self, frame):
        if frame.shape[:2] != self.size:
            raise ValueError("Image size differs from the fixed-view reference")
        similarity = float(np.dot(self.reference_features, self._edge_signature(frame)))
        if similarity < 0.75:
            raise ValueError("Dial alignment differs from the fixed-view reference")
        needle = locate_dark_needle(frame, self.rim, self.center)
        return np.vstack([needle, self.rim])
