# Big Market API Contracts

共享 Dubbo 接口、请求／响应 DTO 与 `ApiResponses`。这是七服务依赖的 JAR，不是 HTTP 启动器。

- account 提供积分、活动配额、奖励操作、P/G 预留和权益合同。
- market／chatbot 等 Owner 的内部 RPC 延续原操作凭据；超时 UNKNOWN 通过原号查询／对账，不盲目重新执行。
- Docker 内部凭证由 `big-market-starter-dubbo` Filter 处理；用户／运营敏感入口仍要求各自当前身份与权限，不能把内部服务令牌当作用户授权。

接口实现与表归属见 [MICROSERVICES](../docs/MICROSERVICES.md) 和 [DAO ownership](../docs/microservices-dao-ownership.md)；幂等与终态见 [data-and-outbox](../docs/data-and-outbox.md)。
