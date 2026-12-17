# 项目记忆（AGENTS.md）

这个文件给后续接手的人／AI 用，记录**没法从代码里看出来**的约定与背景。
改代码前先看这里，尤其是「先别动的东西」。

---

## 项目身份

| 项 | 值 |
| --- | --- |
| 仓库 | https://github.com/cc-pro-20/gzhu-grad-schedule |
| GitHub 账号 | `cc-pro-20` |
| 仓库名 | `gzhu-grad-schedule` |
| 应用显示名 | **gzhu课表** |
| 英文名 | GZHU Grad Schedule |
| 平台 | Android（另有同源的 Node 网页版） |

这是一款**广州大学研究生课表** App：手机上登录学校研究生系统看课表，
支持桌面整周课表小组件。**纯本地**，不依赖任何服务器。

GitHub 简介（已在仓库上生效）：

> 广州大学 广大 研究生 课表 课程表 安卓 App｜GZHU Grad Timetable / Schedule for Android｜纯本地 · 桌面整周课表小组件 · 记住密码免登录 · Keystore 加密 · 构建无需 Gradle

**已设置的 topics**（16 个）：
`gzhu` `guangzhou` `guangzhou-university` `kebiao` `timetable` `schedule`
`course-schedule` `android` `android-app` `java` `webview` `app-widget`
`keystore` `no-gradle` `graduate-student` `chinese-university`

### ⚠️ GitHub 搜索：topics 不支持中文，中文必须在描述里用空格隔开

两条实测结论（2026-10 验证，别重复踩）：

1. **topics 只允许小写字母、数字、连字符**——"课表"这类中文 topic 根本设不上去。
   中文检索走的是仓库**描述**（`in:description`）。
2. **GitHub 把连续的整串中文当成一个词**。旧描述写的是
   `广州大学研究生课表安卓 App`，于是"课表"、"广州大学"单独都搜不到；
   改成 `广州大学 广大 研究生 课表 课程表 安卓 App` 之后才命中。

改完描述后**索引要几十秒到几分钟**才生效，刚改完立刻搜不到属正常。

实测能命中的查询：

| 查询 | 结果 |
| --- | --- |
| `广州大学 课表` | 命中（第 5 / 共 6） |
| `广大 课表` | 命中（第 3 / 共 10） |
| `gzhu 课表` | 命中（第 3 / 共 5） |
| `广州大学 安卓` | 命中（第 1 / 共 1） |
| `gzhu timetable` | 命中（第 1 / 共 1） |
| `guangzhou timetable` | 命中（第 2 / 共 2） |

**搜不到的单字词**：`课表`（4700+ 结果）、`gzhu`（270+ 结果）、`kebiao`（170 结果）。
这类泛词里 0 星仓库排不进首页——排序看的是星标与活跃度，不是关键词匹配。
想改善只能靠真实传播（星标、引用链接），**不要靠堆 topics 作弊**。

### 仓库名的由来（别再改名，也别再想"更好听"的）

当初在几个候选里选了 `gzhu-grad-schedule`，理由是**能被搜到**：
学生找课表时敲的是"广大 课表"，所以 `gzhu` / `grad` / `schedule` 三个词都必须在名字里。

已经排除的名字，原因是真实存在的撞名或歧义：

| 候选 | 为什么不用 |
| --- | --- |
| `kekb`（课课表） | 缩写撞上日本 KEK 的 **KEKB 加速器**，搜索会被论文淹没 |
| `kebiao` | 太泛，已有 `salt-fishes/jiankebiao`、`yankysqiu/kebiao-pdf-to-ics` |
| `keda` | 已有 `schoren/keda`（记账应用） |
| `gzhu-schedule-*` | 已有 `lightyears1998/gzhu-schedule-export` 占了前缀（所以加了 `grad`） |
| `kexia` / `qingkebiao` | 更像品牌但搜不到，与"要被搜到"这个首要目标冲突 |

---

## 工作区结构

仓库根目录下是三个互不完全重叠的部分：

```
<仓库根>/
├── android/    安卓 App：构建脚本 + Java 源码 + 验证脚本（主要成果）
├── server/     Node 网页版（零依赖单文件），前端 public/ 同时是 App 的页面来源
└── recon/      当初抓取/逆向学校系统时的产物，**不进仓库**（见下）
```

