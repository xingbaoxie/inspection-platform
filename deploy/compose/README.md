# 会议室巡检平台现场部署

2026-12-18，Ubuntu 主机 `192.168.50.186`。Web、Spring Boot、Bridge、MySQL 8.4 和算法服务 vision 由 Compose 管理。四个算法共用一个容器，使用 18093 端口提供推理服务。

| 入口 | 用途 | Nginx 允许的来源 |
| --- | --- | --- |
| http://192.168.50.186:8080 | 管理页面、API、WebSocket 和检测图片 | 不限来源 IP |
| http://192.168.50.186:8000/robot-api/ | 设备心跳、任务通信、部署文件、图片上传 | 不限来源 IP |

HTTP 明文传输，仅在可信局域网使用。小车在同一设备网段内换 IP 时无需修改 Compose。宿主机没有为平台发布 80、443、3306、18081 或 18083。MySQL 连接使用数据库自身的加密机制，Web 和车端无需安装证书。

## 运维

在服务器上使用有 Docker 权限且能读取配置的账户执行以下命令。

```sh
cd /opt/inspection
docker compose --env-file release.env config -q
docker compose --env-file release.env ps
docker compose --env-file release.env logs --tail 50 backend bridge web vision
docker compose --env-file release.env exec -T web nginx -t
curl --noproxy '*' -fsS http://192.168.50.186:8080/api/v1/health
```

线上 `release.env` 设置 `ENABLE_WORKERS=true` 和空值 `READ_ONLY_ROBOTS=`。样例默认暂停调度并让设备只读，用于导入检查。更新时保留线上开关，只修改所需的镜像标签。在没有执行中任务的维护窗口运行 `docker compose --env-file release.env up -d --pull never`。

## 配置和持久化

- `/opt/inspection` 保存 compose.yaml、nginx.conf、release.env 和迁移结果 migration-report.log。
- `/etc/inspection/application.yml` 来自 backend/src/main/resources/application.example.yml。另有 mysql.env、backend.env、bridge.env，仅限服务器管理员读取。后端与 MySQL 的业务密码一致，后端的 Bridge 管理令牌和平台回调令牌分别与 Bridge 对应。设备令牌和操作令牌分别与车端匹配。凭据不进入镜像和版本库。
- `/srv/inspection/mysql` 保存数据库，`/srv/inspection/platform/storage` 保存平台文件，`/srv/inspection/bridge` 保存 db/inspection-bridge.db、storage 和上传暂存目录。Bridge 启动前检查数据库和部署包目录。平台与 Bridge 的写入 UID 分别为 10001、10002。
- 三个 Dockerfile 各用独立构建目录。Web 放入 frontend/web 构建的 dist/，后端放入 Maven 打包的可执行 JAR 并命名为 app.jar，Bridge 放入 integration/robot-bridge/app/ 和改名为 requirements.txt 的 bridge-requirements.txt。使用对应 Dockerfile 在目标架构上构建并设置版本标签。
- migration/Transfer.java 仅用于本次 H2 至空白 MySQL 的一次性迁移，依赖 V43、现场时区和文件地址。已核验 44 张表、797 行，刷新令牌未导入，Flyway 在目标库独立生成历史。日常更新不要重复导入。

## 车端动态地址

Nginx 使用真实连接地址覆盖 X-Inspection-Peer，Bridge 仅在设备认证和心跳校验成功后记录该地址。禁止向外发布 Bridge 的 18081。后端使用设备映射查询最近 12 秒内的在线心跳，限定 `ROBOT_LAN_PREFIX`（默认 `192.168.50.`，支持 192.168.x. 的 /24）和固定端口 18086。离线、地址不合法或网段不匹配时停止直连，不回退到旧 IP。车端 observer.env 设置 `INSPECTION_ROBOT_PREVIEW_HOST=0.0.0.0`，仅接受心跳目标服务器 IPv4 和回环访问。要求双向直连，不能使用隐藏车端地址的 NAT。设备仍需独占 IP，动态发现无法消除地址冲突。

## 车端检查

小车以 `rosorin-88` 对应平台 `robot_001`。用户服务 inspection-robot.service 通过 observer.env 配置 `INSPECTION_CLOUD_BASE_URL=http://192.168.50.186:8000`、`INSPECTION_ROBOT_HEARTBEAT_URL=http://192.168.50.186:8000/robot-api/v1/heartbeat`、`INSPECTION_CLOUD_ALLOW_HTTP=1` 和 `INSPECTION_SOFTWARE_VERSION=inspection-robot/1`。重新安装用户服务时保留 docker exec 的 `-e INSPECTION_SOFTWARE_VERSION`，否则正式巡检客户端上报 unknown，页面会跳过实时查询。

在机器人管理中确认最近心跳持续更新，雷达、里程计、IMU 和相机均显示及时。会议室 r2 已验证车端下载路线和地图，实车巡检仍需现场人员准备导航、确认定位后启动，随后验收照片、识别、告警与报告。

## 算法容器 vision

仪表的 YOLO Pose 默认使用 `cuda:0`，找不到 GPU 时启动失败。显式设置 `GAUGE_DEVICE=cpu` 可用于本地 CPU 调试。Compose 现场配置还要求 NVIDIA 容器运行时、GPU 0 和 GPU 健康检查。仪表的刻度换算和指针细化，以及灯光、水位、积水使用 OpenCV 和 NumPy。算法接口直接绑定 `192.168.50.186:18093`，沿用原有局域网访问范围，不经过管理端 Nginx。

- 入口为 `app:app`。业务调用 `POST /v1/{gauge,lamp,level,floor}/read`，表单字段为 image，仪表还需 threshold，传 annotate=true 可取标注图。
- 通过 `GET /health` 检查实际加载的仪表设备。容器以 UID 10003 运行，根目录只读，仅用内存中的 `/tmp` 暂存运行文件。无需挂载数据库或训练目录。
- 算法服务不保存识别结果。管理端的最近检测仍由平台维护。构建只收集推理代码、仪表权重、参考照片、标定文件、刻度模板和 B2 模拟样图。现场 B2 标定仍待完成。
- [算法服务目录和本地运行方法](../../ai-services/inspection-vision-service/README.md)。四个算法均在服务内，启动无需额外配置 integration 路径。

在 50.186 上从仓库根目录执行以下命令。基础镜像使用现场 Ubuntu 26.04 x86_64 的 Python 3.14 和原有虚拟环境中的 PyTorch 2.9.1+cu126。仅在依赖变更时重新导入，日常更新可直接复用现存基础镜像。驱动由宿主机提供。

```bash
set -eo pipefail
base=/home/isc/yolo/gauge_api
work=$(mktemp -d "$HOME/vision-build.XXXXXXXX")
# 首次准备基础镜像时，在有足够磁盘空间的目录运行。
if ! sudo docker image inspect inspection-vision-runtime:py314-cu126 >/dev/null 2>&1; then
  bash deploy/compose/vision-runtime.sh "$base" | sudo docker import - inspection-vision-runtime:py314-cu126
fi
bash deploy/compose/vision-context.sh "$base" "$work/build"
sudo docker build --network none --pull=false -t "inspection-vision:$(git rev-parse --short HEAD)" "$work/build"
```

维护时将新标签写入服务器 `/opt/inspection/release.env` 的 `VISION_IMAGE`，确认没有巡检在执行后，在 `/opt/inspection` 目录单独更新算法容器。

```sh
sudo docker compose --env-file release.env up -d --pull never --no-deps vision
sudo docker compose --env-file release.env ps vision
curl --noproxy '*' -fsS http://192.168.50.186:18093/health
```
