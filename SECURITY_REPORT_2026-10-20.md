# XOANA 网站渗透测试报告

- **测试日期**：2026-10-20
- **目标**：`http://120.77.77.228`（公网入口），`172.18.144.46`（内网地址）
- **授权**：站点所有者明确授权，对本人部署的 XOANA 站点进行安全测试
- **测试方式**：REA MCP 浏览器/前端分析 + 源码辅助审查 + Python requests 动态接口测试 + 服务器配置检查
- **测试范围**：Web 前端、REST API、认证与授权、订单/支付业务逻辑、文件上传、CORS、SSH 暴露面
- **限制**：未进行大规模暴力破解、DoS、第三方支付渠道测试；未测试移动端；测试数据已清理

---

## 1. 执行摘要

整体安全态势为 **中高风险**。核心 Web 安全控制表现良好：JWT 篡改被拒绝、管理接口权限校验完整、订单支付不存在越权、SQL 注入/路径穿越/上传类型绕过均被阻断。

主要风险集中在 **运维、账号与依赖层面**：

1. 默认管理员账号可直接登录后台（Critical）
2. 全站 HTTP 明文传输，管理员口令和 JWT 可被网络监听（High）
3. SSH 允许 root 登录 + 密码认证，且未安装 fail2ban（High）
4. 生产前端依赖存在 56 条已知漏洞公告，其中 Next.js 16.2.1 含 3 条 Critical RCE 公告（High）
5. 登录接口没有速率限制/锁定（Medium）
6. 密码策略过弱，`123456` 可注册（Medium）
7. 缺少 CSP、X-Frame-Options 等安全响应头（Medium）

| 严重级别 | 数量 |
|----------|------|
| Critical | 1 |
| High | 3 |
| Medium | 3 |
| Low | 7 |
| Info | 4 |

---

## 2. 详细发现

### 2.1 [Critical] 默认管理员账号可直接登录

**位置**：`POST /api/auth/login`

**证据**：

- `jacky / jacky060620` 登录返回 `200`，响应包含 `role=ADMIN` 和有效 JWT。
- `test / test123` 登录返回 `200`。
- 两组账号由 `DataInitializer.java` 在数据库为空时自动创建，且密码写在仓库文档中。

**影响**：任何知道项目默认口令的人都能获得完整后台权限，包括管理商品、文章、订单、用户、站点设置和上传图片。

**修复建议**：

1. 立即修改 `jacky` 的密码，删除或禁用 `test` 演示账号。
2. 生产环境不要自动创建默认账号，或首次登录强制改密。
3. 管理后台增加 MFA。
4. 将默认账号从 README/AGENTS.md 的演示说明中移除，或明确标注仅限本地演示。

---

### 2.2 [High] 全站 HTTP 明文传输，口令和 JWT 可被监听

**位置**：`http://120.77.77.228`、`http://120.77.77.228/api/auth/login`

**证据**：

- 443 端口未开放，站点只监听 80。
- 登录请求、JWT、后台操作全部走 HTTP。
- REA 浏览器场景确认前端把认证状态持久化到 `localStorage` 的 `xoana-store` 键。
- 响应没有 HSTS。

**影响**：同一网络中的攻击者可通过 ARP/DNS 劫持、公共 Wi-Fi 嗅探等方式获取管理员密码和 JWT，进而接管后台。

**修复建议**：

1. 申请域名并配置 Let's Encrypt 证书，或使用云厂商免费证书。
2. nginx 监听 443，80 端口 301 跳转到 HTTPS。
3. 增加 HSTS（`Strict-Transport-Security: max-age=31536000; includeSubDomains`）。
4. 使用 HTTPS 后重新构建前端（`NEXT_PUBLIC_API_URL` 改为 `https://...`）。

---

### 2.3 [High] SSH 允许 root 登录和密码认证，且无 fail2ban

**位置**：服务器 `120.77.77.228:22`

**证据**（`sshd -T`）：

```text
permitrootlogin yes
passwordauthentication yes
pubkeyauthentication yes
maxauthtries 6
kbdinteractiveauthentication no
```

- `fail2ban` 未安装（`inactive` / `not-found`）。
- UFW 未启用（`Status: inactive`）。
- 部署过程确认该服务器可使用密码登录。

**影响**：攻击者可对 SSH 进行密码爆破/撞库；一旦拿到 root，整台服务器和数据库都会失守。

**修复建议**：

1. `PermitRootLogin no`。
2. 配置公钥登录后设置 `PasswordAuthentication no`。
3. 安装并启用 fail2ban，限制 SSH 失败次数。
4. 云安全组只允许可信 IP 访问 22 端口。
5. 使用强随机密码，禁止与其他系统复用。