`android/paths.js` 负责解析所有外部依赖的位置（JDK 从 `JAVA_HOME` 找、
前端目录按仓库相对位置算），所以**仓库里没有任何写死的机器路径**，
clone 到任何目录、任何平台都能构建。

### ⚠️ 前端只有一份，不是两份

`server/public/` 是页面的**唯一来源**，`android/app/assets/www/` 是构建时由
`android/web-assets.js` 复制过去的产物。**改页面只改 `server/public/`**，
然后重新打包；直接改 `assets/www/` 会在下次构建时被覆盖掉。

---

## 上传 GitHub 前必须注意（重要）

### 1. 凭据泄露：**已排查并修好**（2026-09-28）

**结论：密码从未被推送到 GitHub（远端当时是空的），工作区里的泄露已清除。**

排查与处理过程记录如下，供以后复查（**故意不写出真实值**——本文件在公开仓库里）：

| 项 | 情况 |
| --- | --- |
| 远端仓库状态 | 只有 GitHub 网页创建的 `Initial commit`，树里**仅一个 219 字节的自动生成 README**，无任何项目文件 |
| 因此密码是否外泄 | **没有**。仓库 `size: 0`，历史里没有项目代码 |
| 实际的泄露点 | `android/des-vectors.json` 里有**明文密码**，来源是 `gen-vectors.js` 把真实账号当成了测试向量 |
| 处理 | 已把 `gen-vectors.js` 的用例换成等长假数据，重新生成 `des-vectors.json`；DES 校验仍 11/11 通过 |
| 其它残留 | `WebShellTest.java`、`preview.js`、`README.md`、`run-live-check.js` 里的真实学号也已换成假值 |
| 全部清理完的复查 | 工作区（排除 `build/` `out/` `sdk/` 与 git 历史）搜真实学号与密码 → 无结果 |

**教训（写代码时请守住）**：

- 测试向量、示例数据、截图样本里**一律用假值**。真实账号只从环境变量
  （`GZHU_USER` / `GZHU_PASS`）读，不要写进任何文件。
- 提交前跑一遍全库搜索，确认没有真实凭据：

  ```bash
  # 在仓库根目录执行，把 <你的学号>/<你的密码> 换成实际值
  git ls-files | ForEach-Object { Select-String -Path $_ -Pattern '<你的学号>|<你的密码>' }
  ```

> 补充建议：如果这个仓库曾经在别处提交过带凭据的版本，删文件是没用的
> （历史里还在），**改一次学校密码**最省事也最彻底，成本为零。

### 2. 签名密钥与口令都不能上传

`android/keystore/` 整个目录（keystore 私钥 + `keystore-pass.txt` 口令）都在
`.gitignore` 里。**泄露 = 别人可以冒名签出能被老用户"覆盖安装"的更新。**

`build-apk.js` 已改成从环境变量 `GZHU_KS_PASS` 或本地口令文件读取，
源码里**不再写死口令**。要公开发布请自己生成一份新的 keystore 与口令。

### 3. `recon/` 不要上传

除了含本人学号，`recon/samples.json` 里还有**其他同学与老师的姓名**
（课表响应里的 `JSXM` / `XM` 字段）。这些不是我的信息，
不该由我公开。已被 `.gitignore` 排除。

### 4. APK 不进仓库，走 GitHub Releases

`android/out/*.apk` 已被 `.gitignore` 排除。**发版流程**：

1. `node build-apk.js` 出 APK（本地 `out/` 只保留最新一份）
2. 在 GitHub 建一个 Release，tag 用 `v<versionName>`，例如 `v1.1.21`
3. 把 `out/gzhu-kb-1.1-build21.apk` 传为该 Release 的附件
4. Release 说明里写清改了哪些问题

**为什么不用提交的方式**：APK 是二进制构建产物，git 无法有效增量存储，
每发一版仓库就大几十 KB 且永久留在历史里；几十版之后仓库会到几百 MB，
clone 变得很慢。而且"提交最新 APK"会和"覆盖安装必须签名一致"纠缠在一起——
用户从 Release 下载更直观，也便于写更新说明。

