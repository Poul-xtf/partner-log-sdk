# 目标 App 的 debug SDK 接入说明

## 适用范围与工作原理

SDK 模式适用于能修改目标 App 构建配置与网络客户端的团队。开发者只在 debug 构建接入 SDK。SDK 从目标 App 自己的网络调用中生成日志，通过同机跨进程通信送到伴侣 App。该路径不使用 VPN、代理证书或电脑连接。

当前工程已提供 `sdk-core` 和 `sdk-okhttp` 两个 Android Library 模块；`DebugNetInterceptor` 把一条请求记录交给调用方提供的 `NetworkLogSink`。`PartnerLink.sink` 可把日志异步发给同机伴侣 App。若 App 使用多个 `OkHttpClient`，每个需要记录的客户端都要接入；WebView、Cronet、原生 socket 和其他网络库另行适配。可选的文本响应正文预览已实现。

## 开发顺序与首个交付物

目前已建立可独立编译和引用的 Android Library SDK、OkHttp 拦截器与同机自动接收通道，并提供示例 App 验证。VPN 模式仍属后续阶段。

| 顺序 | 交付物 | 完成标志 |
| --- | --- | --- |
| 1 | SDK 工程骨架：`debug-net-core`、`debug-net-okhttp`、示例 App | 目标 App 能通过 `debugImplementation` 引用 SDK，示例 App 可构建 |
| 2 | SDK 的 OkHttp 拦截器与日志模型 | 示例 App 发起成功和失败请求，SDK 生成结构化记录且不改变原请求结果 |
| 3 | SDK 发送队列与通信协议、伴侣 App 最小接收服务 | 同一台手机上，示例 App 的一条记录能到达伴侣 App |
| 4 | 伴侣 App 的列表、详情和本地存储 | 开发者能在手机上查看、筛选和清空日志 |
| 5 | 正文预览、导出及其他网络库适配 | 大正文和流式请求仍能安全运行，记录标明采集限制 |

SDK 仍可使用自定义 `NetworkLogSink` 单独验证拦截器；若要显示在伴侣 App 中，使用 `PartnerLink.sink`。对外提供的 AAR/API 尚未固定版本。

## 接入前提

1. 手机已安装伴侣 App；目标 App 与伴侣 App 位于同一 Android 用户或工作资料空间。
2. 目标 App 的 debug 变体可以修改 Gradle 依赖和网络客户端初始化。
3. 团队确定日志中哪些字段允许采集，并保留 SDK 默认的敏感字段遮盖规则。

## 构建接入草案

SDK 发布到 JitPack 后，目标 App 在 `settings.gradle.kts` 的 `dependencyResolutionManagement.repositories` 中加入 `maven { url = uri("https://jitpack.io") }`，然后在 App 模块中添加仅用于 debug 变体的依赖：

```kotlin
dependencies {
    debugImplementation("com.github.Poul-xtf.partner-log-sdk:sdk-okhttp:v0.1.1")
}
```

`sdk-core` 会通过 `sdk-okhttp` 自动传递。SDK 工程内的 `sample` 仍使用本地模块依赖进行开发验证。

SDK 建议通过 debug 专用源集接入，确保 release 代码不引用 debug 类。当前可用 API 示例：

```kotlin
// src/debug/.../DebugNetworkSetup.kt
fun configureDebugClient(builder: OkHttpClient.Builder): OkHttpClient.Builder {
    return builder.addInterceptor(DebugNetInterceptor(partnerLink.sink, maxResponseBodyBytes = 8 * 1024))
}
```

`partnerLink` 应是目标 App 中长期存活的 `PartnerLink(applicationContext)` 实例。目标 App 的通用代码通过变体注入或接口调用 `configureDebugClient`，release 变体提供不添加拦截器的实现。正文预览默认关闭，启用后可能包含业务数据和个人信息，需按目标 App 的规则进一步遮盖。不要为了记录日志修改服务器证书校验，也不要把调试证书信任配置带入 release 构建。

## 自动接收

1. 同一设备、同一 Android 用户空间安装伴侣 App 和接入 SDK 的目标 debug 包。
2. 在目标 App 的 OkHttpClient 中使用 `DebugNetInterceptor(partnerLink.sink)`。
3. 目标 App 发起新请求后，SDK 自动通过 ContentProvider 发送日志；伴侣 App 自动按系统确认的包名归类显示，无需配对、输入包名或点击开始采集。

单条消息是版本化 JSON，长度上限 64 KiB；SDK 队列最多 100 条，伴侣 App 私有数据库最多保留 200 条。接收端核对 Binder 调用方包名、UID、debug 标记和签名。任何安装于同一用户空间的 debug 包都可按此协议发送自己的日志；不能把“使用了 SDK”作为接收端可验证的身份凭据。

## 一条请求的记录格式

| 字段 | 说明 |
| --- | --- |
| 会话 ID、记录 ID、目标包名 | 关联采集会话与记录来源 |
| 时间、方法、URL、协议 | 列表与筛选的基本信息 |
| 请求头、响应头 | 在采集前应用遮盖规则 |
| 请求体、响应体 | URL 查询参数自动展示；JSON 和表单请求正文默认限量采集并遮盖常见敏感字段；响应正文预览可选开启，均有大小上限 |
| 状态码、开始与结束时间、耗时 | 成功或 HTTP 错误都要记录 |
| 异常类型、错误信息 | DNS、连接、超时、TLS 等失败原因 |
| 采集限制标记 | 未读取正文、二进制、一次性流、超限、被遮盖等 |

拦截器必须保持原请求语义：请求和响应体不能为记录日志而被消耗或重新发送；当前在 JSON 请求实际写出时限量复制字节，并使用 `peekBody` 有界预览文本响应。文件、流式和二进制正文只记录元数据或限制说明。预览可能增加目标网络线程等待时间，接入时应评估目标接口。IPC 发送使用有界后台队列，不等待伴侣 App 界面刷新。伴侣 App 不可用时，原请求照常执行。

## 隐私与安全默认值

- 默认遮盖 `Authorization`、`Proxy-Authorization`、`Cookie`、`Set-Cookie`，以及可配置的业务令牌字段；遮盖发生在离开目标进程之前。
- 正文采集默认关闭或限制在较小的可配置上限；图片、视频、文件、压缩或未知格式不展开为文本。
- 日志仅发往固定的同机伴侣 App；接收端验证调用方系统身份和 debug 标记，记录来源包名。用户可以清空历史。
- 导出仍沿用遮盖后的内容，不自动将原始密钥写到文件中。

## 接入验证

1. 安装伴侣 App 和目标 debug 包，在目标 App 中发起新请求。
2. 发起成功请求、服务器返回错误的请求、超时或断网请求；确认三种记录均出现，且原 App 行为不变。
3. 发起包含 Authorization 或 Cookie 的请求，确认详情、复制和导出均显示遮盖值。
4. 测试大响应、二进制响应、流式请求；确认记录标记限制，目标 App 不发生额外内存增长或请求重试。
5. 卸载或关闭伴侣 App，再发起请求；确认目标 App 仍正常工作。构建 release 包，确认未初始化 debug 日志能力。

## 常见问题

**列表没有记录。** 先确认目标 App 使用的是 debug 包，当前网络调用经过已安装拦截器的客户端，并查看伴侣 App 的最近接收时间。

**为什么只看到部分请求。** 第一版只覆盖已接入的 OkHttp 客户端。WebView、Cronet 或其他网络栈需要对应适配器。

**是否需要 HTTPS 调试证书。** SDK 模式不需要。它在请求加密前、响应解密后由目标 App 自己记录可读取的数据。
