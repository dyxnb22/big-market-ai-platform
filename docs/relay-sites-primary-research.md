# 两个公益站的积分与 API 实现调查

访问日期：2026-10-03。用于 Big Market 扩展方向讨论；这是只读研究记录，未执行登录、注册、签到、兑换、游戏入场、模型调用或捐赠操作。

## 证据边界

本研究读取了站点公开 HTML、静态前端资源和无需认证的 GET 配置接口，并沿站点直链查阅官方文档、公开源码。主代理另在用户已登录的 Chrome 中正常导航和只读观察；下文明确标出这些现场观察，不收录用户身份、余额、API Key 或个人配置。

- **公开现场可确认**：来自站点当时返回的公开页面、配置或前端资源。
- **Chrome 现场可确认**：主代理在用户已登录页面看到的具体界面与状态。
- **源码可确认**：固定公开 commit 的实现；不能自动等同于线上部署版本。
- **设计推断**：根据以上事实提出的项目建议。
- **未确认**：实际后端部署配置、具体上游、真实计费结果、全部线上功能启用状态等。

网页阅读工具无法打开两个站的主页，随后通过普通匿名 HTTPS GET 成功读取。搜索引擎未返回两个域名的相关结果，因此框架身份采用站点直接证据。未尝试绕过认证或访问管理站。

## 1. 两个站的产品身份不同

| 项目 | Naoya | 悠哉公益站 |
| --- | --- | --- |
| 公开现场身份 | 首页 HTML 为 New API；公开配置的站名为 Naoya | 首页 HTML 为 NonbiriAPI；公开配置的展示名为悠哉公益站 v1.0.0-rc.5 |
| 直接关联源码 | QuantumNous/new-api | waiting-here/NonbiriAPI |
| 上游产品结构 | AI 网关、用户额度、渠道管理和使用控制台 | 用户自有端点/模型管理、统一 API 接入、公益捐赠资源与游戏活动 |
| 可确认的身份入口 | Discord OAuth 与服务器成员验证已启用；GitHub/LinuxDO OAuth 关闭 | 官方条款要求 Discord 登录及指定服务器成员/身份组条件 |
| 线上版本边界 | status 的 version 为空，无法固定部署 commit | rc.5 出现在可配置展示名中；仓库最新公开 tag 仍为 rc.4，不能凭展示名定位构建 |

