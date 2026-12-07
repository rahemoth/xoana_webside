# XOANA - 独立手指滑板品牌网站

XOANA 是一个完整的电商网站，专为独立手指滑板品牌设计。包含前台用户界面和后台管理系统，支持产品展示、文章发布、购物车、多种支付方式和完整的后台管理功能。

## 技术栈

### 前端 (frontend/)
- **框架**: Next.js 16.2.1 (App Router) + React 19 + TypeScript
- **UI**: Magic UI / Tailwind CSS + Framer Motion
- **状态管理**: Zustand（含持久化）
- **数据请求**: TanStack Query (React Query)
- **国际化**: next-intl（中/英文，默认中文）
- **暗色模式**: next-themes

### 后端 (backend/)
- **框架**: Spring Boot 3.2 (Java 17)
- **数据库**: H2（开发/测试）/ MySQL（生产）
- **认证**: JWT (jjwt)
- **ORM**: Spring Data JPA
- **安全**: Spring Security

---

## 快速开始

### 前置要求

| 工具 | 版本要求 |
|------|---------|
| Node.js | >= 20.9 |
| pnpm | 10.23.0（由 packageManager 固定） |
| Java | 17（推荐使用此版本构建后端） |
| Maven | >= 3.8 |
| MySQL | >= 8.0（生产环境） |

---

## 启动前端

```bash
cd frontend

# 安装依赖
corepack pnpm install --frozen-lockfile

# 开发模式启动（默认 http://localhost:3000）
corepack pnpm dev

# 或构建生产版本
corepack pnpm build
corepack pnpm start
```
打包后需要上传到服务器的文件：
前端必须文件

frontend/
├── .next/              # 构建产物（最重要）
├── public/             # 静态资源
├── package.json        # 依赖配置
├── next.config.mjs     # Next.js 配置
├── .env.local          # 环境变量（包含后端 API 地址）
└── node_modules/
### 前端环境变量

在 `frontend/` 目录下创建 `.env.local` 文件：
也可以直接复制已提供的 `.env.example`。

```env
# 后端 API 地址（默认 http://localhost:8080）
NEXT_PUBLIC_API_URL=http://localhost:8080
```

`NEXT_PUBLIC_API_URL` 在生产构建时写入浏览器代码，修改后需重新构建；不要在前端环境变量中存放后端密钥。

---

## 启动后端

### 临时开发模式（H2 内存数据库，重启会清空数据）

```bash
cd backend

mvn spring-boot:run -Dspring-boot.run.profiles=dev

```

开发配置使用 H2 内存数据库 `xoanadb`，重启后数据清空。日常上架和管理产品请使用下方 MySQL 模式，读取并保留原有产品数据。H2 网页控制台默认关闭。
直接运行 `mvn spring-boot:run` 会使用默认的 `prod` 配置并连接 MySQL。

在 `backend/` 目录执行 `mvn test` 运行独立 H2 测试，不需要 MySQL。

### 生产模式（MySQL）

1. 创建 MySQL 数据库：
```sql
CREATE DATABASE xoana CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'xoana'@'localhost' IDENTIFIED BY 'xoana123';
GRANT ALL PRIVILEGES ON xoana.* TO 'xoana'@'localhost';
```

2. 使用 Java 17 构建并启动，数据库账号密码可通过 `DB_USERNAME`、`DB_PASSWORD` 环境变量覆盖：
```bash
mvn package
java -jar target/xoana-backend-1.0.0.jar \
  --spring.profiles.active=prod \
  --DB_USERNAME=xoana \
  --DB_PASSWORD=your_password
```

---

## 环境变量与开发检查

后端支持的主要环境变量：

| 变量 | 用途 |
|------|------|
| `SPRING_PROFILES_ACTIVE` | 选择 `prod`、`dev`；默认 `prod` |
| `DB_USERNAME`、`DB_PASSWORD` | MySQL 账号和密码 |
| `SPRING_DATASOURCE_URL` | 覆盖数据库连接地址 |
| `APP_JWT_SECRET` | 至少 32 个 UTF-8 字节的私有签名密钥；未设置时每次启动生成新密钥，已有登录失效 |
| `UPLOAD_DIR` | 图片上传目录，默认 `./uploads` |
| `CORS_ALLOWED_ORIGINS` | 允许访问后端的前端来源，逗号分隔 |
| `SERVER_PORT` | 后端端口，默认 `8080` |

