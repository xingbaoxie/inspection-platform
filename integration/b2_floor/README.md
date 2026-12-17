# B2 地面积水识别

将整个 b2_floor 目录复制到算法服务的 history_app.py 旁。环境需有 FastAPI、python-multipart、NumPy 和 opencv-python-headless。保留服务器已有的现场标定文件。在创建 FastAPI 实例后注册一次路由并重启服务。

```python
from b2_floor import router as floor_router
app.include_router(floor_router)
```

POST /v1/floor/read 使用 multipart 表单。image 为照片，attempt 取 1 或 2。首次返回 retry 时需重新拍照并提交 attempt=2。review 表示需要人工复核。平台按航点配置 FOUND 条件，只有 detected 为 true 才命中。

## 标定与测试

在包目录放入同机位干地参考图 floor_dry.jpg 和 floor.json。配置示例仅说明格式，现场需重新测量。

```json
{"roi":[120,110,400,290],"min_fraction":0.025}
```

roi 依次为左上角横纵坐标、宽、高（像素）。min_fraction 是候选区域占检测区的最小面积比例。缺少现场标定时，普通图片返回 unknown 和 review。

B2_samples 中的原始样图按解码像素识别并标记 simulation=true。dry、shifted 应返回 dry，wet 应返回 wet_candidate，glare 首次返回 retry，再次返回 review。请只在测试页面使用样图，以免触发真实告警。

在管理端运行 B2FloorTests 时，将 B2_SAMPLES 设为样图目录绝对路径。测试远程服务时另设 B2_REMOTE_TEST=true 和 ALGORITHM_MODEL_LOCAL_ADDRESS（管理电脑的出站 IP）。迁移旧本地模型时，仅在第一次启动演示后端前设置 B2_MIGRATE_LOCAL_ENDPOINT=true。
