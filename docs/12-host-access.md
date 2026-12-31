# 12 宿主访问

## 1. 两种方式

模块不带抖音的 Stub：抖音的大部分类名和方法名都被混淆，每次更新都会变，能写进 Stub 的只占少数，还要为它们改动 ClassLoader。抖音的类、方法和字段都在运行时取得，不能写在 `import` 里。

| 方式 | 适用对象 | 出问题时 |
|---|---|---|
| **查询** | 所有要 Hook 的方法；事先知道类名或特征的类、方法、字段 | 查找失败则锁定依赖方（见 [06](06-query.md)） |
| **按名读取**（`Members`） | 类要到运行时才知道的对象，而它的成员名没有混淆 | 抛出异常，由调用方或 Hook 调度器记录 |

能用查询的都用查询：它在使用前就确认目标存在，失败时有诊断。类名已知用 `HostClass`、`HostMethod`、`HostField`，类名未知用 DexKit：

```kotlin
@QueryGroup("ads")
object AdQueries {
    private const val SPLASH = "com.bytedance.ies.ugc.aweme.commercialize.splash.show.SplashAdActivity"

    object SplashPage : HostClass(SPLASH)
    object SplashCreated : HostMethod(SPLASH, "void onCreate(android.os.Bundle)")
}
```

用 `@Requires(queries = [AdQueries.SplashPage::class])` 声明后，经 `queries.clazz(...)`、`queries.method(...)`、`queries.field(...)` 取得。

## 2. 按名读取

`Members` 在对象的实际类里按名字找方法或字段，结果按类缓存：`call(对象, 名字, 参数...)`、`callOrNull`、`fieldOrNull`、`set`。只在下面的情况用它：对象由抖音交给模块，它的类名被混淆，成员名没有。例如 `AccountProxyService.userService()` 返回的账号服务。

抖音的数据模型越来越多地混淆字段名，但 JSON 里的名字留在 `@SerializedName` 注解中。`fieldOrNull`、`typeOrNull` 和 `set` 先找 Java 字段名，没有时再按 JSON 名找；`serializedOrNull` 的顺序相反，两者可能指不同字段时用它。

`copyOf(对象)` 得到一份字段相同的副本，不运行构造器：抖音 41.7 起，一些类的构造器被内联后整个消失。

功能因此不能假定抖音的类有构造器可挂，也不能凭构造器的参数、字段的 `final` 或字段的声明顺序认出成员。按下面的次序另找依据：对象自己的方法（聊天列表的适配器能回答某个位置是哪条消息），返回该类型的方法（评论按钮的状态），`getObjects()` 列出的值的次序，单例类中类型为自身的静态字段。旧版本仍有构造器时保留原来的途径；两种都没有就让安装失败，不要悄悄什么也不做。

### 抖音自己画的消息行

聊天里的一行有两种：由普通视图组成的，和由抖音自己的引擎（FlareUI）画在单个 `FlareUIHostView` 里的。用哪一种由抖音按账号和消息决定。后一种没有气泡、文字等子视图，按类名在行里找视图什么也找不到，也不会报错，所以往消息行里加东西的功能两种都要处理：

- `drawnRows()` 给出 `DrawnRows`：`row in rows` 判断是不是这种行，`bubbleOf(holder)` 给出气泡在行内的位置，尚未画出或没有气泡（如日期）时为 `null`。`holder` 由 `watchHolders` 提供。
- 要加的东西继承 `RowOverlay`，放在行的叠加层里，每次布局后重新定位，由 `RowOverlays` 保管并在功能停用时移除。消息下方的一行字用 `RowLine`，几个功能的行会依次排开。
- 叠加层收不到触摸，需要点击的功能挂 `TouchDrawnRow` 自己转交。

### 红包

以下来自对抖音 41.7 与 41.8 代码的阅读，两个版本一致；没有逐种在真机上验证。

红包消息的 `message_type` 是 74，节日等新样式是 140 并以 `aweType` 14000–14002 区分。内容 JSON 里有用的键：

| 键 | 含义 |
|---|---|
| `order_no` | 订单号，领取与查询都用它 |
| `redpacket_type` | 种类：0 拼手气，1 普通群红包，99 私聊，107 专属；2、5、68、69 节日祝福，3、6 节日口令，7 面对面；66、67 互换（要回赠）；101、102 视频，103 直播，104 分享 |
| `open_mode` | 打开方式：0 直接打开，1 口令，2 语音，3 拍照 |
| `open_command` | 口令原文 |
| `recv_user_ids` | 专属红包的领取人，内容是写成文字的 JSON 数组 |

`im/redpacket/info/`（`getRedPacketInfo`）查询状态，`im/redpacket/open/`（`openRedPacket`）领取，`im/redpacket/detail/` 列出领取记录。金额的单位都是分。

