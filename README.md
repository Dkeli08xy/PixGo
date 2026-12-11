# PixGo · Pixiv 来张图（便携版）

Spring Boot 后端 + Vue 3 前端的 Pixiv 拉图工具，打包成 **免安装的 Windows 文件夹**：双击 `PixGo.exe` 起服务并自动打开浏览器，不用装 Java、不用 MySQL、不用填 API Key。

- **后端**：Spring Boot 4.0.6，接口地址固定为 `https://api.lolicon.app/setu/v2`（无需 Key），pixiv 原生搜索作为补充来源。
- **前端**：Vue 3 + Vite + Element Plus，构建产物直接打进 jar 的 `static/`，由后端同端口提供。
- **存储**：全部落在 `data/store/*.json`，没有数据库。

```
D:\WorkSpace\pixgo
├─ pixgoBackend/        Spring Boot 后端（8080）
│  ├─ src/main/java/com/example/pixgobackend/
│  │  ├─ common/        ApiResponse / BizException / 全局异常处理
│  │  ├─ config/        WebConfig(CORS) / AppPaths(数据目录) / JsonStore(JSON 读写)
│  │  ├─ startup/       DesktopIntegration(自动开浏览器 + 托盘退出)
│  │  ├─ net/           HttpFetcher(带代理的 HttpClient) / ImageMirrors(图床候选链)
│  │  │                 ImageService(取图核心：磁盘缓存 + single-flight)
│  │  ├─ pixiv/         RatingService / PixivItem / LoliconClient / PixivClient
│  │  │                 Tags / StateRepository / UgoiraService
│  │  ├─ fetch/         FetchRequest / FetchService（拉图编排）
│  │  ├─ download/      DownloadService / DownloadController
│  │  ├─ tag/           TagTree(拼音/罗马字打分) / TagTreeService / TagController
│  │  ├─ setting/       SettingsEntity / SettingsDto / SettingsService
│  │  └─ web/           FetchController / ImageProxyController / GifController
│  │                    SettingsController / HealthController / SpaController
│  ├─ src/main/resources/{application.properties, pinyin.txt, kana.txt, static/(前端构建产物)}
│  └─ target/pixgo-backend-1.0.0.jar
├─ pixgoFountend/       Vue 3 前端（开发端口 15173）
├─ tools/build-portable.ps1   一键打包脚本
├─ 打包.cmd                    双击打包
└─ dist/PixGo/                 便携版成品（PixGo.exe + runtime/ + app/）
```

## 便携版怎么用

```
dist/PixGo/
├─ PixGo.exe          双击启动：先命令行检查更新，再自动打开 http://127.0.0.1:8080/
├─ README.md          给最终用户看的中英文说明
├─ update.properties  自动更新配置（repo=owner/repo，留空 = 跳过检查）
├─ app/               后端 jar + PixGo.cfg（JVM 参数、端口）
├─ runtime/           内置 Java 运行时（jlink 精简，约 44 MB）
├─ downloads/         「拉取并下载」的批次目录（不再打 zip）
└─ data/              首次启动自动创建：store/(JSON) cache/(图片) logs/(日志)
```

- 退出：命令行窗口 Ctrl+C，或托盘图标右键 → 退出（关浏览器标签不会停服务）。
- 整个文件夹可以随便拷（U 盘、另一台同架构的 Windows 都行），`data/` 跟着走。
- 数据目录的定位顺序：`-Dpixgo.data-dir=...` → 空则取 exe 同级 `data/`（靠 `jpackage.app-path`）→ 兜底 `./data`。下载目录固定是 exe 同级 `downloads/`。
- 想让命令行窗口看得见日志又能被托盘退出：启动用 `--win-console`（已固化进打包脚本），窗口最小化即可，叉掉等于退出程序。
- 想换端口：编辑 `app/PixGo.cfg`，在 `[JavaOptions]` 下加 `java-options=-Dserver.port=8090`。
- 排查看 `data/logs/pixgo.log`；启动失败会弹窗并给出日志路径。

## 打包（改完代码重新出包）

```powershell
# 双击仓库根的 打包.cmd，或手动执行：
powershell -ExecutionPolicy Bypass -File tools\build-portable.ps1
```

脚本做五步：版本号从 `pixgoBackend/pom.xml` 读（唯一来源，构建时过滤进 `version.properties`）。

1. `pixgoFountend`：`npm run build`（需先 `npm install`）。
2. 把 `dist/*` 覆盖到 `pixgoBackend/src/main/resources/static/`，`mvnw -DskipTests package` 打出可执行 jar。
3. `jlink` 精简运行时（`java.base,java.desktop,java.net.http,jdk.crypto.ec,jdk.unsupported,...` 共 14 个模块）。
4. `jpackage --type app-image --win-console` 生成 `dist/PixGo/`，并塞进 `README.md`、`update.properties`。
5. 压成 `dist/PixGo-<版本号>-win64.zip`（发布到 GitHub 的就是这个文件）。

