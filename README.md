# 智能巡检平台 · 管理端（`inspection-platform`）

本仓库提供 Web、小程序、Java 后端、Robot Bridge 和检测服务。[智能巡检平台车端](https://github.com/xingbaoxie/inspection-robot) 负责 ROSOrin 的任务对接和数据回传，导航、底盘和传感器由设备已有的 ROS 2 工作空间提供。

## 本地启动

### Mac 实车联调

在已经配置的管理端 Mac 上，从本仓库根目录运行。需要 Python 3、JDK 17、Maven 3.9+ 和已安装依赖的 Web 工程。

```bash
npm run start:local                 # 启动 Bridge、后端、Web 和当前局域网入口
npm run status:local                # 检查服务和最后一次小车心跳
npm run start:local -- --bridge-only  # 单独启动 Bridge 和局域网入口
```

[启动脚本](scripts/local-platform.py) 会复用已运行的服务。Web 地址为 [本机管理端](http://127.0.0.1:15175/)，后端使用 18083，Bridge 使用本机 18081。局域网 HTTP 入口使用 18084，只允许配置中的小车 IP 访问 `/robot-api/`。Wi-Fi 切换后重新运行启动命令，核对当前网卡地址和车端心跳目标。启动命令不会启动小车导航。

运行目录默认为 `~/Library/Application Support/Inspection`，可用 `INSPECTION_HOME` 指定其他持久目录。不要把现场配置提交到 Git。

- `platform/config/backend.json` 保存 Spring 环境变量，包括持久化数据库、设备配置和 Bridge 双向访问令牌。可用 `MAVEN_HOME` 指定 Maven 安装位置。
- `bridge/config/device.json` 将设备 ID 映射到原设备令牌。`bridge/config/bridge.json` 保存上传开关及只读设备列表。三个 JSON 文件仅允许当前用户读写，权限为 600。
- `bridge/config/bridge-*.conf` 为现场 Apache 入口配置，每份绑定一个本地 IPv4 地址并限制允许访问的设备。只加载当前可用的网卡配置。
- `bridge/venv` 为 Python 虚拟环境。重建时用 Python 3.12 建立虚拟环境，按 `bridge/config/bridge-versions.txt` 安装依赖。开发依赖范围见 [requirements.txt](integration/robot-bridge/requirements.txt)。
- 备份时使用 SQLite 在线备份或停服复制 `bridge/data/inspection-bridge.db`，同时保留 `bridge/storage/deployments`。启动脚本拒绝在缺库时创建空库。H2 文件为 `platform/data/inspection-platform.mv.db`，本地 JDBC 配置使用 `IFEXISTS=TRUE`。地图与图片由 `INSPECTION_STORAGE_ROOT` 指向 `platform/storage/`。日志在 `platform/logs/` 和 `bridge/logs/`，启动记录在 `run/`。

### 本地演示

需要 JDK 17、Maven 3.9+、Node.js 和 npm。先启动后端，再启动 Web。

```bash
# 终端一：内存 H2、模拟机器人和模拟检测
cd backend
SPRING_PROFILES_ACTIVE=test mvn spring-boot:test-run
```

```bash
# 终端二：从仓库根目录启动 Web
cd frontend/web
npm ci
npm run dev
```

访问 [本地 Web](http://localhost:5173/)。Vite 默认代理到本机后端 8080，连接其他开发实例可设置 `INSPECTION_DEV_BACKEND`。

### 数据库与账号

- **内存 H2** 用于演示和自动化测试。重启会重新初始化。演示账号 `admin`、`dispatcher`、`viewer` 的默认密码均为 `Aa123456`。
- **文件型 H2** 适合保留本地数据。设置 `SPRING_DATASOURCE_URL=jdbc:h2:file:./data/inspection;MODE=MySQL;DATABASE_TO_LOWER=TRUE`，驱动 `org.h2.Driver`，用户名 `sa`，开发库密码可为空。
- **MySQL** 使用预先创建的数据库，复制 [application.example.yml](backend/src/main/resources/application.example.yml) 为本地 `application.yml`，设置 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD` 和 `JWT_SECRET`，运行 `mvn spring-boot:run`。
- 正式空库通过 `APP_BOOTSTRAP_ADMIN_USERNAME` 和 `APP_BOOTSTRAP_ADMIN_PASSWORD` 初始化首个管理员。其他账号由管理员创建。测试 profile 或显式启用 `APP_DEMO_ACCOUNTS_ENABLED=true` 时，后端启动会创建缺失的演示账号，并更新仍使用旧默认密码的预置账号。自定义密码会保留。
- H2 和 MySQL 共用 [Flyway 迁移](backend/src/main/resources/db/migration/)。V39 增加图片圈次和点序，V40 增加角色、菜单、权限和审计，并按原角色迁移账号。V41 移除独立权限页面及其入口授权，保留角色授权与审计记录。升级步骤见下方「服务器部署与回滚」。

## 巡检操作

1. 在「建图管理」保存或导入二维地图，选择可用地图资产。现场导航加载及定位按 ROSOrin 接入流程准备。
2. 在「路线规划」标注起点、巡检点及朝向，配置停留时间和需要的禁行区。每个点可设为**仅停留**、**拍照留档**或**拍照并识别**。识别点选择 AI 检测的检查点模板。
3. 保存草稿、校验，点击「发布版本」。正式路线使用 v3 文档，发布后生成不可变修订，模板中启用的检测项和告警规则随修订冻结。
4. 选修订和目标机器人，点「发起部署」。`READY_FOR_ROBOT` 表示 Bridge 已备好部署包。小车收到绑定该部署的 START 命令时，才检查车端缓存并按需下载。新版本按部署 ID 保存，正在运行的任务继续使用它绑定的版本。
5. 在「任务调度」创建任务并核对绑定的修订。启动方式取决于车端上报能力和平台配置。由现场操作员在地图、定位、导航和停机条件都确认后启动。任务状态以车端执行事件为准。
6. 从「任务详情」和「巡检记录 → 报告」查看计划动作、到达情况、原图、识别结果和告警。只有采集回执到达后才显示「已拍待传」，照片入库后显示「已回传」。重复巡检按执行、圈次和点序关联，报告可导出本次执行 CSV。

拍照并识别点的图片回传后，后端按发布时冻结的检测项发起识别，命中告警规则的结果进入告警中心。AI 检测页面也可使用本地或机器人图片做人工检测。人工补图和补发告警为后续功能。

## 账号与权限

「系统管理」提供用户管理、角色管理和菜单管理。请在「角色管理」中分配权限。管理员拥有全部已登记的功能权限。角色可分配多个，菜单和按钮读取服务端的有效权限，业务接口独立鉴权。机器人启动、工单流转和研判审批继续走各自的条件校验。

## 小程序

在微信开发者工具导入 `frontend/wechat-program`，使用项目 AppID 或测试号。启动后端后在仓库根目录运行 `npm run miniprogram:env`，默认访问 `http://localhost:8080/api/v1`。开发工具可临时关闭合法域名检查。独立演示时，先运行 `npm run mock:openapi`，再运行 `npm run miniprogram:env:mock`。账号和权限由管理端配置。

## 接口与设备联调

- REST 和权限以运行中的 `/swagger-ui.html`、`/v3/api-docs` 和仓库内的 [OpenAPI JSON](shared/generated/openapi.json) 为准。设备接口、状态、事件、重试和部署摘要见[共用设备协议](docs/protocol/robot-platform-v1.md)。
- `APP_ROBOT_MODE` 支持 `bridge`（实车）和 `simulation`（本地演示）。实车通过 HTTPS 向 Robot Bridge 发心跳、领任务和回传事件。Spring 的 `app.robot.bridge-robot-id-mappings` 对应业务设备 ID 与 Bridge 设备 ID。
- 实时地图、图片和现场作业使用 `app.robot.preview-robot-id`、`app.robot.preview-url` 和 `app.robot.operations-token`。局域网测试车的预览地址指向车端 HTTP 的 `/preview.jpg`；现场作业和设备上传使用各自的令牌。只读联调设备加入 Bridge 的 `BRIDGE_READ_ONLY_ROBOTS`。
- Bridge 启用 `BRIDGE_MAP_UPLOAD_ENABLED` 后接收地图，审核通过才可规划路线。启用 `BRIDGE_INSPECTION_IMAGE_UPLOAD_ENABLED` 后接收照片。Nginx、Bridge 和 Spring 的上传上限应匹配，示例为单张 20 MiB。采集事件到达后显示「已拍待传」，照片入库后显示「已回传」。按执行、圈次和点序核对照片及报告。
- 无运动联调依次核对登录、Bridge 健康检查、设备新心跳、部署包校验、照片入库和报告。地图加载、定位、导航和运动验收由现场操作员执行。

## 服务器部署与回滚

### 配置与发布

管理端沿用现场部署流程。以下路径、端口和服务名仅供参考。

1. 管理端环境变量由现场部署流程提供。Bridge 配置见 [.env.example](integration/robot-bridge/.env.example)，实际配置放在 `/etc/inspection-bridge/inspection-bridge.env`。配置文件使用服务账户可读的最小权限，真实凭据仅存放在现场。
2. 后端 jar 和 Web 的 `dist/` 放进对应的版本目录，通过 `/opt/inspection-platform/current` 切换发布版本。Bridge 按现场部署流程发布。
3. 使用 systemd 时，安装或更新单元后运行 `systemctl daemon-reload`。Nginx 配置检查通过后再重载。
4. Web、API 和 STOMP 走 HTTPS 443。车端设备 API 使用 HTTPS 8000 和 `/robot-api/`。Spring 通过 `ROBOT_BRIDGE_BASE_URL=http://127.0.0.1:8001` 访问 Bridge 管理面；8080 和 8001 保持回环监听。公网访问 `/bridge/v1/health` 应返回 404。私有 CA 通过车端 `INSPECTION_CLOUD_CA_FILE` 配置。
5. Bridge 的 `BRIDGE_API_TOKEN` 与 Spring 的 `ROBOT_BRIDGE_ADMIN_TOKEN` 配对，Bridge 的 `PLATFORM_BEARER_TOKEN` 与 Spring 的 `ROBOT_BRIDGE_PLATFORM_TOKEN` 配对。设备 API 使用 `ROBOT_AUTH_TOKENS_JSON` 配置的设备令牌。

### 备份、健康检查与回滚

升级前记录当前发布版本和 Flyway 版本，备份 Nginx、systemd、环境文件与业务库。文件型 H2 停服务后备份，MySQL 一致性导出业务库及 `flyway_schema_history`。Bridge 使用 SQLite 一致性备份，并保留配套的 `/var/lib/inspection-bridge/storage/deployments`。

```bash
curl -fsS http://127.0.0.1:8080/api/v1/health
curl -fsS https://inspection.example.com/api/v1/health
sudo systemctl status inspection-platform-backend inspection-bridge --no-pager
sudo journalctl -u inspection-platform-backend -u inspection-bridge -n 200 --no-pager
```

回滚时停止受影响的服务，保留现场数据，核对旧版本和数据库迁移的兼容性。恢复旧发布链接、配置和必要的备份后，重新加载 systemd 并检查 Nginx 语法，复核健康接口、登录、设备心跳及历史记录。

## 检测服务

模型服务器需具备相匹配的 GPU、驱动和模型运行时。从 `ai-services/` 构建 [Dockerfile](ai-services/locate-anything-service/Dockerfile)。默认基础镜像为 `locateanything:3b-c32291c-cuda13`，可用 `MODEL_RUNTIME_IMAGE` 构建参数替换。容器复用只读模型权重，并把标注图写到独立卷。

```bash
cd ai-services
docker build -f locate-anything-service/Dockerfile -t ipi-locate-anything:cuda13 .
docker run -d --name ipi-locate-anything --restart unless-stopped --gpus all --network host \
  --mount type=bind,src=/path/to/LocateAnything-3B,dst=/models/locate-anything,readonly \
  --mount type=volume,src=ipi-locate-anything-annotated,dst=/var/lib/locate-anything/annotated \
  ipi-locate-anything:cuda13
curl -fsS http://127.0.0.1:9001/ready
```

后端通过 `app.model.mode=http` 连接模型服务，配置 `app.model.locate-anything.base-url` 和可供模型服务器访问的 `APP_MODEL_LOCATE_ANYTHING_INPUT_FILE_BASE_URL`。分开部署时，确保平台可调用检测服务、模型服务可回取原图。验收时确认 `/ready` 的 `ready: true`，再验证原图、标注图和检测结果。

## 验证与生成物

| 检查 | 命令 |
| --- | --- |
| 后端 | `cd backend && mvn test` |
| Web | `cd frontend/web && npm run build && npm test` |
| 小程序与 OpenAPI | 仓库根目录运行 `npm run codegen:check` |
| Robot Bridge | 在安装 [requirements.txt](integration/robot-bridge/requirements.txt) 的环境执行 `cd integration/robot-bridge && python3 smoke.py` |
| 更新生成物 | `npm run codegen` 或 `npm run api:export-and-generate` |
| 核对交付包中的设备协议（可选） | 见[协议维护与发布检查](docs/protocol/robot-platform-v1.md#17-协议维护与发布检查) |
