import base64

import cv2
import numpy as np
from fastapi import HTTPException, UploadFile

MAX_UPLOAD_BYTES = 10 * 1024 * 1024


def decode(image: UploadFile):
    payload = image.file.read(MAX_UPLOAD_BYTES + 1)
    if not payload or len(payload) > MAX_UPLOAD_BYTES:
        raise HTTPException(400, "请选择 10 MB 以内的图片")
    frame = cv2.imdecode(np.frombuffer(payload, np.uint8), cv2.IMREAD_COLOR)
    if frame is None or min(frame.shape[:2]) < 100:
        raise HTTPException(422, "图片无法解码或尺寸过小")
    return frame


def encode_jpeg(frame):
    ok, jpg = cv2.imencode(".jpg", frame)
    if not ok:
        raise HTTPException(500, "Could not encode annotated image")
    return base64.b64encode(jpg).decode("ascii")


def result(frame, message, **fields):
    return dict(message=message, annotated_jpeg_base64=encode_jpeg(frame), **fields)