> jpackage 的 `--main-class` 必须是 `org.springframework.boot.loader.launch.JarLauncher`：Spring Boot 的 fat jar 把业务类放在 `BOOT-INF/classes`，直接写应用主类启动器会抛 `ClassNotFoundException`。

## 版本与自动更新

- 版本号唯一来源：`pixgoBackend/pom.xml` 的 `<version>` → Maven 过滤进 `version.properties` → `PixgoVersion`。
  命令行第一行、界面「设置」页、`/api/health` 的 `version` 都是同一个值。
- 启动流程：`PixgoBackendApplication.main` 先打印版本 → `UpdateChecker` 读 exe 同级 `update.properties` 的 `repo=` → 查 `https://api.github.com/repos/<repo>/releases/latest`：
  - 比当前版本新：命令行提示 `Y` / `N`（回车视为 N）。`Y` 下载 release 里的 zip（优先名字带 `win64` 的），
    解到临时目录后由一个 `cmd` 脚本等本进程退出，用 `robocopy /E` 覆盖程序文件并重启；
    `data/`、`downloads/`、`update.properties` 不会被覆盖或删除。
  - 没更新 / 查不到 / 没配置 `repo=`：直接启动。
- 仓库没配 `repo=` 也能用：只是跳过检查，启动流程不受影响。
- 挑更新包时会优先 Windows 的资产（名字带 `win64` / `windows` / `win32`），再排除 macOS、Linux 的包。
- 国内访问 GitHub 慢或不通时，可以给更新检查换 API 源：在 `app/PixGo.cfg` 的 `[JavaOptions]` 里加一行
  `java-options=-Dpixgo.update.api=https://<镜像地址>`（下载地址仍以 release 里给的 `browser_download_url` 为准）。
- 下载失败（网络中断、资产被墙等）只打印原因并继续启动，不会把程序留在半更新状态。

## 发到 GitHub

仓库：<https://github.com/Dkeli08xy/PixGo>（`main` 分支，`tools/update.properties` 里 `repo=Dkeli08xy/PixGo`）。

- 提交的只有源码和打包脚本：`.gitignore` 已排除 `build/`、`dist/`、`data/`、`node_modules/`、
  `pixgoBackend/src/main/resources/static/`（前端产物由构建时生成）、旧 MySQL 备份 `pixgo.rar` / `pixgodatabase.sql`。
- 打 tag 即出包：`.github/workflows/release.yml` 在 `v*` tag 上用 windows-latest 跑 `tools/build-portable.ps1`，
  把 `dist/PixGo-*-win64.zip` 作为 release 资产上传。所以发版只要：

  ```bash
  # 先改 pixgoBackend/pom.xml 的 <version>，提交后
  git commit -am "release: v1.0.1" && git tag v1.0.1 && git push && git push --tags
  ```

- 已经装好的用户下次启动就会看到「发现新版本」，按 Y 自动下载替换。所以 `version.properties`
  和 release 资产名必须来自同一个 pom `<version>`——不要手工改 tag 名之外的地方。
- 手动触发：仓库 Actions 页面选 `release` → Run workflow（只上传 artifact，不建 release）。

## 开发模式

```bash
# 后端（8080），开发时也可以直接 java -jar
cd pixgoBackend && ./mvnw -q package -DskipTests && java -jar target/pixgo-backend-1.0.0.jar

# 前端（15173），/api 代理到 8080
cd pixgoFountend && npm install && npm run dev
```

打开 <http://127.0.0.1:15173>。

`pixgoBackend/src/main/resources/application.properties`：

```properties
server.port=8080
pixgo.data-dir=            # 留空 = 跟着 exe / 工作目录走
pixgo.open-browser=true    # 启动后自动开浏览器
pixgo.tray=true            # 托盘图标（退出入口）
spring.main.headless=false # 桌面能力（浏览器 / 托盘）
```

> **Maven 固定在 3.9.6**（`pixgoBackend/.mvn/wrapper/maven-wrapper.properties`）。IntelliJ IDEA 2024.1.x 自带的 Maven 服务端与 3.10.0 不兼容，导入时会抛 `[Guice/MissingImplementation]`，整个模块一片红（命令行构建不受影响）。若 IDEA 里还红：右侧 Maven 面板 Reload，必要时 Invalidate Caches → Just Restart。

## 数据文件