**升级兼容性不变**：只要还用同一个 `keystore/gzhu-kb.jks` 签名，
新旧 APK 就能互相覆盖安装，用户不必卸载（也就不会丢已保存的密码）。

---

## 先别动的东西（改了会出真问题）

| 东西 | 为什么不能动 |
| --- | --- |
| **包名 `cn.edu.gzhu.kb`** | 改了等于换一个应用，手机上无法覆盖安装，用户得先卸载并丢掉已存密码 |
| **`android/keystore/gzhu-kb.jks`** | 换密钥后就无法覆盖安装老版本，只能卸载重装 |
| **`android/build-number.json`** | 删了构建号从 1 重来，`versionCode` 变小 → 无法覆盖安装 |
| **`android/app/assets/www/`** | 是构建产物，手改会被覆盖；改 `server/public/` |

---

## 构建与验证（都在 `android/` 下）

```bash
node build-apk.js        # 出 APK 到 out/，只保留最新一个
node run-des-test.js     # DES 与校方 des.js 逐位一致（11/11）
node run-layout-test.js  # 小组件排版（纯计算）
node run-shell-test.js   # 请求拦截链路（Android 桩件 + 真实业务代码）
node run-live-check.js   # 真实账号联调（需 GZHU_USER / GZHU_PASS）
node run-quick-cache.js  # 只登录一次的最小探针：默认学期/当前周/缓存
node run-day-probe.js    # 某一天某几节的数据诊断（查"有课没显示"这类问题）
node preview.js --probe  # headless 浏览器量真实像素，验布局与登录流程
```

前四个不需要网络与凭据，**应始终全绿**；后三个按需跑。

### ⚠️ 日期格式是点号（`10.19`），不是短横线

学校 `RQ` 字段形如 `10.19`。任何解析/平移日期的代码都必须按**输入的实际分隔符**
处理（`shiftRq` 用 `[./-]` 并原样输出）。曾经只认 `MM-DD`，导致跨周日期平移
静默失效——日期不消失但每周都显示本周的日期，比"消失"更难发现。

### ⚠️ 凭据与会话的两个陷阱（2026-10 已修）

1. **保存/解密失败不能静默**：`EncryptedPrefs` 现在把原因记进 `lastError()`、
   写 logcat、并经 `/api/saved` 报给页面。`password()` 失败**不再**销毁已存数据
   （旧实现一次瞬时失败就 `clearPassword()`，这是"经常要重登"的根源之一）。
2. **会话过期要自动恢复**：`terms/weeks/kb` 遇到 `authFailed` 会用保存的凭据
   自动重登一次再重试；登录页还有「用已保存的密码登录」一键重试
   （`/api/login-with-saved`）。判断"是否真的要用户手动登录"时，看
   `KbRepository.lastAuthError()` 与 `lastCredError()`。

回归验证：`run-live-check.js` 第 6.5 项会故意塞一个失效 `GS_SESSIONID`，
要求自动重登成功。

### ⚠️ 行号 0-based，节次码 1-based

排查课表显示问题时**最容易在这里看错**：`KbModel` 里 `from`/`to` 是**数组行号**
（第 1 节 = 行 0），而学校给的 `KSJCDM`/`JSJCDM` 是**从 1 开始的节次码**。
`DayProbe` 现在已经把两种编号都打印出来——曾经因为这个 off-by-one，
把"正常合并"误判成"第 6 节没显示"。

**正常行为备忘**：一节一条记录时（如周一第 5、6 节各一条、同课程同教室），
`KbModel` 会合并成一个 `from=4,to=5,span=2` 的块，渲染成**一张跨两节的卡片**。
所以"只看到一张卡"是对的，不是丢数据。

### ⚠️ `.blk` 的 `flex: 0 0 auto` 不能删（踩过一次）

跨节次卡片是"用内联 height 撑高 + 向下溢出到后续格子"实现的。
`.slot` 是 flex 容器，`.blk` 是 flex 子项，**子项默认 `flex-shrink:1`**，
于是内联的 `151px` 被压回单行 `73px` —— 真机上表现为"第 5-6 节都有课，
但只有第 5 节有色块，第 6 节看着是空的"。

