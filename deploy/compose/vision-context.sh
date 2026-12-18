#!/usr/bin/env bash
# Create a fresh, allowlisted build directory.
set -euo pipefail
base=${1:?supply gauge_api directory}
out=${2:?supply a new build directory}
repo=$(cd "$(dirname "$0")/../.." && pwd)
vision=$repo/ai-services/inspection-vision-service
mkdir "$out"
mkdir -p "$out"/{app/vision,model/reference}
cp "$repo/deploy/compose/vision.Dockerfile" "$out/Dockerfile"
cp "$vision/app.py" "$out/app/"
cp "$vision"/vision/{__init__,images}.py "$out/app/vision/"
for module in gauge lamp level floor; do
  mkdir "$out/app/vision/$module"
  cp "$vision/vision/$module/"*.py "$out/app/vision/$module/"
done
cp "$vision/vision/gauge/front.json" "$out/app/vision/gauge/"
mkdir "$out/app/vision/level/templates" "$out/app/vision/floor/samples"
cp "$vision"/vision/level/templates/scale{0,4,8}.png "$out/app/vision/level/templates/"
cp "$vision"/vision/floor/samples/{dry,glare,shifted,wet}.jpg "$out/app/vision/floor/samples/"
cp "$base/manual9_v1/tune/weights/last.pt" "$out/model/"
cp "$base"/three_photo_check/photo_{01,02,03}.jpg "$out/model/reference/"
chmod -R a+rX "$out"