后台权限和密钥说明见 [后台鉴权](backend/AUTHENTICATION.md)。

```bash
# frontend 目录：静态检查、类型检查、生产构建
corepack pnpm lint
corepack pnpm typecheck
corepack pnpm build

# backend 目录：使用 Java 17 和独立 H2 数据库运行回归测试
mvn test
```

依赖统一使用前端 `pnpm-lock.yaml`，更新依赖后同步锁文件。检查过程不需要生产 MySQL。

---

## 默认账号

系统启动后自动创建以下账号：

| 角色 | 用户名 | 密码 | 说明 |
|------|--------|------|------|
| 管理员 | `jacky` | `jacky060620` | 可访问后台管理 |
| 普通用户 | `test` | `test123` | 普通用户权限 |

---

## 访问地址

| 页面 | 地址 |
|------|------|
| 前台首页 | http://localhost:3000 |
| 全部产品 | http://localhost:3000/products |
| 文章列表 | http://localhost:3000/articles |
| 购物车 | http://localhost:3000/cart |
| 结算页面 | http://localhost:3000/checkout |
| 登录 | http://localhost:3000/login |
| 注册 | http://localhost:3000/register |
| 个人中心 | http://localhost:3000/profile |
| **后台管理** | http://localhost:3000/admin |
| 后台-产品管理 | http://localhost:3000/admin/products |
| 后台-文章管理 | http://localhost:3000/admin/articles |
| 后台-订单管理 | http://localhost:3000/admin/orders |
| 后台-用户管理 | http://localhost:3000/admin/users |
| 后台-流量统计 | http://localhost:3000/admin/traffic |
| 后台-内容设置 | http://localhost:3000/admin/settings |
| 后端 API | http://localhost:8080 |

---

## PayPal 支付（HKD）

默认接入 PayPal Orders v2 REST API。商品价格和新订单金额统一使用 **HKD 港币**，现有商品价格数值不变，不做汇率换算。历史订单的币种字段保留为空，页面按原 CNY 展示；这些待支付订单须取消并重新下单，不能直接改币种收款。

### 配置

后端从进程环境变量读取配置；不要把 Secret 放入前端、Git 或 `NEXT_PUBLIC_*`。`backend/.env.example` 只是配置清单，Spring Boot **不会自动读取 .env 文件**，需要在运行后端的终端或部署平台设置环境变量。

| 环境变量 | 默认值 / 用途 |
|---|---|
| `PAYMENT_MODE` | `paypal`；`mock` 仅允许 dev/test profile，prod 启动时拒绝 mock |
| `PAYPAL_MODE` | `sandbox`；正式收款设置为 `live` |
| `PAYPAL_CLIENT_ID` | 对应环境的 PayPal REST App Client ID |
| `PAYPAL_CLIENT_SECRET` | 对应环境的 Secret，仅后端使用 |
| `PAYPAL_WEBHOOK_ID` | PayPal 后台登记 Webhook 后生成的 ID，不是 Client ID |
| `PAYPAL_FRONTEND_URL` | `http://localhost:3000`；部署时改为用户实际访问的网站 HTTPS 地址 |

本地 Sandbox 启动示例（PowerShell，在 backend 目录执行）：

```powershell
$env:PAYMENT_MODE = 'paypal'
$env:PAYPAL_MODE = 'sandbox'
$env:PAYPAL_CLIENT_ID = '<Sandbox Client ID>'
$env:PAYPAL_CLIENT_SECRET = '<Sandbox Secret>'
$env:PAYPAL_FRONTEND_URL = 'http://localhost:3000'
mvn spring-boot:run '-Dspring-boot.run.profiles=dev'
```

Sandbox 和 Live 凭据不能混用。本地 Sandbox 可验证浏览器返回流程；Webhook 联调还需要能转发至本机后端的公网 HTTPS 地址。所有自动化测试使用 H2 和模拟 PayPal HTTP 响应，不会连接生产 MySQL 或发起真实交易。

### 付款、取消和库存

1. 创建本地订单，服务端确定单价、总额和 HKD 币种。
2. `POST /api/orders/{id}/pay?method=PAYPAL` 校验订单归属及结账开关，预留库存并创建 PayPal 订单，返回 `approvalUrl`，此时仍是 `PENDING`。
3. 浏览器跳转 PayPal，买家登录并确认；回到 `/payment-return?order={id}` 后调用 `POST /api/orders/{id}/paypal/capture`。
4. 后端在收款前后核对订单编号、金额、币种和 Capture 状态，只有确认 `COMPLETED` 才标记 `PAID`；`paymentId` 保存真实 Capture ID。
5. PayPal 取消返回、结算页取消按钮或管理员取消，通过服务端先核查 PayPal，再释放未收款订单的预留库存。购物车保留；已完成收款不会被取消或恢复库存。

