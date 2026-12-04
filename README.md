# 伴侣SDK

面向 Android 开发与测试人员的手机端网络请求查看工具。目标 App 接入仅用于 debug 构建的 SDK 后，可在同一台手机的伴侣 App 中查看请求与响应；后续的 VPN 模式可按包名观察未接入 SDK 的 App 流量。

| 文档 | 内容 |
| --- | --- |
| [产品需求](docs/requirements.md) | 定位、范围、功能、验收标准 |
| [产品流程图](docs/product-flows.md) | 用户操作、数据流、异常流程 |
| [目标 App SDK 接入](docs/sdk-integration.md) | 构建接入、网络库适配、自动接收与验证 |
| [VPN 模式](docs/vpn-mode.md) | 权限、抓取能力、实现边界与验收 |

## 当前工程

| 模块 | 用途 |
| --- | --- |
| `sdk-core` | 日志数据模型、接收接口和敏感字段遮盖规则 |
| `sdk-okhttp` | OkHttp 应用拦截器，记录方法、脱敏 URL/请求头、状态、响应头、耗时和失败类型 |
| `sample` | 安装后点击按钮发送测试请求，在界面显示 SDK 产生的记录 |

## 通过 JitPack 发布和接入

将本目录作为[独立公开 GitHub 仓库](https://github.com/Poul-xtf/partner-log-sdk)的根目录上传（不要把上层 `app-log` 目录作为仓库根目录）。`sdk-core` 和 `sdk-okhttp` 已配置 `release` AAR 与源码包发布；`sample` 不发布。JitPack 使用仓库的 Git 标签作为版本号。

1. 在 GitHub 创建公开仓库并推送本目录的源码；确认 `gradlew` 可执行，且 `gradle/wrapper/gradle-wrapper.jar` 已提交。不要提交 `local.properties`、构建产物或本机缓存。
2. 创建并推送版本标签，例如 `v0.1.1`。在 [jitpack.io](https://jitpack.io/#Poul-xtf/partner-log-sdk) 输入 `Poul-xtf/partner-log-sdk`，选择该标签并点击 **Get it**，等待两个库模块构建成功。
3. 接入方在 `settings.gradle.kts` 的 `dependencyResolutionManagement.repositories` 中加入 JitPack：

```kotlin
maven { url = uri("https://jitpack.io") }
```

然后在目标 App 模块中只对 Debug 变体添加依赖：

```kotlin
dependencies {
    debugImplementation("com.github.Poul-xtf.partner-log-sdk:sdk-okhttp:v0.1.1")
}
```

`sdk-okhttp` 的发布元数据会传递 `sdk-core` 和 OkHttp 依赖；不需要单独声明 `sdk-core`。接入代码仍应只放在 `src/debug` 源集，Release 源集提供不引用 SDK 的空实现。若 JitPack 构建失败，打开对应标签的构建日志；先在本机运行下列验证命令。

```sh
./gradlew :sdk-core:publishReleasePublicationToMavenLocal :sdk-okhttp:publishReleasePublicationToMavenLocal
```

SDK 使用 Kotlin 1.9.22、Android Gradle Plugin 8.10.1 和 Gradle 8.11.1 构建，供使用 Kotlin 1.9 编译器的目标 App 接入。使用 JDK 17 和本机 Android SDK，运行 `./gradlew :sdk-core:testDebugUnitTest :sdk-okhttp:assembleDebug :sample:assembleDebug` 验证。首次打开工程时，Android Studio 会创建本机的 `local.properties`；当前机器已配置。

`sdk-core` 提供 `PartnerLink.sink`：目标 debug 包产生网络日志时，SDK 使用有界异步队列自动发送到同机伴侣 App 的 ContentProvider，无需配对或手动开始采集。伴侣 App 未安装或队列已满时丢弃日志，不改变原网络请求。release 包内即使误创建 `PartnerLink` 也不会发送，但推荐只在 debug 源集中接入。

```kotlin
// 仅放在目标 App 的 src/debug 源集中，PartnerLink 保持为进程级实例。
val link = PartnerLink(applicationContext)
val client = OkHttpClient.Builder()
    .addInterceptor(DebugNetInterceptor(link.sink, maxResponseBodyBytes = 8 * 1024))
    .build()
```

示例 App 点击“Send test request”即可生成本机测试请求并自动发送到伴侣 App，可用于同机验证。当前没有 VPN 模式。

`DebugNetInterceptor` 可在 debug 构建中显式启用文本响应正文预览：

```kotlin
DebugNetInterceptor(sink, maxResponseBodyBytes = 8 * 1024)
```

请求详情会显示脱敏后的 URL 查询参数。Debug 构建还会默认限量采集 JSON 或表单请求正文（最多 8 KiB），遮盖常见令牌和密码字段；可用 `maxRequestBodyBytes = 0` 关闭。文件、流式、压缩或超出上限的请求正文不会展开，详情会说明原因。采集只在请求实际写出时进行，不会为了日志再次发送请求。

默认值为 `0`（不采集正文），最大可配置值为 64 KiB。仅预览文本、JSON 和 XML；二进制、未知类型和事件流会标记为未采集。`NetworkLog.responseBodyPreview` 保存预览，`responseBodyTruncated` 表示截断，`responseBodyNote` 说明未采集原因。示例配置采集前 8 KiB；同机传输最多保留 32,768 个字符，达到任一上限都会标记为截断。预览可能包含业务数据或个人信息，启用前应按目标 App 的数据规则决定是否需要额外遮盖。SDK 会单独限量读取 JSON 响应（最多 64 KiB）的顶层 `code` 字段，非 `0` 时记录在 `businessCode`，即使正文预览未启用也会生效。伴侣 App 优先显示业务错误码，并单独保留 HTTP `statusCode`；超出限额、正文不完整或不是 JSON 时仍显示 HTTP 状态。