- `info` 与 `open` 的回答在 `info` 字段里给出 `is_over_due`（过期）、`is_all_recv`（领完）、`is_recall`（撤回）与 `cur_user_recv_amount`（自己领到的金额）。
- `open` 另给出 `open_status`：1 成功，2 早已领过，3 失败，4 领完，5 过期，6 见 `biz_code` 与 `biz_msg`。
- **口令由服务端发送**：收到带消息 ID 的 `open` 就以用户的名义把口令发到聊天里，红包已经结束时也一样。所以口令红包必须先用 `info` 确认还能领。
- 抖音会重新拉取历史消息，清除数据后尤其多。它们和新消息走同一个方法，只能用消息的时间区分。

## 3. 实现抖音的接口与抽象类

- 接口用 `HostProxy.create(类型) { method, arguments -> ... }`，接口的类来自查询。`hashCode`、`equals` 和 `toString` 它自己回答；返回 `null` 时按返回类型换成 0、`false` 或抖音那一份 `Unit`。
- 抽象类用 `HostSubclass(父类, 构造器参数, 要覆盖的方法).newInstance(handler, 参数...)`。它在运行时写出一个很小的 DEX（`SubclassDex`），用 `InMemoryDexClassLoader` 以抖音的加载器为父加载。被覆盖的方法只能有对象参数，返回 `void`、`boolean` 或对象。旧版为此带着 dexmaker 库，现在不需要了。

## 4. ClassLoader

- 模块代码由框架（或 Zygisk 的 `InMemoryDexClassLoader`）加载，看不到抖音的类；查询一律用宿主的 ClassLoader 解析。
- 宿主打了热修复时，`attach` 之后运行的可能是另一个加载器，所以查询与宿主服务都用 `app.classLoader`，不用框架在加载时给的那个。
- 抖音自带 Kotlin 标准库，与模块的不是同一份：不能把模块的 Kotlin 函数对象直接交给抖音，要用 `Proxy` 实现抖音那一份 `kotlin.jvm.functions.FunctionN`。
- `core/host/host-prefixes.txt` 列出宿主的包名前缀。`checkBoundaries` 用它拒绝 import，`checkApkContents` 用它确认 APK 里没有抖音的类。

## 5. 宿主服务

`:core:host` 的 `HostServices` 集中提供对抖音运行时对象的访问。只有能力处理器与事件源拿得到它，功能要对抖音做动作就调用能力。

| 成员 | 内容 | 线程 |
|---|---|---|
| `account()` | 当前账号的用户 ID、昵称、`secUid` 与头像网址，未登录时为 null | 主线程 |
| `im()` | IM SDK 当前登录的用户 ID 与客户端，未就绪时为 null | 任意 |
| `folder(name)` | 模块在抖音私有目录里的一个文件夹 | 任意 |

规则：

- 账号是边界。账号切换时，所有与账号相关的缓存失效；处理器每次调用都重新取服务对象，不跨账号持有。
- 获取路径优先使用没有混淆的稳定入口。

## 6. 模块资源

模块的字符串与 WebUI 页面都在模块 APK 里。在抖音进程中使用它们时：

1. 加载器提供模块 APK 的可读路径（见 [04](04-loaders.md#1-三种入口一览)）：XP82 为 `modulePath`；API 102 为 `moduleApplicationInfo.sourceDir`；Zygisk 为原生层写入 `code_cache` 的副本。
2. 用该路径构建一个**独立的** `Resources`：首选 `PackageManager.getResourcesForApplication(ApplicationInfo)`，其中 `sourceDir` 与 `publicSourceDir` 指向该 APK；不可用时退回到新建 `AssetManager` 并 `addAssetPath`。不注入抖音自己的 `Resources`，所以模块资源 ID 与抖音互不干扰，抖音的 `AssetManager` 也不被改动。
3. 语言覆盖时，用新的 `Configuration` 重建这个 `Resources`。
4. 构建身份检查：构建时把构建 ID 同时写进 dex 中的常量与 APK 的 `assets/build-id`。读取到的 `assets/build-id` 必须与已加载 dex 中的常量一致，否则资源 ID 可能错位。不一致时拒绝使用模块资源，配置界面不可用，并写失败记录。
5. WebUI 页面经同一个 `Resources` 的 `AssetManager` 读取 `assets/webui/index.html`。

资源包 ID 设为 `0x79`（aapt2 `--allow-reserved-package-id --package-id 0x79`）。正常路径不注入宿主，用不到它；保留它是为了在必须向宿主 `Resources` 注入时（例如以后需要在抖音原生 View 中直接引用模块资源）不与抖音的 `0x7f` 冲突。

## 7. 隐藏 API

- 模块不豁免隐藏 API，也不引入 HiddenApiBypass 依赖。
- 用到隐藏成员的地方很少：模块资源的 `addAssetPath` 退路（`ModuleResources`），以及 Zygisk 入口对 `LoadedApk.makeApplication*` 的反优化。
- 前者取不到时模块资源不可用，并写失败记录；后者取不到时只记日志，启动照常继续。

## 8. 边界规则

- 反射缓存以 ClassLoader 为键的一部分（弱引用），不能只用类名做键。
- `Class`、`Method`、`Field` 与宿主对象不落盘、不跨进程、不跨账号。
- 任何模块都不得 import 宿主包（`checkBoundaries` 检查）。
- 宿主对象不进入能力的请求或响应模型。
