# 巡检视觉推理服务

从 `app:app` 启动一个 FastAPI 进程，加载一份仪表模型。四个算法共享图片处理工具，各自维护路由和资源。测试历史和巡检结果由管理平台保存。

## 目录

```text
app.py                   启动、路由注册、GET /health
vision/
  images.py              上传大小限制、通用解码、JPEG 编码
  gauge/                 仪表读数
    router.py            请求校验、阈值判断和标注
    runtime.py           标定校验、加载模型、GPU 预热和推理锁
    reader.py            表盘定位、关键点筛选和刻度换算
    needle.py            指针提取
    reference.py         参考照片匹配
    fixed_view.py        固定机位识别
    front.json           正面表盘标定
  lamp/router.py         灯光亮灭检测
  level/
    router.py            水位估读
    templates/           刻度模板
  floor/
    router.py            地面积水识别和复核判断
    floor_water.py       配准、积水候选区和标定计算
    b2_samples.py        模拟样图生成与匹配
    samples/             干燥、积水、强反光和偏移样图
```

## 调用

推理接口均使用 POST，按 multipart 表单上传 `image`，最大 10 MiB。

| 接口 | 其他字段 | 输出 |
| --- | --- | --- |
| `/v1/gauge/read` | 必填 `threshold`，可选 `annotate=true` | 读数、单位、是否超限、可选标注图 |
| `/v1/lamp/read` | 无 | 亮、灭或未知 |
| `/v1/level/read` | 无 | 刻度估读或未知 |
| `/v1/floor/read` | `attempt` 为 1 或 2 | 状态、复核动作和模拟标记 |

[积水模块说明](vision/floor/README.md)列出了现场标定要求和模拟样图的预期结果。平台测试环境变量 `B2_SAMPLES` 需指向 `vision/floor/samples` 的绝对路径。ROS 播报示例独立放在 [integration/b2_floor](../../integration/b2_floor/)。

## 启动与部署

正式部署使用 [Compose 构建说明](../../deploy/compose/README.md#算法容器-vision)。权重和参考照片来自部署主机，构建脚本将它们复制到镜像的 `/opt/model`。新增资源时同步更新 [vision-context.sh](../../deploy/compose/vision-context.sh)。

直接运行时，在本目录使用已安装 FastAPI、Uvicorn、python-multipart、Pydantic 2、OpenCV、NumPy、PyTorch、torchvision 和 Ultralytics 的 Python 环境。以下命令使用现场主机的模型目录和虚拟环境，调试端口独立于正式服务。

```bash
base=/home/isc/yolo/gauge_api
export GAUGE_WEIGHTS="$base/manual9_v1/tune/weights/last.pt"
export GAUGE_DIAL_REFERENCE="$base/three_photo_check"
"$base/.venv/bin/python" -m uvicorn app:app --host 127.0.0.1 --port 18094 --workers 1
```

源码和现场容器默认使用 `cuda:0`、`radial` 和 `vision/gauge/front.json`。本地无 GPU 时可显式设置 `GAUGE_DEVICE=cpu`。使用其他表盘时通过 `GAUGE_CALIBRATION` 指定匹配的标定文件。
