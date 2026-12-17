from pathlib import Path
import cv2
import numpy as np

ROI = (120, 110, 400, 290)
DIRECTORY = Path(__file__).parent / "B2_samples"


def generate():
    rng = np.random.default_rng(42)
    gray = rng.normal(156, 17, (480, 640)).clip(0, 255).astype(np.uint8)
    dry = cv2.cvtColor(gray, cv2.COLOR_GRAY2BGR)
    for x in range(25, 640, 100):
        cv2.rectangle(dry, (x, 30), (x+24, 50), (74, 80, 84), -1)
        cv2.rectangle(dry, (x, 420), (x+24, 440), (74, 80, 84), -1)
    cv2.putText(dry, "B2 SIMULATION", (180, 90), 0, .8, (35, 40, 35), 2)
    wet = dry.copy()
    cv2.ellipse(wet, (310, 280), (110, 60), 10, 0, 360, (93, 98, 99), -1)
    glare = dry.copy()
    cv2.ellipse(glare, (270, 230), (90, 45), 0, 0, 360, (255, 255, 255), -1)
    shifted = cv2.warpAffine(cv2.convertScaleAbs(dry, beta=12),
        np.float32([[1, 0, 4], [0, 1, -3]]), (640, 480), borderMode=cv2.BORDER_REFLECT)
    DIRECTORY.mkdir(exist_ok=True)
    for name, image in [('dry', dry), ('wet', wet), ('glare', glare), ('shifted', shifted)]:
        (DIRECTORY / (name + '.jpg')).write_bytes(cv2.imencode('.jpg', image)[1].tobytes())


def simulation_reference(frame):
    # Only match the exact decoded fixture pixels. Never use a demo background for new photos.
    if frame.shape != (480, 640, 3):
        return None
    samples = {}
    for name in ('dry', 'wet', 'glare', 'shifted'):
        path = DIRECTORY / (name + '.jpg')
        if not path.is_file():
            return None
        samples[name] = cv2.imdecode(np.frombuffer(path.read_bytes(), np.uint8), 1)
    if any(np.array_equal(frame, sample) for sample in samples.values()):
        return samples['dry']
    return None


if __name__ == '__main__':
    generate()
