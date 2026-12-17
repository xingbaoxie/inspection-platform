"""B2 fixed-camera visible water detection. Coordinates refer to the dry frame."""
import cv2
import numpy as np


def align(dry, current, roi):
    x, y, w, h = roi
    mask = np.full(dry.shape, 255, np.uint8)
    mask[max(0, y-6):y+h+6, max(0, x-6):x+w+6] = 0
    points = cv2.goodFeaturesToTrack(dry, 400, .01, 7, mask=mask)
    if points is None or len(points) < 12:
        return None
    window = cv2.createHanningWindow(dry.shape[::-1], cv2.CV_32F)
    offset, response = cv2.phaseCorrelate(dry.astype(np.float32), current.astype(np.float32), window)
    initial = points.copy()
    if response > .1:
        initial += np.float32(offset)
    adjusted = cv2.addWeighted(current, 1, dry, 0, float(np.median(dry)-np.median(current)))
    tracked, valid, error = cv2.calcOpticalFlowPyrLK(
        dry, adjusted, points, initial, maxLevel=2, flags=cv2.OPTFLOW_USE_INITIAL_FLOW)
    good = (valid.ravel() == 1) & (error.ravel() < 30)
    if good.sum() < 12:
        return None
    transform, inliers = cv2.estimateAffinePartial2D(
        tracked[good], points[good], ransacReprojThreshold=2.0)
    if transform is None or inliers.sum() < 10 or inliers.mean() < .6:
        return None
    anchors = points[good][inliers.ravel() == 1].reshape(-1, 2)
    if np.any(np.ptp(anchors, axis=0) < .25 * np.array(dry.shape[::-1])):
        return None
    scale = np.linalg.norm(transform[0, :2])
    if not .92 <= scale <= 1.08 or abs(transform[0, 1]) > .12:
        return None
    corners = np.float32([[[x, y], [x+w-1, y], [x, y+h-1], [x+w-1, y+h-1]]])
    source = cv2.transform(corners, cv2.invertAffineTransform(transform))
    if np.any(source < 0) or np.any(source >= np.array(dry.shape[::-1])):
        return None
    return transform


def inspect(frame, reference, roi, min_fraction=.025, attempt=1):
    if attempt not in (1, 2) or not 0 < min_fraction < .5:
        raise ValueError("重拍次数或最小面积比例无效")
    x, y, w, h = roi
    height, width = reference.shape[:2]
    if min(x, y) < 0 or min(w, h) < 24 or x+w > width or y+h > height:
        raise ValueError("检测区越界或小于 24×24")

    def unclear(reason):
        action = "请重拍一次" if attempt == 1 else "待复核"
        return dict(state="unknown", action="retry" if attempt == 1 else "review",
                    message=f"{reason}，{action}", alarm=False), frame.copy()

    if frame.shape != reference.shape:
        return unclear("拍摄尺寸与参考图不一致")
    dry = cv2.cvtColor(reference, cv2.COLOR_BGR2GRAY)
    current = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
    transform = align(dry, current, roi)
    if transform is None:
        return unclear("背景定位不足或机位偏移过大")
    aligned = cv2.warpAffine(frame, transform, (width, height))
    gray = cv2.cvtColor(aligned, cv2.COLOR_BGR2GRAY)
    # Estimate illumination from static surroundings only.
    outside = np.ones_like(dry, dtype=bool)
    outside[y:y+h, x:x+w] = False
    outside &= (gray > 8) & (gray < 248) & (dry > 8) & (dry < 248)
    if outside.sum() < 500:
        return unclear("缺少稳定的光照参照")
    delta = gray.astype(np.float32) - dry
    shift = np.median(delta[outside])
    if abs(shift) > 40 or np.median(np.abs(delta[outside]-shift)) > 12:
        return unclear("光照变化过大或背景不匹配")
    patch = np.s_[y:y+h, x:x+w]
    change = cv2.GaussianBlur(delta[patch]-shift, (7, 7), 0)
    if np.mean((gray[patch] >= 248) | (change > 32)) > .015:
        return unclear("检测区有强反光")
    if np.mean(gray[patch] < 12) > .1:
        return unclear("检测区过暗")

    def texture(im):
        values = im[patch].astype(np.float32)
        detail = np.abs(values - cv2.GaussianBlur(values, (7, 7), 0))
        return cv2.blur(detail, (13, 13))

    baseline = texture(dry)
    difference = np.abs(texture(gray) - baseline)
    dark = change < -13
    if dark.mean() > .55:
        return unclear("大面积遮挡或阴影")
    evidence = dark & (difference > np.maximum(1.3, baseline*.24))
    mask = cv2.morphologyEx(evidence.astype(np.uint8), cv2.MORPH_CLOSE, np.ones((7, 7), np.uint8))
    contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    areas = [cv2.contourArea(c)/(w*h) for c in contours]
    score = max(areas, default=0.)
    regions = [c + (x, y) for c, area in zip(contours, areas) if area >= min_fraction]
    if not regions and (dark.mean() > .02 or score >= min_fraction*.5):
        data, preview = unclear("暗斑或纹理变化证据不足")
        data["candidate_fraction"] = score
        return data, preview
    preview = frame.copy()
    inverse = cv2.invertAffineTransform(transform)
    outlines = [cv2.transform(c.astype(np.float32), inverse).round().astype(np.int32) for c in regions]
    cv2.drawContours(preview, outlines, -1, (0, 0, 255), 3)
    return dict(state="wet_candidate" if regions else "dry",
                message="疑似漏水" if regions else "未见水迹",
                action="announce" if regions else "complete", alarm=bool(regions),
                candidate_fraction=score, boxes=[cv2.boundingRect(c) for c in outlines]), preview


def calibrate(dry_results, wet_results):
    """Choose a separating area threshold only for separable calibration batches."""
    if not dry_results or not wet_results:
        raise ValueError("需要干地和湿地样本")
    if any("candidate_fraction" not in row for row in dry_results + wet_results):
        raise ValueError("标定照片存在强反光或配准失败，请检查照片")
    dry_max = max(row["candidate_fraction"] for row in dry_results)
    wet_min = min(row["candidate_fraction"] for row in wet_results)
    if wet_min <= dry_max or not 0 < (dry_max+wet_min)/2 < .5:
        raise ValueError("干湿样本无法可靠分离，请调整机位或光照")
    return (dry_max+wet_min)/2


def run_checkpoint(capture, detect, publisher, task_id):
    """Call once per B2 visit with a ROS2 SayText publisher and a fresh-frame callback."""
    for attempt in (1, 2):
        response = detect(capture(), attempt)
        if response["action"] != "retry":
            break
    if response["alarm"]:
        from ylhb_interfaces.msg import SayText
        publisher.publish(SayText(task_id=task_id, text="B 房间发现疑似漏水",
                                  priority=5, interrupt=False))
    return response