已在 `WebShellTest` 第 8 组加了回归断言（检查 CSS 里有 `flex: 0 0 auto`）。
详见 README 1.12。

**排查这类问题的方法**：不能靠看截图，要用 `preview.js` 的几何探针量
"卡片实际高度 / 应覆盖高度"的填充率（设 `PREVIEW_KB` 用真实数据）。

### ⚠️ 表头左角必须与正文左栏同宽（也踩过一次）

`.grid-head .g-time`（表头"第N周"那格）如果只设 height 不设 width，宽度会被
内容撑开（实测 45px），而正文左栏 `.grid-times` 是 `var(--time-w)`（52px），
于是**整排星期横向错位**，越靠左错得越多（周一差 15px、周日差 2px）。

两处都必须写 `flex: 0 0 var(--time-w); width: var(--time-w);`。
已加回归断言（`WebShellTest` 第 9 组）。

---

## 技术上的硬结论（踩过的坑，别再试）

这几条都写在 `android/README.md` 里了，这里只留索引，避免重复踩：

1. **`shouldInterceptRequest` 永远拿不到 POST 请求体** —— `WebResourceRequest`
   接口里没有 `getInputStream()`（Android 官方 issue 119844519 确认不打算支持）。
   所以登录凭据只能经 `AndroidBridge` 桥传入原生，见 README 1.8。
2. **桥方法里不能等网络** —— `@JavascriptInterface` 跑在 WebView 的 JavaBridge
   线程上，阻塞会把页面 JS 一起卡死。所以是"桥发起 + 页面轮询"，见 README 1.9。
3. **页面不能用 `file://` 装载** —— 现代 WebView 把 `file://` 当不透明来源，
   子资源与 `fetch` 都被拒（表现为"页面没样式、登录没反应"）。改用虚拟源
   `http://appassets.androidplatform.net/`，见 README 1.7。
4. **`resources.arsc` 必须未压缩且 4 字节对齐** —— 否则 Android 11+ 报
   "兼容性问题"拒装；不能用 `jar uf` 打包，见 README 1.6。
5. **aapt2 在 Windows 上会把 assets 条目名写成反斜杠** —— 会导致页面 404，
   构建脚本会自动修正并设门禁，见 README 1.5。
6. **业务路径里的 `*` 不能编码成 `%2A`** —— 会 403，见 README 第 2 节。

---

## 上游系统的已知特性

- 学校服务器**会限速**，短时间内反复登录会超时；不要连续快速登录。
- 登录成功后**必须先取一次应用首页**，否则前置安全设备不下发 `_WEU`，
  后续业务接口全部 403，见 README 第 3 节。
- 加密用校方 `des.js` 的 `strEnc`（硬编码密钥 `'1','2','3'`），
  Java 移植在 `Des.java`，已用 11 组向量校验一致。

### ⚠️ 2026-12 发现：学校 WAF 对自动化客户端限流更严了

排查"App 登录一直转圈、最后提示登录超时"时观察到的现象（实测）：

| 现象 | 说明 |
| --- | --- |
| 少量访问正常 | 首次 `GET /cas/login?service=...` 200，能拿到 `lt` |
| 连续请求后变 403 | 响应体是一张 **GIF**（约 6.7~7.1 KB，开头 `GIF89a`） |
| 继续访问则直接断连 | curl 返回 000，Java 抛 `SocketException: Unexpected end of file from server` |
| 只拦 `/cas/login` | 同 IP 下 `yjsyxt.gzhu.edu.cn` 的 302 仍正常；CAS 不带 `service` 的首页也会被断 |
| 真实浏览器能过 | headless Chrome 能拿到登录页（有 `lt` 与表单） |
| `?service=` 指向 yjsyxt 才会被 403 | 指向 example.com / www.gzhu.edu.cn 时 CAS 正常返回"未认证授权"页 |
| 账号密码与加密没变 | 在线 `des.js` 与仓库里那份逐字节一致；`login12-new.js` 仅两行显示差异 |

**结论**：不是 App 的登录算法失效，是学校安全设备对"非浏览器/高频"请求的
限流（表现为 403 GIF 或直接断连），被我们自己的重试放大。