> 本报告不记录实际服务器密码。

---

### 2.4 [Medium] 登录接口没有速率限制或账号锁定

**位置**：`POST /api/auth/login`

**证据**：连续 8 次错误密码登录全部返回 `401`，没有任何 `429`、延迟递增或锁定提示。

**影响**：结合默认管理员账号，攻击者可低成本进行密码爆破和撞库。

**修复建议**：

1. nginx 使用 `limit_req_zone` 对 `/api/auth/login` 限速。
2. 应用层按用户名 + IP 计数，失败 5 次后指数退避或临时锁定。
3. 管理后台登录增加 CAPTCHA。
4. 配合 fail2ban 封禁异常 IP。

---

### 2.5 [Medium] 密码策略过弱

**位置**：`POST /api/auth/register`

**证据**：使用密码 `123456` 注册成功（HTTP 200），当前只要求长度 6–100。

**影响**：大量弱口令账号，容易被撞库；普通用户被攻陷后可能进一步接触个人信息和订单数据。

**修复建议**：

1. 最少 12 位，要求大小写、数字、符号中的至少三类。
2. 拒绝常见弱口令和已泄露密码（如 Have I Been Pwned API）。
3. 注册接口同样限速。

---

### 2.6 [Medium] 缺少关键安全响应头

**位置**：nginx / Next.js 响应

**证据**：首页和 API 响应中以下头均为空：

- `Content-Security-Policy`
- `X-Frame-Options`
- `X-Content-Type-Options`
- `Referrer-Policy`
- `Permissions-Policy`
- `Strict-Transport-Security`

同时暴露：

- `Server: nginx/1.28.3 (Ubuntu)`
- `X-Powered-By: Next.js`

**影响**：增加点击劫持、MIME 嗅探、XSS 影响面；版本信息便于攻击者匹配已知漏洞。

**修复建议**：

```nginx
add_header X-Content-Type-Options "nosniff" always;
add_header X-Frame-Options "DENY" always;
add_header Referrer-Policy "strict-origin-when-cross-origin" always;
add_header Permissions-Policy "camera=(), microphone=(), geolocation=()" always;
add_header Content-Security-Policy "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'" always;
server_tokens off;
```

Next.js 可通过 `next.config.mjs` 的 `headers()` 移除 `X-Powered-By` 并补充安全头。

---

### 2.7 [Low] JWT 存储在 localStorage，有效期 24 小时

**位置**：前端 Zustand persist（`localStorage["xoana-store"]`）

**证据**：

- REA 浏览器场景登录成功后，`localStorage` 出现 `xoana-store`（值被 REA 哈希）。
- JWT payload 中 `exp - iat = 86400` 秒。
- 账号被禁用后旧 token 立即失效（`401`），这一点是正面控制。

**影响**：一旦出现 XSS，攻击者可直接读取 token；24 小时有效期较长。

**修复建议**：

1. 改用 `HttpOnly + Secure + SameSite=Strict/Lax` Cookie，或短有效期 access token + refresh token。
2. 退出登录时服务端吊销 refresh token。
3. 配合 CSP 降低 XSS 风险。

---

### 2.8 [Low] 注册接口可枚举用户名/邮箱

**位置**：`POST /api/auth/register`

**证据**：

- 重复用户名返回 `400 {"message":"用户名已存在"}`
- 重复邮箱返回 `400 {"message":"邮箱已被注册"}`

**影响**：攻击者可批量判断某用户名/邮箱是否已注册。

**修复建议**：统一返回模糊提示（如“注册信息不可用，请更换或直接登录”），并对注册接口限速。

---

### 2.9 [Low] 流量统计接口无速率限制

**位置**：`POST /api/traffic/track`（公开）

**证据**：连续 10 次请求全部返回 `200`。

**影响**：可人为刷高访问量、污染统计；大量写入会消耗数据库空间。

**修复建议**：按 IP/会话限速、去重、限制 `path` 长度，并过滤明显异常路径。

---

### 2.10 [Low] 联系表单/个人昵称接受原始 HTML（未确认可利用 XSS）

**位置**：`POST /api/contact`、`PUT /api/users/me`

**证据**：

- 联系消息和个人昵称可原样保存 `<img src=x onerror=...>`。
- 前端源码未发现 `dangerouslySetInnerHTML`、`innerHTML` 或 `eval`，React 默认转义，因此**未确认可执行 XSS**。
- 后台消息列表目前按文本渲染。