| 文件 | 内容 |
| --- | --- |
| `data/store/settings.json` | 关键词、标签、一次拉图数量、分级、AI/动图开关、GIF 参数、代理、pixiv Cookie、ugoira 元信息模板 |
| `data/store/state.json` | 已推送 pid（去重）、失效 pid 黑名单（带过期时间）、拉图历史（保留最近 200 条） |
| `data/store/tags.json` | 标签树 `{tag, uses, source}`，启动时从设置与历史播种 |
| `data/cache/img/`、`data/cache/gif/` | 图片 7 天缓存、合成后的 GIF 缓存 |
| `downloads/` | 「拉取并下载」的批次目录（在 exe 同级，不在 data 里；不打包 zip） |

写入走 `tmp + 原子 rename`，进程被杀不会留下半个 JSON；文件损坏时按默认值重建并在 `/api/health` 的 `dbError` 里报出来。

## 前端能配什么

| 位置 | 配置项 | 说明 |
| --- | --- | --- |
| 设置 · 拉图默认值 | 一次拉取数量 | 1–20（内置接口上限，超过会被限流） |
| | 年龄分级 | 全年龄 / R-18 / R-18G，多选；只返回勾选的档位 |
| | AI 图 | 保留 / 排除（`excludeAI`） |
| | 动图 | 是否拉动图（`includeGif`）、是否「只要动图」（`gifOnly`） |
| | 去重 | `avoidSeen`：跳过已推送过的 pid |
| 设置 · 关键词 | 关键词列表 | 模糊搜索，和「标签」互相独立 |
| 设置 · 标签 | 标签列表 | 最多 8 个，多个标签是「同时包含」（AND）；画廊没填标签时从设置里随机挑一个 |
| 设置 · 标签 / 画廊输入框 | 输入提示 | 先查本地标签树，再打 `/api/tags/suggest`；支持中文片段（初）、全拼（chu）、拼音缩写（cy）、假名罗马字（ツイ/tsui）与日语读音（ha → 初音ミク）。库里没有的词显示「＋ 新建」 |
| 设置 · 动图 | 合成宽度 / 帧延迟 / 元信息模板 | GIF 最大宽度 160–1920、默认帧延迟 20–1000ms |
| 设置 · 网络 | HTTP 代理 / pixiv Cookie | 访问 pixiv.net 需要代理（只支持 http://，不支持 socks5） |
| 画廊 | 单次覆盖 | 标签、关键词、数量、分级、AI、动图都能在拉图前临时改，不写回设置 |
| 画廊 | 拉取 / 拉取并下载 | 「拉取」只显示；「拉取并下载」存进 `data/downloads/<时间>-<标签>/` 并给 ZIP |

数据源策略固定为 `auto`（先内置接口，失败换 pixiv），界面上不再暴露，也没有 API Key / 接口地址配置。

## 后端接口

| 方法 | 路径 | 作用 |
| --- | --- | --- |
| GET | `/api/health`（`?probe=1` 时探测） | 服务/本地存储/图床与 pixiv 连通性（`db`=`schemaReady`=JSON 存储状态） |
| GET/PUT | `/api/settings` | 读/写全部设置 |
| POST | `/api/fetch` | 拉图：`{tags,keyword,count,ratings,excludeAI,includeGif,gifOnly,avoidSeen}` 全部可空，空则用设置值 |
| GET/DELETE | `/api/history` | 拉图历史 / 清空 |
| GET | `/api/state` | 已推送、失效图片数量 |
| POST | `/api/seen/reset` | 清空去重记录 |
| POST | `/api/dead/purge` | 清理已过期的失效记录 |
| GET | `/api/img?u=&pid=&p=` | 图片代理（带 Referer、磁盘缓存、多图床回退） |
| GET | `/api/gif/{pid}?w=&d=` | ugoira → GIF（磁盘缓存） |
| GET | `/api/gif/{pid}/meta` | 只看 ugoira 元信息 |
| POST | `/api/download` | 批量下载：`{label,items:[...]}`，最多 50 张，返回目录 / 文件 / ZIP 名 |
| GET | `/api/download/file?name=&inline=` | 取某批的 ZIP 或单张图 |
| GET | `/api/download/batches?limit=10` | 最近的下载批次 |
| GET | `/api/tags` | 标签树全量（`{tags:[{tag,uses,source}],total}`） |
| GET | `/api/tags/suggest?q=&limit=12` | 输入提示（精确 100 / 前缀 85 / 包含 70 / 分词 60·50 排序） |
| POST | `/api/tags` | 加标签：`{tag}` 或 `{tags:[...]}` |
| DELETE | `/api/tags?tag=` | 删除标签 |

统一响应体：`{"code":0,"message":"ok","data":...}`，出错时 `code` 为 400/500 并带中文 `message`。`/`、`/gallery`、`/settings` 都转发到 `index.html`（前端 history 路由刷新不 404）。

## 设计和取舍