**App 侧已做的应对（build25 起）**：

- `School.isBlocked(Resp)`：403 / 429 / body 以 `GIF8` 开头一律判为被拦截，
  抛出 `School.MSG_BLOCKED = "学校系统限制了访问（请求过于频繁），请稍后重试"`，
  **authFailed=false**（不当作凭据错误，不会触发清密码/误报"账号或密码错误"）。
- `School.login()` 里 GET 登录页/POST 表单都只重试一次（原来是 3×3 嵌套重试），
  并在 POST 缺 `Location` 时区分 errmsg / 被拦 / 其他异常。
- 登录请求补上 `Sec-Fetch-*`、`Referer`、`Origin`（`School.browserNav()`），
  让客户端更像浏览器。
- `app.js` 的 `LOGIN_TIMEOUT_MS` 60s → **180s**；超时文案改为
  "登录超时。学校系统可能较慢或限制了访问，请稍后再试"。
- `MainActivity.autoLoginThenLoad()`：遇到"限制/频繁"不重试（越试越被拦）。

**排查方法**：`test/CasTrace.java`（分步、不重试、打印状态码/长度/耗时）。
注意被限流后要等 IP 冷却（实测几分钟起，具体时长没测准），**不要连续探测**，
否则会一直续期封锁。

**用户侧表现**：以前 WAF 的 403 GIF 被旧代码当成"账号或密码错误"（因为拿不到
`Location`、也没匹配到 `errmsg`）；现在会看到上面那句明确提示。

---

### ⚠️ 2026-12-17 晚：研究生系统后端 502（不是 App 的问题）

实测（同一时刻）：

- **CAS 登录可用**：手工 POST（正确 rsa）返回 302 + ticket，`Location` 指向
  `https://yjsyxt.gzhu.edu.cn/gsapp/sys/yddwdkbapp/*default/index.do?ticket=ST-...`，
  说明账号密码、DES 加密、CAS 流程都没问题；
- 但**跟随 ticket 到 yjsyxt 课表入口时超时**（curl 000，30s 无响应）；
  headless Chrome 直接打开课表入口返回 **502 Bad Gateway（openresty）**；
  门户 `gsapp/sys/emaphome/portal/index.do` 也挂起；根路径 `/` 仍 302
  （只是 nginx 重定向，**不代表后端可用**）；
- 结论：学校 `yjsyxt` 的 gsapp 后端故障。App 无法绕过，只能等学校恢复；
  用户在旧版会看到"登录超时"（因为登录后卡在回跳 yjsyxt）。

**已改进（build29）**：

- `School.login()` 最后几跳：遇到 5xx 抛
  `学校课表系统暂时不可用（HTTP 502），请稍后再试`；超时/断连走 `netMsg()`
  的"连接学校系统超时…"提示；`api()` / `weeks()` 也识别 5xx。
- **旧缓存兼容**：build29 起 `hasCache()` 也认旧版 `{ts,data}` 缓存；
  `cachedTerms()` 会用旧数据合成一个学期项、`cachedWeeks()`/`cachedKb()` 直接返回
  旧成品（`legacy:true`）。升级 build27+ 后即使学校还挂着，也能看到上次的课表。
  旧缓存只有那一周，切其他周次仍需联网。

**排查提示**：不要看到根路径 302 就以为系统正常；要测**课表入口本身**的响应。
（当天 18:19 左右系统自行恢复，课表入口重新 302，CAS 回跳正常——这类 502 是
学校侧临时故障，过一阵再看。）

### ⚠️ 学期交界：默认学期不能取 `terms[0]`（build30 修）

2026-12-17 学校恢复后实测：`terms()` 列表**第一项是 `20262`（第二学期）**，
而当前学期是 **`20261`（第一学期）**——`weeks().xnxqdm` 返回 `20261`，当前第 16 周。
旧逻辑默认取 `terms[0]` → `20262` 还没排课，`jieci/courses` 都是空 →
页面显示空课表（"能登录但没课表"）。