**影响**：当前不可利用；但如果未来在邮件通知、导出、富文本组件中直接渲染，会变成存储型 XSS。

**修复建议**：服务端做 HTML 转义或白名单清洗；输出侧保持编码；增加 CSP。

---

### 2.11 [Low] 图片上传接受“图片头 + HTML”混合内容

**位置**：`POST /api/admin/upload/image`

**证据**：

- 上传 `PNG 文件头 + <script>alert(1)</script>` 返回 `200`，保存为 `.png`。
- 访问该文件返回 `Content-Type: image/png`，浏览器不会把 HTML 当页面执行。
- 纯文本、SVG 被拒绝；11MB 文件返回 `413`。

**影响**：当前风险低；若未来改变静态文件 Content-Type 或允许直接下载打开，可能被滥用。

**修复建议**：服务端重新编码图片；增加 `X-Content-Type-Options: nosniff`；对上传文件做病毒扫描。

---

### 2.12 [Info] 版本信息泄露

`Server: nginx/1.28.3 (Ubuntu)`、`X-Powered-By: Next.js`。建议 `server_tokens off` 并移除 `X-Powered-By`。

### 2.13 [Info] 登录表单缺少 autocomplete 属性

浏览器控制台提示输入框缺少 `autocomplete="username"` / `current-password"`。属于可用性问题，不是安全漏洞。

### 2.14 [Info] 未发现源码/密钥泄露

- `.git/config`、`.env`、`actuator`、`server-status`、`package.json` 均返回 404 或 401。
- 前端生产构建没有 source map。
- `User.password` 使用 `@JsonIgnore`，接口不会返回密码哈希。
- `/api/actuator` 返回 401，Actuator 未暴露。

### 2.15 [High] 生产前端依赖存在多个已知漏洞（含 3 个 Critical RCE 公告）

**位置**：`frontend/pnpm-lock.yaml`、生产构建 `frontend/.next`

**证据**：`pnpm audit --prod --json` 结果：

- 共 56 条公告：3 Critical、30 High、20 Moderate、3 Low。
- Critical 全部位于 `next@16.2.1`：
  - Windows 托管服务器未授权 RCE（修复版本 `>=16.3.3`）
  - Image Optimization API 在 AVIF 场景下未授权 RCE（修复版本 `>=16.3.3`）
  - `next/og` ImageResponse RCE（修复版本 `>=16.3.6`）
- High：Next.js 13 条、axios 7 条、sharp 3 条，以及 postcss、nanoid、browserslist 等。
- axios High 公告包括 ReDoS、原型污染、HTTP/2 适配器绕过、重定向 SSRF 等，修复版本 `>=1.20.0`。

**影响**：取决于具体公告和运行配置，可能造成 RCE、DoS、SSRF 或数据泄露。当前部署是 Linux、`images.unoptimized: true`，且未使用 `next/og` 路由，部分公告的利用条件不满足；但依赖仍处于已知易受攻击版本，不能依赖配置长期规避。

**修复建议**：

1. 升级 `next` 到 `>=16.3.6`、`axios` 到 `>=1.20.0`，更新 lockfile，重新构建并回归测试。
2. CI 中加入 `pnpm audit --prod`，高危/严重公告阻断发布。
3. 后端 Spring Boot 3.2.3（2024 年版本）同样建议升级，并用 OWASP Dependency-Check/Snyk 扫描。
4. 短期无法升级时，保持 `/_next/image` 不可用、不使用 `next/og` 路由，并持续跟踪公告。

### 2.16 [Low] 联系表单无速率限制

**位置**：`POST /api/contact`

**证据**：登录用户连续 5 次提交联系消息全部返回 `200`，消息进入后台。

**影响**：可批量灌入垃圾消息，污染后台并占用数据库。

**修复建议**：按用户/IP 限速，增加验证码或频率限制，限制单用户未读消息数量。

### 2.17 [Low] 公共接口接受超大 JSON 请求体

**位置**：`POST /api/auth/login` 等公共接口

**证据**：向登录接口发送约 3MB JSON 返回 `401`（请求体已被解析）；nginx 当前 `client_max_body_size 12m` 全局生效，接口层没有独立的 JSON 体积限制。

**影响**：攻击者可并发发送大请求消耗内存/CPU，形成资源耗尽型 DoS。

**修复建议**：nginx 对 `/api/` 设置 `client_max_body_size 1m`（上传接口单独放宽到 12m），Spring 侧设置请求体上限，并对登录/注册接口限速。

### 2.18 [Info] 用户名大小写和尾随空格不敏感

**位置**：`POST /api/auth/login`

