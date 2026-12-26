# TVBox / OK影视 配置文件

OK影视、TVBox 配置文件。所有资源均来自于各路大神无私分享，如有侵权，请联系删除。

## 免责声明

所有以任何方式查看本仓库内容的人、或直接或间接使用本仓库内容的使用者都应仔细阅读此声明。本仓库管理者保留随时更改或补充此免责声明的权利。一旦使用、复制、修改了本仓库内容，则视为您已接受此免责声明。

本仓库管理者不能保证本仓库内容的合法性、准确性、完整性和有效性，请根据情况自行判断。本仓库内容，仅用于测试和学习研究，禁止用于商业用途，不得将其用于违反国家、地区、组织等的法律法规或相关规定的其他用途，禁止任何公众号、自媒体进行任何形式的转载、发布，请不要在中华人民共和国境内使用本仓库内容，否则后果自负。

本仓库内容中涉及的第三方硬件、软件等，与本仓库内容没有任何直接或间接的关系。本仓库内容仅对部署和使用过程进行客观描述，不代表支持使用任何第三方硬件、软件。使用任何第三方硬件、软件，所造成的一切后果由使用的个人或组织承担，与本仓库内容无关。

所有直接或间接使用本仓库内容的个人和组织，应 24 小时内完成学习和研究，并及时删除本仓库内容。如对本仓库内容的功能有需求，应自行开发相关功能。所有基于本仓库内容的源代码，进行的任何修改，为其他个人或组织的自发行为，与本仓库内容没有任何直接或间接的关系，所造成的一切后果亦与本仓库内容和本仓库管理者无关。

## 配置文件

| 配置 | 说明 |
| --- | --- |
| `dianshi.json` | 自用电视配置，点播 + 直播 |
| `jsm.json` | 家庭电视配置，`js.json` + `0826.json` 合集，电视端推荐 |
| `js.json` | drpy(js) 源，含 YouTube 直播 |
| `0821.json` | 大而全配置，含多条点播源、直播线路和解析 |
| `0825.json` | 小而精配置，部分源需要替换成自己的代理地址 |
| `0826.json` | 饭太硬 jar 包和配置 |
| `0827.json` | FongMi 风格 jar 包和配置 |
| `367.json` | 摸鱼儿配置 |
| `fty.json` | 饭太硬接口 |
| `XYQ.json` | 香雅情源 |

订阅示例：

- `https://raw.githubusercontent.com/qist/tvbox/master/jsm.json`
- `https://qist.wyfc.qzz.io/jsm.json`（Cloudflare Pages 构建）

GitHub 加速前缀可选：`https://github.moeyy.xyz`、`https://mirror.ghproxy.com/`、`https://gh-proxy.com/`、`https://ghproxy.net/`。

## 客户端

1. OK影视：<https://github.com/FongMi/Release>，支持直播多线路、自动换源、直播倍速、手机投屏。
2. TVBoxOSC：<https://github.com/o0HalfLife0o/TVBoxOSC>，支持直播回放。
3. takagen99：<https://github.com/takagen99/Box>，支持直播回放，界面美观。
4. 皮皮虾：<https://t.me/pipixiawerun>，支持直播回放、弹幕。
5. 手机版 TVBoxOS：<https://github.com/XiaoRanLiu3119/TVBoxOS-Mobile>，竖屏。

## 网盘授权配置

选择《配置 | 中心》进行配置。

特别警告：据传阿里要求使用者不得使用多线程加速方式使用阿里云盘资源，若并发连接数超过 10 有可能导致被限制访问或封禁帐号，所以线程限制设置超过 10 所需承担的风险请使用者自行斟酌。

特别警告 2：迅雷云盘限制极为严格，不要尝试单 token 多用户异地使用，或多线程使用，随时可能封号。

可以透过配置中的“网盘及弹幕配置”视频源快捷获取 32 位 token 及 opentoken。在“网盘及弹幕配置”中扫过任何一个 OpenToken 后，会自动激活“转存原画”功能。

提示：如果遇到极速 GO 原画反复快速报错，不一定是被封号，可尝试杀掉播放器重启，或重启整个播放设备解决。

提示 2：如果遇到“转存原画”速度被限制在 2M 左右，请尝试在阿里云盘 APP 里退出登录，重新登录，然后删除播放设备 SD 卡的 TV 目录。

## 常见问题