- **分级**：`RatingService` 先用 `xRestrict` 定底档（1→R-18，2→R-18G），再用标签往上顶（`r-18g|guro|リョナ|グロ|猎奇` → R-18G，`r-18|成人向|エロ` → R-18），取最大值；只有勾选的档位才返回。
- **图床回退**：`ImageMirrors` 维护 `pixiv.re / i.pixiv.re / i.pixiv.cat / i.pixiv.nl` 候选链，启动时探测一次、失败按 120 秒拉黑，全部失败才报错，错误信息里带上试过的 host。
- **只走 HTTP/1.1**：`HttpFetcher` 锁死 `HTTP_1_1`。默认 HTTP/2（ALPN）会被 `i.pixiv.re` 这类反代直接 RST_STREAM，表现为同一张图 curl 3 秒能拿到、程序里一直转圈。
- **图片统一走 `/api/img`**：`i.pximg.net` 校验 Referer，前端直连会被拦；后端带 `Referer: https://www.pixiv.net/` 下载并按 URL 的 SHA-1 落盘缓存（7 天）。
- **限流**：lolicon 单次最多 20 条，连续请求会 429。`FetchService` 用 1100ms 最小调用间隔串行化，并做 3 次退避重试。
- **动图**：pixiv 的 ugoira 是 zip 帧序列 + 每帧 delay。`UgoiraService` 下载 zip、按 `frames` 顺序解码、按 `gifMaxWidth` 缩放后用 ImageIO 写成循环 GIF，按 `{pid}_w{宽}_d{延迟}.gif` 缓存。**元信息接口在 pixiv.net 上，大陆必须配代理。**
- **标签与关键词分开**：`tags` 对应内置接口的 `tag=`（精确），`keyword` 对应 `keyword=`（模糊）。lolicon 对重复的 `tag=a&tag=b` 是 AND 语义，所以每个标签各发一个 `tag=`；pixiv 原生搜索只吃一个词（取第一个标签），返回后再用 `Tags.hasAll` 二次过滤。标签最多 8 个、每个 60 字。
- **下载**：`POST /api/download` 写进 `data/downloads/<yyyyMMdd-HHmmss>-<标签>/`，文件名 `{pid}_p{页}.{ext}`，动图存 GIF，另写 `manifest.json` 再打 ZIP；4 线程并发、单张 150 秒超时。
- **去重**：`state.json` 的 `seen` 记已推送 pid，`dead` 记取不到的 pid（默认 24 小时后自动解除）。
- **取图顺序**：① lolicon 给的 `_master1200` 日期路径（几百 KB，最快）→ ② 图床的 `{pid}.png`（原图）→ ③ 换 host 重试。第一个候选 25 秒，其余 20 秒、最多 4 个。
- **失败判定**：只有超时/连不上才拉黑 host（120 秒）；单个作品 404 不拉黑 host，而是把这个 pid 记成失效 24 小时。
- **并发合并**：同一张图的并发请求只打一次图床（single-flight）。
- **标签树**：`tags.json` 收所有见过的标签。播种时机是启动时（用设置里的 tags/keywords 和拉图历史），增量时机是每次拉图结束（结果的标签记 `image`，本次查询的词记 `tag`/`keyword`，`uses` 累加）。匹配全在内存：`TagTree` 给每个标签预生成 keys（归一化串 / 罗马字 / 全拼 / 拼音缩写）和 tokens，查询现算分。拼音来自 `pinyin.txt`（26775 字），日语读音来自 `kana.txt`（23610 字），假名走内置罗马字表。`/api/tags` 30 秒缓存。
- **移动端**：`@media` 断点做响应式，1200px 工具栏两列、820px 单列，瀑布流 4→3→2→1 列；触屏常显「下载 / 原页」，大图预览全屏。

## 已知限制

1. `pixiv.net` 直连不通，动图（ugoira）与 pixiv 原生搜索必须在设置里填代理；内置接口 lolicon 不需要代理。
2. 内置接口基本不返回 ugoira，动图优先走 pixiv 原生搜索。
3. 图片首次取用受图床影响：冷请求单张约 4–5 秒，一屏 10 张约 20–30 秒出全；第二次走磁盘缓存 0.01 秒。
4. 取图只在 `pixiv.re / i.pixiv.re / i.pixiv.cat / i.pixiv.nl` 之间回退，直连 `i.pximg.net` 需要代理；反代全挂时会把 pid 记成失效 24 小时。
5. 内置接口不返回收藏数，列表里没有热度信息。
6. 输入提示的读音是逐字拼的：`ha` 能命中「初音ミク」（初→はつ），`hatsune` 这种词内连写命不中，因为多音字没有词级注音。
7. 便携包未做代码签名，Windows SmartScreen / 杀软可能提示，需要手动允许。

## 许可证

[MIT](LICENSE) © 2026 Dkeli08xy

随意使用、修改、再分发，保留版权与许可声明即可。PixGo 只做「下载你已经能看到的作品」这件事：
抓到的图版权归原作者，转载/二创请遵守 pixiv 的使用条款与作者意愿。