**证据**：`JACKY` + 正确密码、`jacky `（尾随空格）+ 正确密码均登录成功；MySQL 使用大小写不敏感排序规则。

**影响**：不是认证绕过（仍需正确密码），但账号标识不规范，可能造成用户混淆；注册唯一性也按同一规则处理。

**修复建议**：明确用户名规范化策略，登录、注册、展示保持一致；如需大小写敏感，使用二进制排序规则或在应用层统一处理。

---

## 3. 第二轮扩展测试记录

在第一轮 API 测试之外，补充了认证路径绕过、并发竞态、业务逻辑、客户端 XSS/开放重定向、管理页 SSR 泄露和依赖审计。

| 类别 | 测试内容 | 结果 |
|------|----------|------|
| 认证路径绕过 | 尾斜杠、`;` 矩阵参数、`%2f`、双斜杠、`.` 段、`..;/`、大小写、编码路径、HEAD/OPTIONS、`X-Original-URL`、`X-Rewrite-URL`、`X-Forwarded-Prefix` | 全部 400/403/404，无管理数据泄露 |
| 并发支付 | 5 个并发支付同一订单 | 全部 200，同一 paymentId，库存只扣一次 |
| 并发超卖 | 库存 5，两笔数量 4 的订单并发支付 | `[200, 409]`，最终库存 1，未超卖 |
| 幂等 token | 顺序 2 次、并发 2 次、并发 5 次使用同一 `clientToken` | 均返回同一订单 ID |
| 并发注册 | 5 个并发请求注册同一用户名 | 1 个 200，其余 400，无 500 |
| 退款/库存 | 支付后管理员退款、重复退款 | 库存恢复；重复退款幂等，库存不再增加 |
| 业务开关 | 关闭结算后下单/支付；下架商品后支付 | 均 409 |
| 订单校验 | 重复商品行合计超库存、总额上限、零库存、数量溢出 | 400/409 |
| 客户端 | 搜索参数 `<img onerror=document.title='XSS'>`、`redirect=https://evil.example` | 页面标题未变；登录后仍跳 `/admin`，无开放重定向/DOM XSS |
| SSR 泄露 | `/admin`、`/admin/users`、`/admin/orders` 匿名访问 | 200 仅返回页面壳，无用户/订单数据 |
| CORS | `Origin: null`、后缀伪造、前缀伪造、正常来源 | 恶意来源 403/无 ACAO；同源请求正常 |
| 缓存 | `/api/users/me`、`/api/orders/my`、`/api/orders/admin/all` | `no-cache, no-store, max-age=0, must-revalidate` |
| 内容类型 | XML、`text/plain` 登录 | 415 |
| 方法覆盖 | `X-HTTP-Method-Override` 访问管理接口 | 403 |
| 依赖审计 | `pnpm audit --prod` | 56 条公告：3 Critical / 30 High / 20 Moderate / 3 Low |

补充 REA 证据：

- `ev_a6386fcbb56e6a2774bafcf040bc9e424071957ae97363763d6b89efd8ad4c58`：搜索参数 XSS 测试后页面标题保持 `XOANA - 独立手指滑板品牌`，未执行脚本。
- `ev_4d013402d8178e2a78f83ec96f818bd95e4963807912d178efb63910537416ba`：带 `redirect=https://evil.example` 登录后最终 URL 为 `http://120.77.77.228/admin`，无开放重定向。

> 说明：第一轮初步并发测试中有两项因测试设计（库存设置/读取计数方式）产生误报；修正后并发超卖、幂等 token、重复退款和文章浏览量原子递增均通过。一次 5 线程 clientToken 突发曾全部返回 409，但顺序/2 线程/5 线程复测均返回同一订单，属于数据库锁竞争的瞬时重试问题，不是越权或数据破坏，建议前端对 409 做自动重试。

---

## 4. 通过的安全控制

以下测试均**未发现可利用问题**：