1. 旧版 TVBoxOSC / TVBox / 影视仓提示「md5 缓存失效 / jar err」：这是 TVBoxOSC ≤ 20260914 版本的 ProtectedInitJar 误判（把带 killProcess 的 jar 当作受保护壳，转去 DexNative 加载，而 jar 里没有 DexNative 类），与本仓库 jar 无关，换任何版本的 jar 都一样。升级 TVBoxOSC 到 20261111 或更新的 release 即可正常加载；OK影视 / FongMi 5.x 不受影响。
2. 一定要给 App 存储权限，否则认证信息会丢失、无法写盘。
3. 部分源依赖网络环境，无法访问时请自行配置代理或更换网络；不同客户端对代理的支持不同，部分源只能通过系统代理或 VPN 生效。
4. Python 源需要客户端自带 Python 运行时；JS 源需要客户端支持 QuickJS/JS 运行时。

## new tvbox Android TV / 手机 APK（`android/`）

主交付物为原生 Android APK（`newtvbox-tv.apk`，v1.0.1，包名 `com.tvbox.newtvbox`，`minSdk 21 / targetSdk 33`），同时声明 `LAUNCHER` 与 `LEANBACK_LAUNCHER`，触屏与遥控器均非必需，TV 与手机通用。无第三方依赖，可离线编译：`ANDROID_SDK_ROOT=<sdk> bash android/build.sh <输出.apk>`。

> **空壳声明**：本 APK 不内置任何第三方配置文件、数据源名单、片库或片名示例，也不预置任何站点白名单；仅提供筛选、数据源定制与严格搜索能力，所有配置由用户自行添加，以避免侵权风险。

- **电影/电视筛选**：类型（genre）多选且**取交集**，叠加 `全部 / 6+ / 7+ / 8+ / 9+` 评分下限，实时显示交集与命中数。
- **数据源定制（自动 + 用户指定）**：左栏默认仅展示 8 个常用精选源（★ 用户指定 / ☆ 自动推荐），自动屏蔽无意义/非点播源，其余折叠到「更多数据源」「已屏蔽/失效」；用户可在设置中填写**自定义精选名单**（源名称或 key，逗号/空格分隔，优先于自动规则），并可调精选数量（4/6/8/10/12）或一键「恢复自动」；左栏行与「设置 → 左栏数据源显示定制」双向同步（常用 / 显示 / 屏蔽 / 已绑定四态 + 自动过滤总开关），按配置地址独立持久化；遥控器方向键导航并保留焦点。
- **网盘/需绑定账号源自动诊断**：按名称与 `api` 自动识别网盘、云盘、盘搜、磁力、种子、需授权类源（通用类别词，不含具体站点名单），单独归入「需绑定/可能失效」分组并给出原因，默认不参与精选；确认已绑账号后点「绑定/已绑定」即可解除失效判定并正常显示，也可关闭自动识别。手动屏蔽始终最高优先。
- **搜索片名严格模式**（默认开启）：归一化后完全一致或严格子集才显示，可一键切模糊对照。
- **用户自行添加配置接口（核心保留能力）**：设置中填入你自己的 TVBox 配置 JSON 地址（http/https）点「加载地址」，或「导入本地」选择配置文件；可选填入标准苹果 CMS VOD JSON 接口（`?ac=detail&wd=` / `?ac=list`）或「导入片库JSON」获取片单；「清空配置」可随时回到空壳状态。偏好按配置地址独立持久化。

> 说明：私有源的抓取与播放依赖对应客户端 spider 运行时，本 APK 负责用户配置解析、精选数据源定制、交集筛选与严格搜索。核心逻辑 `android/src/com/tvbox/newtvbox/FilterEngine.java` 与 `web/filter-engine.js` 一致（网页端内置演示配置仅用于本地功能演示，不打包进 APK）。

## new tvbox 网页端 · 定制筛选版（`web/`）

可直接打开 `web/index.html`，或启动本地服务：`python3 -m http.server 8765` 后访问 `http://localhost:8765/web/index.html`。顶部「接口配置地址」可填入饭太硬 `fty.json` 等 TVBox 配置地址（内置 `../fty.json` 快捷按钮），自动读取 `sites` 生成左栏数据源。

三项界面功能改动：

