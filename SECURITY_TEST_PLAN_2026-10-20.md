# XOANA 安全测试计划与执行矩阵

- **日期**：2026-10-20
- **目标**：`http://120.77.77.228`（`172.18.144.46`）
- **授权**：站点所有者授权，对本人部署的 XOANA 站点进行安全测试
- **关联报告**：[SECURITY_REPORT_2026-10-20.md](SECURITY_REPORT_2026-10-20.md)

## 1. 测试目标

验证 XOANA 在真实部署环境下的认证、授权、输入处理、业务逻辑、并发、客户端和运维配置安全性，优先发现可直接导致账号接管、数据泄露、资金/库存异常或服务器失陷的问题。

## 2. 环境与工具

| 项目 | 内容 |
|------|------|
| 前端 | Next.js 16.2.1 / React 19，生产构建 |
| 后端 | Spring Boot 3.2.3，Java 21，MySQL 8.4 |
| 反向代理 | nginx 1.28.3，HTTP :80 |
| 测试工具 | REA MCP（CDP bundle analysis、browser scenario）、Python requests、curl、OpenSSH |
| 测试账号 | 默认管理员、默认普通用户、临时 `pt_*` 测试用户 |
| 数据策略 | 使用唯一前缀的测试数据，结束后按 ID/前缀清理 |

## 3. 测试矩阵

### A. 侦察与资产

| 用例 | 结果 |
|------|------|
| 端口与服务发现（22/80/3000/8080/3306/443） | 仅 22、80 对外开放；8080/3000/3306 外部不可达 |
| 前端 bundle / 端点清点（REA） | 23 个脚本、25 个 API 端点、无 source map |
| 敏感路径（`.git`、`.env`、actuator、server-status、备份、SQL 文件） | 404/401，无泄露 |
| 默认账号/文档泄露 | 默认管理员和测试账号可登录（Critical） |
| 版本指纹 | nginx/Next.js 版本暴露（Low） |

### B. 认证

| 用例 | 结果 |
|------|------|
| 默认管理员登录 | 200，`role=ADMIN`（Critical） |
| 默认普通用户登录 | 200（Low） |
| JWT `alg=none` | 401 |
| JWT 签名篡改 / 提权 claim | 401 |
| JWT 过期时间 | 24 小时（Low） |
| 账号禁用后旧 token | 401；重新启用后恢复 |
| 登录 SQL 注入 | 401，无报错/延时 |
| 登录限速 | 8 次失败均 401，无 429（Medium） |
| 密码策略 | `123456` 可注册（Medium） |
| 用户名大小写/尾随空格 | `JACKY`、`jacky ` 均可登录（Info） |
| XML/text 内容类型登录 | 415 |
| 超大 JSON 登录体（3MB） | 被解析后返回 401（Low，资源消耗风险） |

### C. 授权

| 用例 | 结果 |
|------|------|
| 普通用户访问管理接口 | 403 |
| 匿名访问管理接口 | 401 |
| 普通用户访问 `/api/admin/session` | 403 |
| 普通用户上传图片 | 403 |
| 订单支付 IDOR | 404 |
| 订单列表隔离 | 仅本人订单 |
| 普通用户修改订单状态 | 403 |
| 注册注入 `role=ADMIN` | 被忽略，创建为 USER |
| 商品更新注入 `id`/`deletedAt` | 被忽略 |
| 尾斜杠/`;`/`%2f`/`..;/`/大小写/编码路径 | 400/403/404，无管理数据泄露 |
| `X-Original-URL`/`X-Rewrite-URL`/`X-Forwarded-Prefix` | 无绕过 |
| HEAD/OPTIONS 管理接口 | 403 |
| 方法覆盖 `X-HTTP-Method-Override` | 403 |

### D. 输入验证 / 注入

| 用例 | 结果 |
|------|------|
| 搜索/登录 SQL 注入（含时间盲注） | 无报错、无延时 |
| 分页越界/负数/超大 size | 400 |
| 路径变量类型错误 | 400 |
| 路径穿越（`/uploads/..`、媒体删除） | 400/404 |
| 搜索参数 `<img onerror=...>` | 页面标题未变，无 DOM XSS |
| `redirect=https://evil.example` 登录 | 最终跳 `/admin`，无开放重定向 |
| 联系表单/昵称原始 HTML | 存储但 React 转义，无确认 XSS（Low） |
| XML/text 请求体 | 415 |

### E. 业务逻辑

