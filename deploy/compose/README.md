# 会议室巡检平台现场部署

2026-12-18，Ubuntu 主机 `192.168.50.186`。Web、Spring Boot、Bridge 和 MySQL 8.4 由 Compose 管理。四个算法继续使用宿主机的 18093 服务，接口地址随业务数据迁移。

| 入口 | 用途 | Nginx 允许的来源 |
| --- | --- | --- |
| http://192.168.50.186:8080 | 管理页面、API、WebSocket 和检测图片 | 192.168.50.35、192.168.50.186 |
| http://192.168.50.186:8000/robot-api/ | 设备心跳、任务通信、部署文件、图片上传 | 192.168.50.45 |

HTTP 明文传输，仅在可信局域网使用。客户端换 IP 时先核对 nginx.conf 中对应的 allow 规则。宿主机没有为平台发布 80、443、3306、18081 或 18083。MySQL 连接使用数据库自身的加密机制，Web 和车端无需安装证书。

## 运维

在服务器上使用有 Docker 权限且能读取配置的账户执行以下命令。

```sh
cd /opt/inspection
docker compose --env-file release.env config -q
docker compose --env-file release.env ps
docker compose --env-file release.env logs --tail 50 backend bridge web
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

## 车端检查

小车以 `rosorin-88` 对应平台 `robot_001`。用户服务 inspection-robot.service 通过 observer.env 配置 `INSPECTION_CLOUD_BASE_URL=http://192.168.50.186:8000`、`INSPECTION_ROBOT_HEARTBEAT_URL=http://192.168.50.186:8000/robot-api/v1/heartbeat`、`INSPECTION_CLOUD_ALLOW_HTTP=1` 和 `INSPECTION_SOFTWARE_VERSION=inspection-robot/1`。重新安装用户服务时保留 docker exec 的 `-e INSPECTION_SOFTWARE_VERSION`，否则正式巡检客户端上报 unknown，页面会跳过实时查询。

在机器人管理中确认最近心跳持续更新，雷达、里程计、IMU 和相机均显示及时。会议室 r2 已验证车端下载路线和地图，实车巡检仍需现场人员准备导航、确认定位后启动，随后验收照片、识别、告警与报告。