1. **电影筛选 / 电视筛选**：`类型（genre）` 改为多选且**取交集**（所选类型必须同时满足）；新增**评分区间** `全部 / 6+ / 7+ / 8+ / 9+` 下限筛选，可与多选类型叠加，界面实时显示命中数与交集说明。
2. **数据源定制（精选优先，不再全量铺开）**：加载配置时自动把「配置/直播/音乐/短视/短剧/教育/广告/推送」等非点播源与「需绑定账号的网盘/磁力/盘搜」源分别屏蔽，左栏**默认只展示 8 个常用精选源**（`FEATURED_KEYS` 白名单 + 名称启发式）；其余折叠在「更多数据源」「需绑定/可能失效」「已屏蔽/失效」，按需展开。每行支持 ★ 用户指定精选、绑定/已绑定、显示/屏蔽；设置页提供「自定义精选名单」「精选数量」「恢复自动」及「常用 / 显示 / 屏蔽 / 已绑定」四态与两个自动过滤开关；每个配置地址的定制独立持久化。
3. **搜索片名严格模式**（默认开启）：仅显示「片名与关键词完全一致」或「片名是关键词严格子集」的影片（归一化标点、空格、集数后缀），避免「梦响年代：番外篇」「梦响年代解说」等无关结果；可一键切回模糊模式。

核心逻辑在 `web/filter-engine.js`（浏览器与 Node 通用），单元测试 `node --test web/test/filter-engine.test.js`。演示片库用于无安卓 spider 运行时环境下验证筛选与定制逻辑；饭太硬 `csp_*` 等私有源的实际播放仍需对应客户端运行时。

## 改进筛选机制（Gemini 语义打标）

本分支把原来写死在 `tools/xiao.py` 里的站点筛选，升级为「声明式规则 + Gemini 语义打标」两级筛选，把文本分类计算交给 Gemini 免费层，本地只做校验与落库。

### 1. 站点级筛选（`tools/filter_rules.json` → `site`）

- 支持 `remove_keys`、`remove_name_keywords`、`remove_api_keywords`、`allow_types` 过滤，保留原有 `jar` 剥离、`drpy` 路径改写与按 `name` 去重行为。
- 每条被删站点输出原因报告，`tools/xiao.py` 已改为读取该规则，无需改代码即可增删规则。
- 单独运行：`python tools/site_filter.py xiaosa/api.json --base dianshi.json --output merged.json --report report.json`

### 2. 标签级筛选（Gemini 免费层 → `tag`）

流程：**TMDB 元数据兜底 → 10~20 条打包一次请求 → 受控词表打标 → 校验重试 → 版本化落库 → 规则筛选**。

- 受控词表 `tools/tag_vocab.json`（`v1`）：`format / genre / mood / audience / quality / risk`，模型只能从枚举中多选，禁止自造词。
- 输入只传标题、年份、类型、关键词与精简简介（中文简介过短时自动回退英文简介/tagline），单条仅几百 Token，每批 15 条共用一次系统提示词。
- 限速采用 `max(min_interval, 60 / safe_rpm)` + ±15% 抖动，并发 1；429 指数退避，识别到日配额耗尽（RPD）即保存断点退出。
- 结果按 `(tmdb_id, media_type, tag_schema_version)` 存入 SQLite，仅处理新增或失败重试条目；调整词表时升版本只重跑受影响版本。

准备数据 `data/catalog.json`（JSON 数组或 JSONL，字段 `tmdb_id / media_type / title / genres / keywords / overview / vote_average`），再执行：

```bash
export GEMINI_API_KEY="..."      # 只从环境变量读取，勿提交到仓库
export TMDB_API_KEY="..."        # 可选，用于补全中文元数据与英文回退
python tools/gemini_tagger.py ingest --input data/catalog.json --tmdb
python tools/gemini_tagger.py tag --batch-size 15 --safe-rpm 8 --max-requests 60
python tools/gemini_tagger.py export --output data/tags.json
python tools/tag_filter.py data/tags.json --output data/kept.json --blocked data/blocked.json
```

- 离线验证（不消耗配额）：`python tools/gemini_tagger.py tag --mock`
- 单元测试：`python3 -m unittest discover -s tools -p 'test_*.py' -v`
- GitHub Actions：`.github/workflows/gemini-tag.yml` 每日两次增量运行，需在仓库 Settings → Secrets 配置 `GEMINI_API_KEY`（可选 `TMDB_API_KEY`）。

### 3. 默认筛选规则（`tag`）

默认排除 `risk` 中的「成人内容疑似 / 广告引流疑似 / 标题党疑似」与 `audience` 中的「成人向」；可在 `tools/filter_rules.json` 的 `tag` 段调整 `exclude_any / include_any / require_all / min_vote_average`。需要把拦截标题同步到 TVBox 配置时，可显式加 `--emit-regex tag_rules.json` 生成 `rules` 片段，默认不改动主配置文件。

## Star

[![Star History Chart](https://star-history.dera.page/svg?repos=qist/tvbox&type=Date)](https://star-history.dera.page/#qist/tvbox&Date)