结算页与个人中心“继续付款 · PayPal”均复用原订单。重复请求使用稳定的 `PayPal-Request-Id`；订单锁与商品锁防止重复收款、重复扣库存及并发超卖。页面返回、Webhook 和每分钟的后台补偿任务都会重新核实 PayPal 状态。用户离开网页后，已授权的付款仍可由 Webhook/补偿任务完成。

未完成付款的库存预留三小时，到期后任务先查询 PayPal：已收款则完成订单，未收款则取消并恢复库存。PayPal 明确返回收款 `PENDING` 或网络结果不明时继续保留库存，直到确认结果，避免把已经可能收款的库存释放给其他订单。网络故障恢复后会重试；任务失败日志仅记录本地订单 ID，不记录密钥或 PayPal 响应。

收货地址沿用本站订单的联系人和地址字段；PayPal Checkout 不另行收集或覆盖地址。价格变动时仍需用户先确认新的服务端金额。

### 上线与 Webhook

域名确定后：

1. 将 `PAYPAL_FRONTEND_URL` 设置为网站 HTTPS 地址，前端的 `NEXT_PUBLIC_API_URL` 设置为实际后端地址。
2. 在同一环境、同一个 PayPal REST App 中登记 Webhook：`https://<后端域名>/api/paypal/webhook`。
3. 订阅 `CHECKOUT.ORDER.APPROVED`、`PAYMENT.CAPTURE.COMPLETED`、`PAYMENT.CAPTURE.PENDING`、`PAYMENT.CAPTURE.DENIED`、`PAYMENT.CAPTURE.REFUNDED`。
4. 将生成的 Webhook ID 写入 `PAYPAL_WEBHOOK_ID`，重启后端。正式收款 `live` 在缺少 Webhook ID 时拒绝创建支付。
5. 先完成 Sandbox 买家授权、取消、退款和重发 Webhook 的端到端测试；切换 Live 后再由商家完成一笔小额收款及退款验收。

Webhook 无需 JWT，但必须通过 PayPal 官方 `/v1/notifications/verify-webhook-signature` 验证。服务端不会根据浏览器传入的 `token`、`PayerID` 或未经验证的事件标记付款成功。重复通知不重复扣库存。

### 退款

后台将真实 PayPal 订单改为“已退款”时，会先请求 PayPal **全额退款**；只有网关确认 `COMPLETED` 才更新本地状态。退款处理中或请求超时不会假报退款成功，可稍后重试原订单；稳定的请求 ID 防止重复退款。

未发货退款自动恢复库存一次；已发货/已签收退款不自动入库，实物退货由管理员确认后调整。PayPal 后台发起的全额退款通过已验签 Webhook 并再次查询 Capture 状态同步。部分退款和争议/拒付暂不映射为本地全额退款，需商家在 PayPal 后台处理。历史 `MOCK_` 订单保留原有本地状态管理，不会调用真实退款。

API：

| 方法 | 路径 | 权限 |
|---|---|---|
| POST | `/api/orders/{id}/pay?method=PAYPAL` | 订单所属用户；创建/继续支付 |
| POST | `/api/orders/{id}/paypal/capture` | 订单所属用户；核实并收款 |
| POST | `/api/orders/{id}/paypal/cancel` | 订单所属用户；核实并取消 |
| POST | `/api/paypal/webhook` | PayPal 签名验证 |
| PUT | `/api/orders/{id}/status?status=REFUNDED` | ADMIN；全额退款 |

