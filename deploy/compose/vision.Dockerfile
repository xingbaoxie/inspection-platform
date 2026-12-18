FROM inspection-vision-runtime:py314-cu126
ENV PYTHONPATH=/opt/packages PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 \
    HOME=/tmp YOLO_CONFIG_DIR=/tmp/yolo MPLCONFIGDIR=/tmp/matplotlib \
    YOLO_OFFLINE=true YOLO_AUTOINSTALL=false OMP_NUM_THREADS=4 \
    GAUGE_WEIGHTS=/opt/model/last.pt GAUGE_DIAL_REFERENCE=/opt/model/reference \
    GAUGE_CALIBRATION=/app/vision/gauge/front.json GAUGE_NEEDLE_MODE=radial
COPY model/ /opt/model/
WORKDIR /app
COPY app/ /app/
USER 10003:10003
ENTRYPOINT ["/usr/bin/python3","-m","uvicorn","app:app","--host","0.0.0.0","--port","18093","--workers","1"]
