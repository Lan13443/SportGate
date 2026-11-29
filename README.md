# SportGate — 运动世界（校园跑）权限闸门

给「运动世界校园」（`com.zjwh.android_wh_physicalfitness`）做一个可逆的权限开关：

- 跑步前点 **给予权限** → 补回跑步必需的无障碍 + 定位权限，拉起 App
- 跑完点 **撤销权限** → `am force-stop` 彻底清进程，无障碍被系统连带注销

一个 APK，两个桌面图标。不需要常驻后台服务时也能用（详见「部署」）。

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

## 三、如何使用

### 3.1 部署

1. 安装 `SportGate.apk`（桌面出现两个图标：深绿「给予权限」、深红「撤销权限」）
2. 把 `gate.sh`、`daemon.sh` 放到 `/sdcard/pj/sportgate/`
3. 需要一个能执行 root/shell 命令的通道来跑守护进程（本机用的是 KernelSU + Operit 工作流）

### 3.2 日常使用

| 时机 | 操作 |
|---|---|
| 出门跑步前 | 点 **给予权限**（深绿，箭头进门） |
| 跑完回来 | 点 **撤销权限**（深红，箭头出门） |

点完会弹 Toast，内容不是"我执行了"，而是脚本**复查之后**的真实结果，例如：

```
撤销权限完成
杀前进程:2 | 残留进程:0 | uid_state:20 | 无障碍残留:0 | alarm:0
```

如果弹出「守护没在跑（或超时）」，说明后台守护没启动，按 **3.3** 的方式启动一次即可。

### 3.3 启动守护进程（关键一步）

守护是一个每秒轮询 `req` 文件的小 shell 脚本，**必须以 root / shell 身份运行**。启动方式任选一种：

**方式 A：开机自动启动（推荐，配一次永久生效）**

Magisk / KernelSU 用户：

1. 新建 `/data/adb/service.d/sportgate.sh`，内容：

```sh
#!/system/bin/sh
setsid nohup sh /sdcard/pj/sportgate/daemon.sh >/dev/null 2>&1 &
```

2. 赋权：

```sh
chmod 755 /data/adb/service.d/sportgate.sh
```

3. 重启（或先手动执行一次）。

**方式 B：手动启动（每次重启后跑一次）**

在任何能拿到 root 终端的地方执行：

```sh
su -c 'setsid nohup sh /sdcard/pj/sportgate/daemon.sh >/dev/null 2>&1 &'
```

用电脑 adb 也行：

```sh
adb shell su -c 'setsid nohup sh /sdcard/pj/sportgate/daemon.sh >/dev/null 2>&1 &'
```

Termux、Magisk 的 shell、Shizuku 的 rish 都可以，只要能拿到 root/shell 身份。

**方式 C：自动化类 App**

Tasker、MacroDroid 这类能执行 shell 的自动化工具，把上面那条命令做成一个任务/快捷方式即可。

**方式 D：Operit AI 工作流（本项目开发机用的）**

在 Operit 里建工作流：触发节点选「手动」，执行节点选 `super_admin:shell`，命令同上。重启后点一下触发。

> 注意：方式 D 只是示例之一，不是唯一解。任何能以 root 身份执行 shell 的途径都等效——只是本项目恰好在一台装了 Operit 的机器上开发，图省事用了它。

### 3.4 没有 root 能用吗

**不能完整用。** `gate.sh` 里的操作——`pm grant`、`settings put secure`、`am force-stop`——都需要 root 或 shell 身份。

Shizuku 提供的 shell 权限理论上够跑 `gate.sh`，但 Shizuku 本身没法替你常驻守护进程，需要用 rish（Shizuku 的终端）去启动，配置复杂度不比 root 低，不推荐。

### 3.5 运行要求

- root 权限（Magisk / KernelSU / APatch 均可）
- 能执行 `pm grant`、`settings put secure`、`am force-stop`、`am start`

---

## 四、实测记录（一次完整流程）

```
21:39:00 [in]  before: 李跳跳 : 圈选搜索
21:39:01 [in]  after : 李跳跳 : 圈选搜索 : 运动世界/ShopHelperService
21:39:03 [in]  RESULT 给予权限完成 | 权限齐全 | 无障碍:OK | locusmimic作用域OK | 已拉起App

21:39:25 [out] RESULT 撤销权限完成 | 杀前进程:1 | 残留进程:0 | uid_state:20 (NONEXISTENT) | 无障碍残留:0 | alarm:0 | 重试:0
```

对应操作：给权限 → 进入校园跑 → 开始跑步 → 后台清退 → 撤销权限。

---

## 五、已知限制

- 90 分钟提醒用的是普通 `AlarmManager`，App 被系统强停后会失效，别指望它
- 撤销时系统会连带注销无障碍，所以下一次必须点「给予权限」
- 守护进程（2MB）在重启后会消失，需要按 3.3 的方式重新启动（方式 A 可自动）
- 系统大版本更新后，`am force-stop` 的行为可能变化，届时需要重新验证

## 六、免责声明

本项目仅用于**个人设备上的隐私防护**：控制一个第三方 App 的权限授予与进程存活状态。

不修改目标 App 本体、不伪造跑步数据、不绕过任何成绩校验。请自行遵守所在学校的相关规定。