修法：`KbRepository.chooseTerm(terms, requested, current)`：
请求的 term（若在列表里）→ 否则 `weeks().xnxqdm`（当前学期）→ 最后才 `terms[0]`。
`buildKb()` 与 `fetchCachePayload()` 都先调 `school.weeks()` 再选学期；
`DayProbe` 也改成同样规则。`cachedTerms()` 在缓存里没有任何可用课表
（`jieci` 空）时返回 null，让上层重新按当前学期拉一次
（避免沿用之前误缓存的空学期）。

验证：`node run-quick-cache.js`（只登录一次）应输出
`默认学期=20261 … 节次=11 课程块=8`。

**WAF 限流补充（2026-12-17）**：同一 IP 短时间内连续登录仍会被丢包挂起
（约 60 秒内再次登录就会卡住）。`run-live-check.js` 会连续登录多次，容易被限流；
做快速验证优先用只登录一次的 `run-quick-cache.js`。

---

## 课表本地缓存（手动更新，2026-12 / build27 起）

用户要求：课表拉下来后保存在本地，**只有手动点「更新」才联网**，不要每次打开都请求。

**缓存文件 `kb.dat`（`KbRepository` 负责读写）**

- 存的是**原始数据**：`term / termName / terms / curWeek / days / jieci / courses`
  以及 `ts`（拉取时间）。
- **不要**改回存"某一周的成品网格"——那样切周就必须联网。
  有了 `courses + jieci`，任意周次都能本地 `KbModel.build(courses, jieci, week)` 算出来。
- 旧格式（只有 `data` 字段）仍能显示（`legacy:true`，见上文 2026-12-17 节）；
  联网刷新一次后会重写成新格式。旧格式只能显示那一周。
- `cachedKb(term, week)` 返回的字段和 `/api/kb` 完全一致，另加 `cached:true`、`updatedAt`。
- 缓存学期和请求的 `term` 不一致时 `cachedKb` 返回 null → 走联网（切学期场景）。

**接口行为（`WebShell`）**

| 接口 | 行为 |
| --- | --- |
| `/api/terms` | 缓存优先；没有缓存才 `refreshCache(null)` 联网建缓存 |
| `/api/week` | 缓存优先；没有缓存才 `repo.weeks()` |
| `/api/kb` | 缓存优先，本地现算任意周；没有缓存或换了学期才联网 |
| `/api/refresh` | **手动更新入口**：`repo.refreshCache(term)`，重拉 学期/当前周/节次/课程 并写缓存 |
| `/api/kb?raw=1` | 诊断用，仍直接联网 |

`KbRepository.refreshCache(term)` 是唯一为课表联网的方法；`require()/relogin()`
里的登录会话恢复只在它需要时触发。

**启动链路**

- `MainActivity.onCreate`：`repo.hasCache()` 为真 → 直接 `loadPage()`，
  **跳过** `autoLoginThenLoad()`（不联网、不自动登录）。
- 没有缓存（首次/升级后/退出登录后）才走原来的自动登录 + 首次拉取。
- 页面 `boot()` 依次调 `/api/terms`、`/api/week`、`/api/kb`，三者都缓存优先，
  所以打开 App 时没有网络请求。

**小组件**

- 系统定时（`ACTION_REFRESH`）和打开 App 触发的 `updateAll()` **只重绘缓存，不联网**。
- 只有用户点小组件上的「刷新」按钮（`ACTION_FORCE_REFRESH`）才 `refreshCache`。

**前端**

- 顶栏新增 `#refresh-btn`（「更新」）→ 安卓调 `/api/refresh` 后重新 `boot()`；
  网页版没有缓存，重跑 `boot()` 拉最新。
- 日期栏下面 `#updated-at` 显示「本地缓存 · 更新于 MM-DD HH:mm」。
- `boot()` 优先沿用用户已选学期，否则用 `/api/terms` 返回的 `currentTerm`，
  避免和缓存学期不一致而触发一次多余联网。

**回归**

- `WebShellTest` 第 13 组：预置假缓存 + 假会话，`/api/terms`、`/api/week`、
  `/api/kb?week=3/4` 必须本地返回（真去联网会被假 cookie 打回），并检查更新按钮存在。
- `LiveLoginCheck` 第 6 组：`refreshCache` 后 `cachedKb` 能算当前周和第 1/2 周
  （需真实账号与学校可达）。

