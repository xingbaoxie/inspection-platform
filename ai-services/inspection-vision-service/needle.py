import cv2
import numpy as np

REFERENCE_RIM = np.float32([[0, -1], [1, 0], [0, 1], [-1, 0]])


def locate_dark_needle(frame, rim, predicted_center):
    """Locate a thin dark needle on a light dial with a gold pivot."""
    contour = rim.reshape(-1, 1, 2)
    if not cv2.isContourConvex(contour) or cv2.contourArea(contour, oriented=True) <= 0:
        raise ValueError("Invalid dial rim")
    if min(np.linalg.norm(rim[0] - rim[2]), np.linalg.norm(rim[1] - rim[3])) < 120:
        raise ValueError("Dial is too small for image-based needle localization")
    transform = cv2.getPerspectiveTransform(rim, REFERENCE_RIM)
    center = cv2.perspectiveTransform(predicted_center.reshape(1, 1, 2), transform)[0, 0]
    if not np.isfinite(center).all() or np.linalg.norm(center) > 0.15:
        raise ValueError("Rim and center are inconsistent")

    radius = 190
    origin = 200
    canvas_transform = np.float64([[radius, 0, origin], [0, radius, origin], [0, 0, 1]])
    canvas = cv2.warpPerspective(frame, canvas_transform @ transform, (400, 400))
    hsv = cv2.cvtColor(canvas, cv2.COLOR_BGR2HSV)
    gold = cv2.inRange(hsv, (7, 44, 75), (37, 255, 255))
    rows, columns = np.ogrid[:400, :400]
    gold[(rows - origin) ** 2 + (columns - origin) ** 2 > (radius * 0.20) ** 2] = 0
    gold = cv2.morphologyEx(gold, cv2.MORPH_CLOSE, np.ones((5, 5), np.uint8))
    count, _, stats, centroids = cv2.connectedComponentsWithStats(gold)
    if count <= 1:
        raise ValueError("Gold pivot not found")
    component = 1 + int(np.argmax(stats[1:, cv2.CC_STAT_AREA]))
    if stats[component, cv2.CC_STAT_AREA] < 24:
        raise ValueError("Gold pivot is too small")
    center = (centroids[component] - origin) / radius

    angles = np.arange(720) * (2 * np.pi / 720)
    directions = np.column_stack((np.cos(angles), np.sin(angles)))
    normals = directions[:, ::-1] * [-1, 1]
    distances = np.linspace(0.25, 0.68, 70)
    samples = center + directions[:, None, :] * distances[None, :, None]
    gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
    inverse = np.linalg.inv(transform)

    def sample(locations):
        source = cv2.perspectiveTransform(locations.astype(np.float32), inverse)
        return cv2.remap(gray, source[..., 0], source[..., 1], cv2.INTER_LINEAR).astype(np.float32)

    on_ray = sample(samples)
    offsets = (0.038, 0.055, 0.072)
    left = np.mean([sample(samples + normals[:, None, :] * d) for d in offsets], axis=0)
    right = np.mean([sample(samples - normals[:, None, :] * d) for d in offsets], axis=0)
    contrast = np.minimum(left, right) - on_ray
    coverage = (contrast > 18).mean(axis=1)
    scores = np.clip(contrast, 0, 90).mean(axis=1) * coverage
    best = int(np.argmax(scores))
    separation = (np.arange(720) - best + 360) % 720 - 360
    alternate = np.max(scores[np.abs(separation) > 27])
    if coverage[best] < 0.6 or scores[best] < max(20, alternate * 1.45):
        raise ValueError("No unambiguous dark needle direction")

    # Follow the same ray outward until the dark line ends or reaches the scale.
    extension = np.linspace(0.58, 0.86, 57)
    ray = center + directions[best] * extension[:, None]
    darkness = np.minimum(
        sample((ray + normals[best] * 0.045)[None])[0],
        sample((ray - normals[best] * 0.045)[None])[0],
    ) - sample(ray[None])[0]
    gap = np.flatnonzero(np.convolve(darkness < 12, np.ones(4, dtype=int), "valid") == 4)
    tip_distance = extension[max(0, int(gap[0]) - 1)] if gap.size else extension[-1]
    landmarks = np.float32([[center, center + directions[best] * tip_distance]])
    return cv2.perspectiveTransform(landmarks, inverse)[0]