| 用例 | 结果 |
|------|------|
| 商品负价格/负库存 | 400 |
| 订单负数量/零数量 | 400 |
| 订单超库存 | 409 |
| 重复商品行合计超库存 | 409 |
| 订单总额上限 | 400 |
| 零库存下单 | 409 |
| 数量整数溢出 | 400 |
| 下架商品后支付 | 409 |
| 关闭结算后下单/支付 | 409 |
| 重复支付 | 200 幂等，库存只扣一次 |
| 支付后退款 | 库存恢复 |
| 重复退款 | 200 幂等，库存不重复增加 |
| 支付方式与下单时不一致 | 支付时方法被覆盖（Info） |
| 订单状态非法迁移 | 409 |

### F. 并发 / 竞态

| 用例 | 结果 |
|------|------|
| 5 并发支付同一订单 | 全部 200，同一 paymentId，库存只扣一次 |
| 库存 5、两笔数量 4 并发支付 | `[200,409]`，库存 1，未超卖 |
| 同一 `clientToken` 顺序/并发 2/并发 5 | 均返回同一订单 ID |
| 5 并发注册同一用户名 | 1 个 200，其余 400，无 500 |
| 20 并发文章 GET | 计数无丢失；HEAD 不增加 |

### G. 文件上传

| 用例 | 结果 |
|------|------|
| 合法 PNG | 200，`image/png` |
| 文本文件 | 400 |
| SVG（含脚本） | 400 |
| PNG 头 + HTML polyglot | 200，保存为 `.png`，以 `image/png` 提供（Low） |
| 超过 10MB | 413 |
| 文件名路径穿越 | UUID 重命名，不可控 |
| 非管理员上传 | 403 |

### H. 客户端

| 用例 | 结果 |
|------|------|
| JWT 存储 | `localStorage["xoana-store"]`（Low） |
| 管理页 SSR 泄露 | `/admin` 等仅返回页面壳，无数据 |
| DOM XSS（搜索参数） | 未执行 |
| 开放重定向 | 未发现 |
| 点击劫持 | 缺少 X-Frame-Options/CSP（Medium） |
| CORS 恶意 Origin | 403/无 ACAO |
| 缓存头 | 敏感 API `no-store` |

### I. 传输与配置

| 用例 | 结果 |
|------|------|
| HTTPS | 443 未开放（High） |
| 安全响应头 | 缺少 CSP/XFO/XCTO/Referrer-Policy/Permissions-Policy/HSTS（Medium） |
| 版本信息 | `Server`、`X-Powered-By` 暴露（Info） |
| TRACE | 405 |
| Host 头注入 | 无跳转/无绝对 URL 影响 |
| 请求体大小 | nginx 全局 12m，公共 JSON 接口无独立限制（Low） |

### J. 基础设施

| 用例 | 结果 |
|------|------|
| SSH root 登录 | `permitrootlogin yes`（High） |
| SSH 密码认证 | `passwordauthentication yes`（High） |
| fail2ban | 未安装 |
| UFW | 未启用 |
| MySQL 暴露 | 仅 127.0.0.1:3306 |
| 自动安全更新 | `unattended-upgrades` enabled |
| 文件权限 | `/etc/xoana/backend.env` 640 root:rahemoth |

### K. 依赖

| 用例 | 结果 |
|------|------|
| `pnpm audit --prod` | 56 条公告：3 Critical / 30 High / 20 Moderate / 3 Low（High） |
| Next.js Critical 公告 | 3 条 RCE，修复版本 >=16.3.3 / >=16.3.6 |
| axios High 公告 | 7 条，修复版本 >=1.20.0 |
| 后端依赖 | Spring Boot 3.2.3（2024），建议升级并做 OWASP Dependency-Check |

## 4. 测试数据与清理

- 测试用户前缀：`pt_`；测试商品前缀：`PT-`；测试联系邮箱：`pt@example.test`。
- 测试流量路径前缀：`/pt-`。
- 结束后按 ID/前缀删除用户、商品、订单、订单项、文章、联系消息和测试流量。
- 恢复 `test` 用户昵称、商品上下架状态和 `checkout_enabled=1`。
- 清理后验证：`products/orders/articles/contact_messages = 0`，用户仅 `jacky`/`test`，首页和登录 200，四个服务 `active`。

## 5. 复测建议

1. 完成 P0 修复后，复测默认账号、HTTPS、SSH 和依赖升级。
2. 升级 Next.js/axios 后，重新执行 `pnpm audit --prod` 和相关 RCE 公告的验证。
3. 增加限速后，复测登录、注册、联系表单、流量统计和大型 JSON 请求。
4. 增加安全响应头后，用浏览器 DevTools/REA 检查 CSP 是否影响页面功能和第三方资源。
5. 每次发版保留 `pnpm audit`、`mvn test`、登录/下单/上传/后台的回归用例。

## 6. 产物

- 详细报告：[SECURITY_REPORT_2026-10-20.md](SECURITY_REPORT_2026-10-20.md)
- REA 证据 ID：见报告第 5 节
- 测试脚本为一次性工具，未提交到仓库；测试数据已清理