官方参考：[Orders v2](https://developer.paypal.com/api/orders/v2)、[Webhook 验证](https://developer.paypal.com/api/rest/webhooks/rest/)。

---

## 国际化（i18n）

- 默认语言：**中文**
- 支持语言：中文（zh）、英文（en）
- 切换方式：点击导航栏语言选择器，或通过 Cookie `locale` 设置

翻译文件位置：
- `frontend/messages/zh.json` - 中文
- `frontend/messages/en.json` - 英文

---

## 暗色/浅色模式

点击导航栏右上角月亮/太阳图标切换，或跟随系统设置。

---

## 主要功能

### 前台功能
- ✅ 首页：Hero区、推荐产品、品牌介绍、最新文章、产品图库、联系我们
- ✅ 全部产品页：搜索、分类筛选、加入购物车
- ✅ 产品详情页：图片展示、规格信息、数量选择、加购/立即购买
- ✅ 文章列表 & 详情
- ✅ 购物车：增删改数量、价格汇总
- ✅ 结算页：联系信息、收货地址、PayPal 港币支付
- ✅ 登录 / 注册
- ✅ 个人中心：订单历史、个人信息编辑

### 后台功能
- ✅ 仪表盘：关键指标概览
- ✅ 产品管理：增删改查、上下架、推荐设置
- ✅ 文章管理：富文本编辑、图片上传、发布/草稿
- ✅ 订单管理：状态更新
- ✅ 用户管理：启用/禁用账号
- ✅ 流量统计：访问量、热门页面、每日趋势
- ✅ 内容设置：编辑首页各区域文字内容

---

## API 文档

后端 RESTful API 端点概览：

| 方法 | 路径 | 说明 | 权限 |
|------|------|------|------|
| POST | /api/auth/login | 用户登录 | 公开 |
| POST | /api/auth/register | 用户注册 | 公开 |
| GET | /api/products | 获取产品列表 | 公开 |
| GET | /api/products/featured | 获取推荐产品 | 公开 |
| GET | /api/products/{id} | 获取产品详情 | 公开 |
| POST | /api/products | 创建产品 | 管理员 |
| PUT | /api/products/{id} | 更新产品 | 管理员 |
| DELETE | /api/products/{id} | 删除产品 | 管理员 |
| GET | /api/articles | 获取文章列表 | 公开 |
| GET | /api/articles/recent | 获取最新文章 | 公开 |
| GET | /api/articles/{id} | 获取文章详情 | 公开 |
| POST | /api/articles | 创建文章 | 管理员 |
| PUT | /api/articles/{id} | 更新文章 | 管理员 |
| DELETE | /api/articles/{id} | 删除文章 | 管理员 |
| POST | /api/orders | 创建订单 | 登录用户 |
| GET | /api/orders/my | 我的订单 | 登录用户 |
| POST | /api/orders/{id}/pay | PayPal 创建/继续支付 | 登录用户 |
| GET | /api/orders/admin/all | 所有订单 | 管理员 |
| PUT | /api/orders/{id}/status | 更新订单状态 | 管理员 |
| GET | /api/users/me | 获取个人信息 | 登录用户 |
| PUT | /api/users/me | 更新个人信息 | 登录用户 |
| GET | /api/users/admin/all | 所有用户 | 管理员 |
| POST | /api/traffic/track | 记录访问 | 公开 |
| GET | /api/traffic/stats | 流量统计 | 管理员 |
| POST | /api/admin/upload/image | 上传图片 | 管理员 |

图片上传支持 PNG、JPEG、GIF、WebP，单个文件最大 10 MB。服务端根据文件头选择扩展名。

---

## 项目结构

```
xoana_webside/
├── frontend/                    # Next.js 前端
│   ├── src/
│   │   ├── app/                # 页面（App Router）
│   │   │   ├── page.tsx        # 首页
│   │   │   ├── products/       # 产品页
│   │   │   ├── articles/       # 文章页
│   │   │   ├── cart/           # 购物车
│   │   │   ├── checkout/       # 结算
│   │   │   ├── login/          # 登录
│   │   │   ├── register/       # 注册
│   │   │   ├── profile/        # 个人中心
│   │   │   └── admin/          # 后台管理
│   │   ├── components/         # 组件
│   │   │   ├── home/           # 首页各区块
│   │   │   ├── layout/         # 导航/页脚
│   │   │   ├── magic/          # Magic UI 组件
│   │   │   └── ui/             # 基础 UI 组件
│   │   ├── lib/                # 工具函数、API 客户端
│   │   ├── store/              # Zustand 状态管理
│   │   └── i18n.ts             # 国际化配置
│   └── messages/               # 翻译文件
│       ├── zh.json
│       └── en.json
│
└── backend/                     # Spring Boot 后端
    └── src/main/java/com/xoana/
        ├── XoanaApplication.java
        ├── controller/          # REST 控制器
        ├── model/               # JPA 实体
        ├── repository/          # 数据访问层
        ├── security/            # JWT 认证
        ├── config/              # 配置类
        └── dto/                 # 数据传输对象
```