| 测试项 | 结果 |
|--------|------|
| JWT `alg=none` | 401 |
| JWT 篡改签名/提升权限 | 401 |
| 普通用户访问管理接口 | 403 |
| 未登录访问管理接口 | 401 |
| 普通用户访问 `/api/admin/session` | 403 |
| 普通用户上传图片 | 403 |
| 用户 B 支付用户 A 的订单（IDOR） | 404 |
| 订单列表隔离 | 仅返回本人订单 |
| 用户修改订单状态 | 403 |
| 注册时注入 `role=ADMIN` | 被忽略，创建为 USER |
| 商品更新注入 `id`/`deletedAt` | 被忽略 |
| 商品负价格/负库存 | 400 |
| 订单负数量/零数量 | 400 |
| 订单超库存 | 409 |
| 订单未知商品 | 400 |
| 支付重复提交 | 幂等，库存只扣一次 |
| 账号禁用后旧 JWT | 401，重新启用后恢复 |
| 登录/搜索 SQL 注入 | 401 / 正常响应，无报错、无延时 |
| 分页越界 | 400 |
| 上传路径穿越 / 媒体删除穿越 | 400 / 404 |
| 非图片、SVG 上传 | 400 |
| 超过 10MB 上传 | 413 |
| 恶意 Origin CORS | 403，无 ACAO |
| `/_next/image` SSRF | 404 |
| TRACE 方法 | 405 |
| 默认异常信息 | 统一 JSON，无堆栈 |

---

## 5. REA MCP 证据

| 证据 | 内容 |
|------|------|
| `ev_2551131fc6fa66cd5c6ee3cbb99e78f7599f4f70ba26738559f01507ed6c61c5` | CDP 浏览器目标：`http://120.77.77.228/`，Chrome 155 |
| `ev_8612a10af6340b302df3b69d9ab5bd4c636f52884b1dfb723cf2ec46bb894217` | 前端 bundle 分析：23 个脚本、25 个 API 端点、无 source map、Next.js/React 指纹 |
| `ev_da44e8416eed35a66b0a2e8b57c8ac3fd76681f9fe3906db0c6c13713c072929` | 浏览器登录场景：登录成功并跳转 `/admin`，`localStorage` 出现 `xoana-store`，171 条网络/控制台事件 |
| `ev_a6386fcbb56e6a2774bafcf040bc9e424071957ae97363763d6b89efd8ad4c58` | 搜索参数 XSS 测试：页面标题保持 `XOANA - 独立手指滑板品牌`，未执行脚本 |
| `ev_4d013402d8178e2a78f83ec96f818bd95e4963807912d178efb63910537416ba` | `redirect=https://evil.example` 登录场景：最终 URL 为 `http://120.77.77.228/admin`，无开放重定向 |

第一轮动态接口测试 **85 项**，第二轮扩展测试 **72 项**，另有并发/幂等/依赖的针对性复核。

---

## 6. 修复优先级

### P0（立即）

1. 修改默认管理员密码，删除/禁用演示账号。
2. 启用 HTTPS，80 跳转 443，加 HSTS。
3. SSH 加固：禁止 root、关闭密码登录、安装 fail2ban、限制 22 端口来源。
4. 升级前端依赖：`next >=16.3.6`、`axios >=1.20.0`，更新 lockfile 并重新构建。

### P1（本周）

5. 登录限速 + 失败锁定 + 管理后台 CAPTCHA。
6. 强化密码策略。
7. 增加安全响应头与 CSP。
8. 联系表单和公共 JSON 接口限速/限制请求体大小。

### P2

9. 调整 JWT 存储方式和有效期。
10. 统一注册提示，修复用户枚举。
11. 流量接口限速。
12. 上传图片重编码与 `nosniff`。
13. 统一用户名大小写/空格规范化策略。

---

## 7. 测试数据清理

- 两轮测试用户 `pt_*`（包括并发注册测试产生的账号）已删除，数据库仅保留 `jacky`、`test`。
- 两轮测试商品、订单、订单项、文章、联系消息已删除。
- 测试上传图片已从磁盘删除。
- `site_traffic` 中 `/pt-*` 测试记录已删除。
- `test` 用户昵称已恢复为“测试用户”。
- 结算开关已恢复为开启（`checkout_enabled=1`）。
- 清理后站点首页、登录接口均返回 200；MySQL/nginx/后端/前端服务全部 `active`；`products/orders/articles/contact_messages` 均为 0。

---

## 8. 结论

XOANA 的应用层安全基础较好。两轮测试中，常见的高危 Web 漏洞（SQL 注入、越权、IDOR、JWT 伪造、路径穿越、上传绕过、CORS 滥用、认证路径绕过）均未发现可利用问题；并发支付、超卖、幂等 token、退款库存和文章浏览量也通过了复核；搜索参数 XSS、开放重定向和管理页 SSR 泄露均未确认。

当前最大风险是 **默认管理员口令 + HTTP 明文 + SSH 暴露面 + 前端依赖已知漏洞**。其中 Next.js 16.2.1 的 3 条 Critical RCE 公告虽然部分被 Linux/`images.unoptimized`/未使用 `next/og` 等条件缓解，但仍应尽快升级。完成 P0 四项修复后，整体风险可从“中高”降到“中低”。
