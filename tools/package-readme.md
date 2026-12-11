# PixGo（English below）

PixGo 是一个本机运行的小工具：从 Pixiv / Lolicon 拉图、按标签筛选、缓存图片与动图，全部数据放在本地 JSON 文件里。
免安装便携版，Windows 10/11 64 位，双击即可用。

## 快速开始

1. 把整个 `PixGo` 文件夹放到任意位置（U 盘也行），路径里尽量别有特殊字符。
2. 双击 `PixGo.exe`：会先弹出一个命令行窗口检查更新（没有配置更新源就直接跳过），约 2 秒后浏览器自动打开 <http://127.0.0.1:8080/>
3. 退出：命令行窗口里按 Ctrl+C，或右键托盘图标 → 退出。（关掉浏览器标签不会停服务）

命令行窗口是程序的运行入口和日志出口，最小化即可，不要直接叉掉——叉掉就等于退出程序。

## 不用装什么

- Java：运行时已经内置在 `runtime\` 里，不需要另装 JDK。
- 数据库：没有 MySQL，所有数据都是 `data\` 下的 JSON 文件。
- API Key：图片接口固定为 <https://api.lolicon.app/setu/v2>，开箱即用。

## 目录结构

```
PixGo\
  PixGo.exe              双击这个
  README.md              本说明
  update.properties      自动更新配置（repo=owner/repo，留空则跳过检查）
  downloads\              「拉取并下载」保存的原图（按批次分文件夹，不再打 zip）
  app\                    程序本体（jar 与启动配置）
  runtime\                内置 Java 运行时
  data\                   数据目录（拷走它 = 连配置和记录一起带走）
    store\settings.json   设置：关键词、标签、分级、动图、代理、pixiv Cookie
    store\state.json      已推送记录、失效作品黑名单、拉图历史
    store\tags.json       标签树
    cache\                图片与 GIF 缓存
    logs\pixgo.log        运行日志（出问题先看这个）
```

想换数据位置：在 `app\PixGo.cfg` 的 `[JavaOptions]` 下加一行 `java-options=-Dpixgo.data-dir=D:\PixGoData`。
下载目录跟着 exe 走（`PixGo\downloads`），不跟数据目录走。

## 版本与自动更新

- 当前版本在启动时打印在命令行窗口第一行，界面「设置」页也会显示；后端 `/api/health` 的 `version` 字段同源。
- 启动时如果 `update.properties` 里配了 `repo=`，会去 GitHub 查最新 release：
  - 有更新：显示新版本号与更新包名，按 `Y` 下载并替换文件后自动重启，按 `N`（或直接回车）用当前版本启动。
  - 没有更新 / 查不到 / 没配置：直接启动。
- 更新包约定：release 资产名里带 `win64` 的 zip（`PixGo-<版本号>-win64.zip`），解压后是 `PixGo` 文件夹。
- 更新只覆盖程序文件，`data\`、`downloads\`、`update.properties` 不会被删。

## 常见问题

- 双击没反应 / 一闪而过：看 `data\logs\pixgo.log`，确认 8080 端口没被占用。
- 提示端口被占用：PixGo 可能已经在跑，直接打开 <http://127.0.0.1:8080/>；想换端口就在 `app\PixGo.cfg` 里加 `java-options=-Dserver.port=8090`。
- 杀毒软件报警：未签名的小体积 exe 常被误判，加入信任即可。
- 图片加载不出来：设置 → 网络 里填 HTTP 代理（访问 pixiv 需要代理）。

---

# PixGo (English)

PixGo is a small local web app: it fetches illustrations from Pixiv / Lolicon, filters them by tags, and caches images and GIFs. All state lives in plain JSON files on your disk. This is a portable Windows 10/11 x64 build — unzip and double-click, nothing to install.

## Quick start

1. Put the whole `PixGo` folder anywhere you like (a USB stick works), avoiding exotic characters in the path.
2. Double-click `PixGo.exe`. A console window opens first to check for updates (skipped when no update source is configured), then your browser opens <http://127.0.0.1:8080/> after about two seconds.
3. Quit: press Ctrl+C in the console window, or right-click the tray icon → Quit. Closing the browser tab does not stop the server.

The console window is the app's entry point and log outlet — minimize it instead of closing it; closing it exits the app.

## Nothing else to install

- Java: the runtime is bundled in `runtime\`; no JDK needed.
- Database: no MySQL — everything is JSON under `data\`.
- API key: the image API is fixed to <https://api.lolicon.app/setu/v2>, works out of the box.

## Layout

```
PixGo\
  PixGo.exe              double-click this
  README.md              this file
  update.properties      updater config (repo=owner/repo; empty = skip update check)
  downloads\              originals saved by "fetch and download" (one folder per batch, no zip)
  app\                    the application itself (jar + launcher config)
  runtime\                bundled Java runtime
  data\                   data directory (copy it to carry settings + history along)
    store\settings.json   settings: keywords, tags, ratings, GIF options, proxy, Pixiv cookie
    store\state.json      seen items, dead-artwork blacklist, fetch history
    store\tags.json       tag tree
    cache\                image and GIF cache
    logs\pixgo.log        runtime log (check this first when something breaks)
```

To move the data directory, add `java-options=-Dpixgo.data-dir=D:\PixGoData` under `[JavaOptions]` in `app\PixGo.cfg`. The download folder follows the exe (`PixGo\downloads`), not the data directory.

## Version and updates

- The current version is printed on the first line of the console at startup and shown on the Settings page; the backend `/api/health` exposes the same `version` field.
- On startup, if `update.properties` has a `repo=`, PixGo asks GitHub for the latest release:
  - Update available: it shows the new version and asset name. Press `Y` to download, replace the program files and restart; press `N` (or Enter) to start the current version.
  - No update / unreachable / not configured: it starts right away.
- Release asset convention: a zip whose name contains `win64` (`PixGo-<version>-win64.zip`) that unpacks to a `PixGo` folder.
- Updates only overwrite program files; `data\`, `downloads\` and `update.properties` are kept.

## Troubleshooting

- Nothing happens / window flashes: check `data\logs\pixgo.log` and make sure port 8080 is free.
- "Port in use": PixGo may already be running — open <http://127.0.0.1:8080/>; to change the port, add `java-options=-Dserver.port=8090` to `app\PixGo.cfg`.
- Antivirus warning: small unsigned exes are often flagged; add it to your trusted list.
- Images fail to load: set an HTTP proxy under Settings → Network (Pixiv needs one in some regions).

## License / 许可证

MIT © 2026 Dkeli08xy — free to use, modify and redistribute; keep the copyright and license notice.
MIT 许可，可自由使用、修改、再分发，保留版权与许可声明即可。
Downloaded works belong to their original authors; please respect pixiv's terms and the artists' wishes.
下载到的作品版权归原作者，转载/二创请遵守 pixiv 条款与作者意愿。
