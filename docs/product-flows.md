# Android 网络调试伴侣产品流程图

## 用户选择采集模式

```mermaid
flowchart TD
    A[目标 debug 包接入 SDK] --> F[操作目标 App]
    F --> G[SDK 自动发送结构化请求记录]
    G --> H[伴侣 App 展示列表与详情]
    I{无法接入 SDK，使用 VPN 模式?} -- 否 --> J[展示 SDK 接入说明]
    I -- 是 --> K[说明可见范围与 VPN 冲突]
    K --> L[系统 VPN 授权]
    L --> M{授权成功?}
    M -- 否 --> N[保留未采集状态]
    M -- 是 --> O[仅选定包进入本机 VPN]
    O --> P[转发流量并解析可见信息]
    P --> H
    H --> Q[查看或清空记录]
```

## SDK 模式的数据流

```mermaid
sequenceDiagram
    actor U as 开发者
    participant T as 目标 App debug 包
    participant S as debug SDK 适配器
    participant I as 本机跨进程接收端
    participant C as 伴侣 App
    U->>T: 操作目标 App
    T->>S: 发起网络请求
    S->>T: 原样继续网络调用
    S-->>I: 异步发送受限大小的日志记录
    I->>I: 校验调用方包名、UID、debug 标记和签名
    I-->>C: 本地存储并更新列表
    C-->>U: 显示请求详情
    Note over S,I: 接收端不可用时丢弃或有限缓冲日志，不阻塞原请求
```

## VPN 模式的数据流

```mermaid
flowchart LR
    T[选定包名的目标 App] --> V[Android VpnService TUN]
    V --> F[本机协议解析与转发]
    F --> N[真实网络]
    N --> F
    F --> V
    V --> T
    F --> L[本地连接日志]
    L --> UI[伴侣 App 列表]
    X[其他未选 App] --> N
```

VPN 路径中的“解析”只表示解析流量中实际可见的数据。HTTPS 正文默认是密文；普通 VPN 模式不显示请求路径、请求头或正文。包名允许列表需要在建立 VPN 前设置，切换目标包需重建 VPN 连接。

## 异常与退出流程

| 事件 | 用户可见结果 | 系统处理 |
| --- | --- | --- |
| 目标 App 未接入 SDK | 显示“等待日志”与接入指引 | 不显示虚构的连接状态 |
| SDK 发送失败 | 提示日志源断开或最近接收时间停滞 | 目标网络请求继续；有限缓冲后丢弃日志 |
| VPN 授权被拒 | 返回目标页，状态为未采集 | 不建立 TUN，不记录流量 |
| 系统撤销 VPN 或另一 VPN 接管 | 采集终止提示 | 关闭文件描述符和转发资源 |
| 目标 App 卸载或包名错误 | 提示重新选择包名 | 不创建无目标的全局 VPN |
| 用户清空 SDK 日志 | 请求列表清空 | 删除本地历史；SDK 仍会发送后续新请求 |

Android 系统的 [VpnService](https://developer.android.com/reference/android/net/VpnService)要求用户授权，且同一时间通常仅有一个活动 VPN。按应用的允许列表见 [VPN 开发指南](https://developer.android.com/develop/connectivity/vpn)。
