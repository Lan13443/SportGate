# SportGate — 运动世界（校园跑）权限闸门

> **直接下载**：[Releases](https://github.com/Lan13443/SportGate/releases) → `SportGate.apk`

给「运动世界校园」（`com.zjwh.android_wh_physicalfitness`）做一个可逆的权限开关：

- 跑步前点 **给予权限** → 补回跑步必需的无障碍 + 定位权限，拉起 App
- 跑完点 **撤销权限** → `am force-stop` 彻底清进程，无障碍被系统连带注销

**一个 APK，两个桌面图标**。`gate.sh` 已经打进 APK 的 assets，首次点图标时自动释放到你手机的
`/sdcard/Android/data/com.wa2000.sportgate/files/gate.sh`，**不需要手动往手机里拷脚本**。

执行通道有两条，APK 会自己选：

| 方案 | 前提 | App 侧常驻 | 额外开销 | 说明 |
|---|---|---|---|---|
| **方案一（推荐）** | 装了 Shizuku 且服务在线 | **0** | Shizuku 服务本身约 55 MB（PSS） | 点图标当场执行，完事就结束 |
| **方案二** | 有 root（Magisk / KernelSU / APatch） | 约 1 MB | 无 | 一个后台守护轮询请求文件 |

### 怎么选

- **本来就在用 Shizuku**（别的工具依赖它）→ **方案一**。那 55 MB 你已经在付了，用它等于白捡，还能省掉守护进程。
- **没有 root，或者不想折腾 root** → **方案一**。Shizuku 走无线调试也能用，这是它最大的价值。
- **有 root，且只想省内存** → **方案二**。实测守护 PSS 914 KB / RSS 2.5 MB，跟 Shizuku 服务的 55 MB 差 60 倍。

两个都配了最稳：Shizuku 可用自动走方案一，不可用自动退回方案二，功能完全一样。

---

## 一、这个 App 到底在后台做什么

### 1.1 完全退出后，为什么还有残留进程

它的进程结构是这样的：

| 进程 | 来源 |
|---|---|
| 主进程 | `.mvi.splash.SplashActivity` |
| `:pushservice` | 个推 SDK（`com.igexin.sdk`） |
| `.LoadingActivity` | 由 `com.acse.ottn.activity.SeedingLoadingActivity` 拉起 |

关键点：**你在最近任务里上滑清掉它，被清掉的只是 Activity，`.LoadingActivity` 这个进程不会跟着退出。**

实测证据（撤销权限脚本的日志）：

```
杀前进程:1  →  残留进程:0
```

这句记录的就是「人工上滑清退之后，系统里还剩 1 个进程」。原因是它持有 `BIND_FOREGROUND_SERVICE`（`oom_score_adj=100`），在系统眼里等同前台服务级别，不会被当成普通后台进程回收。

再加上它持有 `RECEIVE_BOOT_COMPLETED`，具备开机自启的条件。

### 1.2 残留进程在干什么

用 `strace` 挂上去抓 5 秒，抓到的内容几乎全是自我检查：

```
openat("/proc/self/fd", O_DIRECTORY)     161 次
getdents64(...)
openat("/proc/self/task", O_DIRECTORY)
openat("/proc/self/maps", ...)
openat("/proc/self/task/<tid>/status", ...)
探测不存在进程的 cmdline
密集 SIGSEGV(si_addr=NULL)
```

翻译一下：它在一遍遍检查

1. 自己有没有被人 `ptrace`（调试/注入）
2. 内存映射里有没有来路不明的模块（Xposed / hook 框架）
3. 自己打开的文件描述符是否正常
4. 线程状态和内存布局是否被改动

顺带说个副作用：`strace` 挂上去几秒后，它就检测到被跟踪并**自行退出**了。这反过来证明了两件事——它确实在做反调试自检，以及被杀之后不会自动复活。

### 1.3 残留进程的实际危害

| 项目 | 实测数据 |
|---|---|
| 存活时长 | 48.3 小时（中途未被系统回收） |
| 累计 CPU | 87 分钟 CPU 时间 |
| 瞬时占用 | 两轮 60 秒采样：442 / 426 ticks，约 **7% 单核** |
| 唤醒方式 | 三个线程停在 `hrtimer_nanosleep` 定时轮询 |
| 定位频率 | 31 分钟内 **8149 次定位回调**，900ms 间隔、HIGH_ACCURACY |
| 保活等级 | `oom_score_adj=100`（前台服务级） |

也就是说：**你退出 App 之后，它仍然在持续拿你的位置、持续自检、持续唤醒 CPU。**

### 1.4 它持有的权限（实测 36 项已授予，节选关键项）

| 权限 | 它能做的事 |
|---|---|
| `ACCESS_FINE_LOCATION` / `COARSE` / `BACKGROUND_LOCATION` | 前台 + 后台定位 |
| `ACCESS_LOCATION_EXTRA_COMMANDS` | 直接向定位硬件发指令 |
| `ACTIVITY_RECOGNITION` | 判断你是在跑步、走路还是静止 |
| `FOREGROUND_SERVICE_LOCATION` / `DATA_SYNC` | 常驻定位/同步服务 |
| **无障碍服务** `com.acse.ottn.service.ShopHelperService` | **读取屏幕全部内容、模拟点击、遍历界面控件** |
| `GET_TASKS` / `REORDER_TASKS` / `KILL_BACKGROUND_PROCESSES` | 查看和结束**其他 App** 的进程 |
| `QUERY_ALL_PACKAGES` | 枚举手机上**所有已安装应用** |
| `DETECT_SCREEN_CAPTURE` | 检测你是否截屏 |
| `RECEIVE_BOOT_COMPLETED` | 开机自启 |
| `WAKE_LOCK` / `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 阻止休眠、申请电池优化白名单 |
| `EXPAND_STATUS_BAR` | 操作状态栏 |

**未授予**（因为没给）：摄像头、录音、读取联系人、读取短信、安装 APK、悬浮窗。

> 关于那个无障碍服务：它来自夹带的第三方 SDK `com.acse.ottn`（同源组件还有 `com.acse.ottn.activity.ExcessActivity`），命名空间和跑步业务完全无关。但实机验证过：**不给这个无障碍，就无法开始跑步**，所以它在「跑步必需」清单里。

---

## 二、解决方案

一句话：**权限只是门，进程才是人。锁门不锁人，人还在屋里翻东西。**

所以本项目的做法是：

- **给予权限**：只补跑步必需的三项定位权限 + 把无障碍写回（合并进已有列表，不动李跳跳等其它服务）+ 拉起 App
- **撤销权限**：一条 `am force-stop`。实测它会连带做四件事——注销该 App 的无障碍服务、清空 alarm/job、打上 stopped 标记、结束所有进程

代价是：撤销之后无障碍被系统真注销了，所以**下次跑步前必须点「给予权限」**。这是设计本身，不是 bug。

---

## 三、两条执行通道

### 为什么需要通道

`gate.sh` 要干的活——`pm grant`、`settings put secure`、`am force-stop`——**必须是 root 或 shell 身份**。APK 自己是普通应用（uid 1xxxx），没有这个权限。

所以点桌面图标只是「发命令」，真正干活的是外部的 root/shell 通道。两条路：

---

### 方案一（推荐）：Shizuku 直连，零常驻

**原理**：Shizuku 是一个让普通 App 以 shell 身份执行命令的框架。APK 通过它执行 `gate.sh`，
**执行完立刻结束，不留下任何后台进程**。

**准备**：装 [Shizuku](https://github.com/RikkaApps/Shizuku/releases)，并让服务跑起来：

- 有 root 的设备：打开 Shizuku → 「通过 root 启动」→ 一次配置，之后开机自动起
- 没 root 的设备：开发者选项 → 无线调试 → 配对后从 Shizuku 里启动（每次重启都要重来）

**使用**：

1. 安装 `SportGate.apk`
2. 点桌面图标（给予权限 / 撤销权限）
3. 第一次会弹 **「允许 SportGate 使用 Shizuku？」** → 点**允许**
4. 之后每次点图标都是直接执行，不再弹窗

**实测日志**：

```
binder=true manager=true perm=0 ready=true
shizuku ok:
RESULT:撤销权限完成
```

**优点**

- **App 侧零常驻**：不用守护、不用配开机自启、不用担心守护掉了
- **不需要 root**：Shizuku 走无线调试也能用，这是它最大的价值
- 执行干脆，点完一两秒出结果，没有轮询延迟

**代价（写清楚，别被坑）**

- Shizuku 服务本身是常驻的，实测 `shizuku_server` **PSS 约 55 MB / RSS 约 99 MB**
- 如果你不是为了别的工具在跑 Shizuku，纯为这个功能养它，那代价明显高于方案二的 1 MB
- 手机重启后 Shizuku 需要重新启动（root 设备可在 Manager 里设开机自启）

**注意（踩过的坑，写下来省事）**

- **如果 Shizuku Manager 被「强行停止」过**（系统设置里点过强行停止、或被安全软件清过），
  它的包状态会变成 `stopped=true`，此时**任何组件都拉不起来，binder 永远拿不到**，
  表现就是本 App 一直走方案二。解决办法：**手动打开一次 Shizuku Manager** 即可解除
- 部分机型上 shell 身份读不到 `/data/adb/lspd`（LSPosed 数据库），脚本会自动跳过作用域检查并提示，不影响主流程

---

### 方案二（省内存之选）：root 守护（请求文件轮询）

**原理**：一个不到 1 MB 的 shell 守护每秒看一眼 `req` 文件；APK 点图标时往文件里写 `in`/`out`，
守护读到就执行 `gate.sh`，把结果写进 `res`，APK 读出来弹 Toast。

**准备**：`daemon.sh`（本仓库提供）+ 一个 root/shell 通道。

**启动守护**，方式任选一种：

**方式 A：开机自启（配一次永久生效，最省事）**

```sh
# 新建 /data/adb/service.d/sportgate.sh，内容：
#!/system/bin/sh
setsid nohup sh /sdcard/Download/daemon.sh >/dev/null 2>&1 &

# 然后赋权
chmod 755 /data/adb/service.d/sportgate.sh
```

> **加密设备注意**：`service.d` 执行得比 `/sdcard` 挂载还早，脚本开头要等一下存储就绪（最多等 120 秒），否则守护会起不来。可直接参考仓库里的 `service.d.sh`。
>
> 路径按你实际放的位置改。`daemon.sh` 会自动找同目录的 `gate.sh`，
> 找不到就用 APK 释放到 `/sdcard/Android/data/com.wa2000.sportgate/files/` 的那份。

**方式 B：手动启动（每次重启后跑一次）**

```sh
su -c 'setsid nohup sh /sdcard/Download/daemon.sh >/dev/null 2>&1 &'
```

用电脑 adb 也行：

```sh
adb shell su -c 'setsid nohup sh /sdcard/Download/daemon.sh >/dev/null 2>&1 &'
```

**方式 C：Termux + Termux:Widget（想要「点图标启动」的用这个）**

1. 装 Termux 和 Termux:Widget
2. 建快捷方式脚本：

```sh
mkdir -p ~/.shortcuts
cat > ~/.shortcuts/start-sportgate <<'EOF'
su -c "setsid nohup sh /sdcard/Download/daemon.sh >/dev/null 2>&1 &"
EOF
```

3. 桌面添加 Termux:Widget 的 1×1 小组件 → 选 `start-sportgate`
4. 重启后点一下这个小组件即可

**方式 D：自动化 App**

Tasker、MacroDroid 这类能执行 shell 的工具，把方式 B 那条命令做成任务/快捷方式。

**优点**

- 不依赖 Shizuku，不需要装任何额外框架
- 常驻极小：实测 PSS 914 KB / RSS 2.5 MB
- 配好方式 A 之后开机就有，什么都不用点

**缺点**

- 需要 root（Magisk / KernelSU / APatch）
- 必须有个东西把守护拉起来，不能像方案一那样"点图标就跑"
- 重启后守护会掉（除非配了方式 A）

---

### 自动降级逻辑

APK 点图标时的判断顺序：

```
Shizuku 服务在线 且 已授权？
  是 → 走方案一，直接执行，零常驻
  否 → 走方案二，写 req 等守护
       守护也不在 → Toast 提示「守护没在跑（或超时）」
```

实测（把 Shizuku 停掉后点图标，自动落到守护）：

```
binder=false manager=true perm=0 ready=false
daemon mode=out
line=RESULT:撤销权限完成
```

所以两个都配好最稳：Shizuku 万一掉了，还有守护兜底。

---

## 四、日常使用

| 时机 | 操作 |
|---|---|
| 出门跑步前 | 点 **给予权限**（深绿，箭头进门） |
| 跑完回来 | 点 **撤销权限**（深红，箭头出门） |

点完弹的 Toast 不是"我执行了"，而是脚本**复查之后**的真实结果：

```
撤销权限完成
杀前进程:2 | 残留进程:0 | uid_state:20 | 无障碍残留:0 | alarm:0
```

> 如果 8 秒内没有任何反馈、最后弹出「守护没在跑（或超时）」，说明守护没起来（被系统清理了），按「方案二」的方式 A/B/C 重新启动一次即可。

另外还有一条 90 分钟提醒（点了给予权限后启动），到点会发通知提醒你撤销。

---

## 五、实测记录

### 方案一（Shizuku，零常驻）

```
binder=true manager=true perm=0 ready=true
shizuku ok:
RESULT:撤销权限完成

binder=true manager=true perm=0 ready=true
shizuku ok:
RESULT:给予权限完成
```

执行后核对：`zjwh_proc=0`，无障碍只剩 `李跳跳 + 圈选搜索`（运动世界那段已抹掉），
`last_out.log` 落在 `/sdcard/Android/data/com.wa2000.sportgate/files/`。

### 方案二（root 守护）

```
22:06:43 [out] RESULT 撤销权限完成 | 杀前进程:0 | 残留进程:0 | uid_state:20 (NONEXISTENT) | 无障碍残留:0 | alarm:0 | 重试:0
```

### 一次完整流程（人工操作）

```
21:39:00 [in]  before: 李跳跳 : 圈选搜索
21:39:01 [in]  after : 李跳跳 : 圈选搜索 : 运动世界/ShopHelperService
21:39:03 [in]  RESULT 给予权限完成 | 权限齐全 | 无障碍:OK | locusmimic作用域OK | 已拉起App

21:39:25 [out] RESULT 撤销权限完成 | 杀前进程:1 | 残留进程:0 | uid_state:20 (NONEXISTENT) | 无障碍残留:0 | alarm:0 | 重试:0
```

对应操作：给权限 → 进入校园跑 → 开始跑步 → 后台清退 → 撤销权限。

### 内存实测量（同一台设备）

| 进程 | PSS | RSS |
|---|---|---|
| `shizuku_server` | 56,430 KB ≈ **55 MB** | 100,940 KB ≈ 99 MB |
| `daemon.sh`（方案二守护） | 914 KB ≈ **0.9 MB** | 2,520 KB ≈ 2.5 MB |

---

## 六、已知限制

- 90 分钟提醒用的是普通 `AlarmManager`，App 被系统强停后会失效，别指望它
- 撤销时系统会连带注销无障碍，所以下一次必须点「给予权限」
- 方案二的守护进程（约 1 MB）在重启后会消失，需要按「方案二」里的方式 A/B/C 重新启动（方式 A 可自动）
- 方案一要求 Shizuku 服务在线；Shizuku Manager 被强行停止后需要手动打开一次
- 系统大版本更新后，`am force-stop` 的行为可能变化，届时需要重新验证

---

## 七、文件说明

| 文件 | 作用 |
|---|---|
| `SportGate.apk` | 主体，双通道 + 两个桌面图标 + 内嵌 `gate.sh` |
| `gate.sh` | 真正的执行脚本（也可单独取出修改） |
| `daemon.sh` | 方案二的守护，仅方案二需要 |
| `AndroidManifest.xml` | APK 清单（含 Shizuku Provider 声明） |
| `build.sh` | 构建脚本（aapt2 + javac + d8 + apksigner，无需 Gradle） |
| `src/` | Java 源码 |

---

## 八、免责声明

本项目仅用于**个人设备上的隐私防护**：控制一个第三方 App 的权限授予与进程存活状态。

不修改目标 App 本体、不伪造跑步数据、不绕过任何成绩校验。请自行遵守所在学校的相关规定。