Naoya 的 HTML、status 中的 docs_link、线上前端内的 GitHub 链接共同指向 New API。[Naoya 首页](https://gw.naoya.kdns.fr/)、[公开 status](https://gw.naoya.kdns.fr/api/status)、[线上 JS](https://gw.naoya.kdns.fr/static/js/index.aca75d36d1.js)。

悠哉的公开服务条款明确说明其基于 NonbiriAPI，并直接链接作者仓库；因此不是仅凭界面外观识别框架。[悠哉首页](https://nonbiri.sweet-home.io/)、[公开配置及服务条款](https://nonbiri.sweet-home.io/api/config)、[NonbiriAPI 官方仓库](https://github.com/waiting-here/NonbiriAPI)。

源码阅读固定为：NonbiriAPI **0d721c39724eb361596f09facebfee5fd8b02c86**，提交时间 2026-10-02 02:16:22 UTC；New API **1a4166d8e8ba9802d2ca56fe8ecf0ed5404e80d5**，提交时间 2026-10-01 11:50:53 UTC。[Nonbiri commit](https://github.com/waiting-here/NonbiriAPI/commit/0d721c39724eb361596f09facebfee5fd8b02c86)、[New API commit](https://github.com/QuantumNous/new-api/commit/1a4166d8e8ba9802d2ca56fe8ecf0ed5404e80d5)。Nonbiri 发布 tag 为 [v1.0.0-rc.4](https://github.com/waiting-here/NonbiriAPI/releases/tag/v1.0.0-rc.4)，未发现 rc.5 tag。

## 2. Naoya：额度驱动的 API 网关

### 现场事实

公开 status 返回 checkin_enabled=true、quota_display_type=USD、quota_per_unit=500000，且总体注册开放、密码注册关闭、Discord OAuth 和 guild 验证开启。这些是该站当时配置，不是 New API 默认值。[Naoya status](https://gw.naoya.kdns.fr/api/status)。

公开 pricing 当时只有两条自定义 Gemini 模型名，default 分组倍率为 1，计费模式为 tiered_expr，表达式为 tier("base", fixed(1))；公开支持入口为 POST /v1/chat/completions。只能确认配置中给出的模型名和固定金额规则，不能由这些名称判断实际 Google 上游型号或验证调用效果。[Naoya pricing](https://gw.naoya.kdns.fr/api/pricing)。

主代理 Chrome 观察到：个人资料页 /profile 有每日随机额度签到、余额达到额度阈值后停止发放、签到月历和累计统计；控制台侧栏包含 API 密钥、使用/审计/任务日志、钱包、个人资料和安全与访问。尚未读取到本报告可引用的实际签到区间和兑换规则。[Naoya 个人资料](https://gw.naoya.kdns.fr/profile)。

主代理 Chrome 另确认钱包 /wallet 的在线充值未启用，兑换码与邀请奖励转移控件当前不可用；UI 说明管理员尚未确认平台条款。推荐计划仍有展示，不能写成当前支持充值、兑换或领取邀请奖励，USD 样式也不能解释为可兑现金价值。[Naoya 钱包](https://gw.naoya.kdns.fr/wallet)。

### 上游如何实现

New API 的主项目是 Go/Gin 后端与 React 控制台，提供多协议 AI 接入、渠道优先级/权重、重试、多上游密钥、额度、使用日志和定价。它支持多种数据库与可选 Redis；**不能据此认定 Naoya 实际用了哪一种数据库或部署方式**。[固定源码 README](https://github.com/QuantumNous/new-api/blob/1a4166d8e8ba9802d2ca56fe8ecf0ed5404e80d5/README.md)。

上游签到模型按 user_id + checkin_date 建唯一索引，随机奖励后增加用户 quota。额度预占模块提供数据库条件更新与 Redis Lua 原子预占。它们说明额度与并发控制的机制，但该固定源码签到配置未含线上可见的额度阈值字段，进一步表明部署版本或修改尚不能完全对齐。[签到模型](https://github.com/QuantumNous/new-api/blob/1a4166d8e8ba9802d2ca56fe8ecf0ed5404e80d5/model/checkin.go)、[签到配置](https://github.com/QuantumNous/new-api/blob/1a4166d8e8ba9802d2ca56fe8ecf0ed5404e80d5/setting/operation_setting/checkin_setting.go)、[额度预占](https://github.com/QuantumNous/new-api/blob/1a4166d8e8ba9802d2ca56fe8ecf0ed5404e80d5/model/quota_reserve.go)。

未确认 Naoya 的资源捐赠回馈、社区积分兑换、推荐奖励和游戏功能；上游具有某功能不代表该站已启用。

## 3. 悠哉：积分、资源贡献、游戏和 AI 消费构成一个循环

### 现场与源码启用状态

主代理 Chrome 确认 /credits 展示通用积分与游戏积分两个钱包，各资产流水独立；/games 第一屏的池塘垂钓、连连看、三人猜拳均为开放；/activities 的限时活动“垂钓手记”显示进行中，并可见每日游戏低保、疯狂星期四入口文案。[积分记录](https://nonbiri.sweet-home.io/credits)、[游戏中心](https://nonbiri.sweet-home.io/games)、[活动中心](https://nonbiri.sweet-home.io/activities)。

线上前端存在六个游戏路由：/games/fishing、/games/linklink、/games/rps、/games/bidding、/games/likes、/games/blackjack；likes 的用户产品名是回合制战斗小游戏。另有 /activities/picture-book、/activities/lake-notes、/activities/fat-fish。**路由存在不等于当前开放**；竞拍、回合制战斗、Blackjack、绘本和 Fat Fish 的本次线上启用状态未确认。[线上路由 JS](https://nonbiri.sweet-home.io/assets/index-BVhz7ouU.js)。

主代理 Chrome 的 /charity 展示公益模型目录、我的捐赠、提交捐赠，并说明用户用自己的 CallerKey 直接调用公益模型，不必先添加自用端点。[公益中心](https://nonbiri.sweet-home.io/charity)。

### 两个钱包如何衔接

| 机制 | 已核验实现 | 边界 |
| --- | --- | --- |
| 通用积分 | 用于公益 API 调用；游戏净收益、新人一次性奖励可入此钱包 | 不是现金或可提现资产 |
| 游戏积分 | 游戏消费先用正的游戏余额，再用正的通用余额 | 一个钱包负余额不抵消另一个钱包的可用正余额 |
| 游戏取消退款 | 根据入场时记录的 payment.general/payment.game 退回原资产 | 不能把取消当成兑换接口 |
| 草稿纸/画笔 | 独立活动资产，用于限时绘本任务 | 不应与通用/游戏积分简单合并显示 |
| donation_credit | 累计捐赠贡献统计，用于等级和贡献榜 | 与可消费钱包余额是不同数据 |

钱包优先级和负余额规则来自 SplitGamePayment；游戏新人奖励函数固定向通用钱包入账。[资产及支付规则](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/ledger/assets.go)。四种资产及贡献统计见站点自己发布的条款和隐私说明；其中条款陈述属于运营者公开说明，不代表每项后端控制都已实测。[站点公开配置](https://nonbiri.sweet-home.io/api/config)。

钓鱼账务最能解释这个玩法：入场分别预留两种来源，正常结算把净收益记入 **通用积分**，平台/低保/星期四的分配按冻结规则分别记账；取消时分别释放两种原始来源。由此形成“游戏签到或低保 → 游戏积分 → 游戏 → 通用积分 → 公益 AI 调用”的产品循环。此循环的可实现性由源码支持，不表示任何特定入场一定盈利。[钓鱼账务构造](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/ledger/game_payments.go)、[钓鱼结算适配器](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/game/builtin/finance/fishing.go)。

### 积分来源与防重复奖励

源码支持通用/游戏两个独立签到，crypto/rand 在配置区间采样；按站点日发放，分别设余额门槛，管理员可配置一天只能二选一。签到资格与入账处于同一 SQL 事务，拒绝和失败不形成成功资格。[签到服务](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/checkin/service.go)。具体线上区间、门槛与二选一设置应以用户页面为准。

六个编译模块当前共有 **22 项新人任务，合计 60,000 通用积分**：垂钓 3 项/3,000；连连看 3 项/6,000；猜拳 3 项/8,000；竞拍 4 项/10,000；战斗 4 项/18,000；Blackjack 5 项/15,000。这是对固定源码 reward 元数据求和，不能自动当成线上承诺。[垂钓任务](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/game/fishing/config/descriptor.go)、[连连看任务](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/game/linklink/config/descriptor.go)、[猜拳任务](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/game/rps/config/descriptor.go)、[竞拍任务](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/game/bidding/config/descriptor.go)、[战斗任务](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/game/likes/config/descriptor.go)、[Blackjack 任务](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/game/blackjack/config/descriptor.go)。

防重复不是只隐藏按钮：结算适配器检查完成记录和稳定身份资格，先占一次性资格，再消耗奖励预留、记账、写入完成记录；它与游戏终态结算共享事务。身份资格表对 identity_key、kind、scope、window_key 的重复写入执行 ON CONFLICT DO NOTHING，并支持删号时保留资格，降低重注册重复领新人奖的空间。普通游戏历史清理不决定新人资格。[奖励结算](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/game/builtin/finance/onboarding.go)、[稳定资格](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/continuity/eligibility.go)、[任务进度](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/game/onboarding.go)。

### 公益资源为何能反哺积分

用户可以保存自己的上游端点、加密凭据和个人模型，通过一个 CallerKey 调用；也可捐赠授权资源，设有效期、可用模型、并发/RPM、调用/积分/Token 限额和循环窗口，供公益模型选钥。个人自用与公益调用共用物理密钥的并发约束，公益预算另行核算。[官方项目说明](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/README.md)、[公益选钥](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/charity/dispatch_key.go)、[请求与限额预留](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/charity/service.go)。

公益请求受理时冻结模型价格、折扣和捐赠回馈参数。按次模式按逻辑请求结算，重试不直接变成多次消费者收费；按 Token 模式分别计算未缓存输入、缓存写入、缓存读取和输出。尚未开始响应的尝试费用和回馈为零；缺少可信用量时采取预留额度的保守结算并不发回馈。流式响应已开始后的断线不能笼统视作全额退款。[公益价格与结算](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/charity/service.go)。

消费者请求先预留通用积分，终态再结算或释放；成功贡献可触发 NewDonorReward，给捐赠者通用积分并更新累计贡献。消费者价格与捐赠回馈有独立参数：记账上消费者消费到平台账户，回馈由 external 账户发行，不能直接理解为同一笔支付的固定分成。为限制自刷，普通公益调用选钥排除调用者自己的捐赠密钥；当前 6 级协管有源码定义的例外。[请求账务](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/claim/ledger_accounting.go)、[消费与回馈账务构造](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/ledger/constructors.go)、[本人捐赠排除](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/charity/self_donation.go)。

### 游戏、活动、报价与兑换的扩展机制

源码实现每日低保、星期四资金池和独立贡献/净收益榜，并支持可选积分贷款，其账务表现为两个站内钱包的资产变动：报价绑定用户、有效 60 秒，确认时给游戏钱包入账并立刻扣通用钱包，可能形成负通用余额；默认 10,000 本金示例是 9,000 游戏积分到账、13,000 通用积分扣除。此数字属于源码默认示例，线上是否启用或采用该参数未确认。[活动与贷款契约](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/docs/api-contract.md#59-loans-and-leaderboards)、[贷款实现](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/activities/loan.go)。

限时活动有发布/隐藏、开放窗口、版本、独立资产、报价及兑换收据。Lake Notes（垂钓手记）服务器保存金币/经验/装备/当前一竿，支持跨设备和再次开放后继续；可配置金币与通用/游戏积分的四个兑换方向，各方向默认关闭。绘本将通用积分兑换为草稿纸/画笔，通过独立队列执行图像任务；它不是普通 API 路由随意生成图片。[限时活动框架与 Lake Notes](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/docs/limited-activities.md)、[绘本任务](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/docs/image-activity.md)。

六个游戏由服务端决定和结算，浏览器展示结果。源码提供开局 SHA-256 承诺、终局公开种子/凭证和独立校验器，使用 hmac-sha256-reject64-v1 随机协议。它可帮助复核已给出的结果和隐藏信息披露时机，不能仅凭可复算凭证证明服务器未挑选种子或站点无偏。[随机协议及明确限制](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/docs/game-randomness.md)。

## 4. 可借鉴的实现深度

Nonbiri 源码是一套 Go 服务嵌入 React 前端，以不同 host 隔离用户和管理站，推荐本地 SQLite 部署；不是现有 Big Market 的 Java 微服务拓扑。[架构说明](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/README.md#architecture)、[部署说明](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/docs/deployment.md)。

其可借鉴的核心是统一账务原语：以精确的有符号 128 位 milli-credit 表示积分，避免浮点累计；单事务写操作记录、分录和余额 CAS，按资产校验守恒；操作 ID、来源四元组唯一键和预留状态共同处理重放、终态消费与释放。游戏、签到、公益、兑换分别构造账务计划，无需每项功能各自随意修改余额。[精确金额](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/ledger/amount.go)、[统一账务应用](https://github.com/waiting-here/NonbiriAPI/blob/0d721c39724eb361596f09facebfee5fd8b02c86/internal/ledger/apply.go)。

以下为**设计推断**，不是对 Big Market 当前代码完成度的声明：

| 优先方向 | 从站点得到的启示 | 对 Big Market 的可能价值 |
| --- | --- | --- |
| 积分账户深化 | 可消费余额、活动资产、累计贡献分别建模；预留/结算/释放统一 | 把抽奖、签到、AI 费用和退款接入可追踪账务 |
| AI 资源平台 | 用户密钥、模型目录、公益资源、限额和贡献奖励组成完整产品 | chatbot 可成为多个消费入口中的一个 |
| 活动任务体系 | 一次性资格与奖励发放共用终态事务；配置版本冻结 | 运用已有抽奖、返利、库存和消息能力 |
| 可观察的消费 | 按模型/Token/请求定价，显示成本与原币种退款记录 | 展示业务与工程实现深度 |
| 少量互动活动 | 双钱包和小游戏提供活跃、发行与回收渠道 | 先做一个有账务意义的活动，再决定是否扩展游戏群 |

已有用户指定的服务拓扑固定约束应继续适用；这些能力首先考虑在现有账户、市场、chatbot、message-job、admin/gateway 职责内深化。研究不要求增加服务，不意味着要整体引入 Nonbiri 或改写当前前端技术。

## 5. 尚未验证与文档差异

- 没有执行模型请求、积分扣费/退款、游戏终态、签到或兑换，因此不声称两站业务闭环已运行验证。
- 没有服务器访问权限；数据库、缓存、部署节点、资源容量、实际供给与成本均未确认。
- 线上模型目录、公开站名和自定义模型名不能证明上游真实型号、所有权或可用性。
- Naoya 的部署 version 为空；Nonbiri 的 rc.5 展示名与公开 rc.4 tag/源码文档未能完全对应。上述源码证据需保留这个边界。
- 固定 Nonbiri 源码的 docs/game-modules.md 仍写 Blackjack 不增加新人奖励，而六个 descriptor 的实际代码合计 22 项/60,000；本记录以代码为准，没有把旧句当成产品事实。
- 其余功能“有源码/路由”与“Chrome 看到当前开放”应分别阅读；本记录不包含用户身份、余额、凭证和个人配置，研究未执行签到、兑换、游戏入场或配置提交。

## 6. 2026-10-03 后续 Chrome 复查

本节补充同日后续现场，保留前述固定源码与早前访问证据；没有重新定位线上部署 commit，也没有执行模型调用、签到、兑换、游戏入场或配置保存。

- Naoya 控制台现场可见分组侧栏、概览指标／趋势、API 密钥表格、创建面板的到期／配额／模型限制／IP 白名单、调用日志与签到月历。钱包仍提示在线充值未启用，兑换码与邀请奖励转移当前不可用。[概览](https://gw.naoya.kdns.fr/dashboard/overview)、[API 密钥](https://gw.naoya.kdns.fr/keys)、[调用日志](https://gw.naoya.kdns.fr/usage-logs/common)、[个人资料](https://gw.naoya.kdns.fr/profile)、[钱包](https://gw.naoya.kdns.fr/wallet)。
- Naoya 模型广场在本次加载后显示 0 个模型／未找到模型；这与早前公开 pricing 的两条记录不能直接等同，原因尚未确认。该观察不证明后台没有渠道或所有历史调用失效，也不能据首页“海量模型”文案宣称当前所有协议已实测可用。[模型广场](https://gw.naoya.kdns.fr/pricing)。
- Nonbiri 游戏中心的池塘垂钓、连连看、三人猜拳、竞标对决、回合制对战、二十一点六项均标“开放”；竞标／对战还显示部分模式开放。此前其余三项“未确认”的边界只适用于早前那次访问。[游戏中心](https://nonbiri.sweet-home.io/games)。
- 限时活动“垂钓手记”“喵帕斯的绘本”均显示进行中；常驻活动同时展示低保、星期四与游戏积分借款入口，未执行任何领取／借款／投入。[活动中心](https://nonbiri.sweet-home.io/activities)。
- 公益模型目录在当前等级／可用筛选下显示 35 项，区分按次与输入、缓存写入／读取、输出 Token 价格；该数量不是无条件的站点总模型数。API 接入显示账户 CallerKey 仅首次完整展示，自用资源／平台模型为独立管理入口。[公益模型](https://nonbiri.sweet-home.io/charity)、[API 接入](https://nonbiri.sweet-home.io/keys)、[资源](https://nonbiri.sweet-home.io/endpoints)、[模型](https://nonbiri.sweet-home.io/models)。

对 Big Market 当前代码与 UI 的差距和 Naoya 借鉴方向，另见 [最新对比](./ai-credit-platform-site-comparison.md)。新记录不包含个人身份、余额、密钥标识、调用内容或个人配置。
