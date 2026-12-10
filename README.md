# CampusTrade

CampusTrade 是一个面向校园二手商品交易场景的个人全栈学习项目，采用前后端分离架构，实现从用户注册、商品发布、预约抽签、交易匹配到正式履约的完整业务流程。

项目主要用于软件工程实践、Java 后端与全栈技术学习，以及后续的系统设计和工程实验，不以商业运营为目标。

## 1. 核心功能

### 用户与权限

- 邮箱注册与验证码验证
- 密码登录与退出登录
- Session 身份认证
- CSRF 防护
- 普通用户与管理员权限控制
- 账户封禁与解封
- 个人联系方式管理

### 商品管理

- 商品创建、编辑、发布与下架
- 商品图片管理
- 商品浏览及详情查询
- 我的商品管理
- 已取消交易的商品重新上架

### 预约与交易匹配

- 商品预约及预约取消
- 优先预约窗口
- 冷却期与预约数量限制
- 加权随机抽签
- 抽签结果记录
- 匹配队列冻结
- 买家邀请、接受与拒绝
- 邀请超时及候补递补
- 正式交易建立

### 正式交易与履约

- 交易双方联系方式共享
- 买卖双方独立履约确认
- 双方确认后完成交易
- 协商延期
- 协商取消
- 履约超时自动取消
- 我的交易及历史记录

### 管理员治理

- 用户管理
- 商品强制下架
- 正式交易管理
- 管理员主动取消交易
- 账户封禁关联业务处理

## 2. 技术栈

### 后端

- Java 21
- Spring Boot 4.1.1
- Spring MVC
- Spring Security
- MyBatis
- JDBC
- MySQL 8.4
- Flyway 11.20.3
- Maven
- QQ SMTP

### 前端

- Vue 3
- TypeScript
- Vite
- Pinia
- Vue Router
- Axios

### 测试

- JUnit 5
- Mockito
- MockMvc
- Spring Boot Test
- Python
- Requests
- PyMySQL
- Playwright

### 开发环境

- Windows
- PowerShell
- VS Code
- Git
- GitHub

## 3. 系统架构

```mermaid
flowchart TD
    U[Browser] --> V[Vue Application]
    V --> A[Axios HTTP Client]
    A --> P[Vite Proxy]
    P --> S[Spring Security]
    S --> C[Controller]
    C --> B[Service]
    B --> M[MyBatis Mapper / JDBC]
    M --> D[(MySQL)]
    B --> E[SMTP Service]
    T[Scheduled Tasks] --> B
```

后端采用分层架构：

- Controller：处理 HTTP 请求及响应。
- Service：实现业务规则、状态转换与事务控制。
- Mapper：负责数据库访问。
- Model：描述业务数据实体。
- DTO：定义接口输入与输出数据。
- Security：负责认证及访问控制。
- Config：负责框架配置与业务参数。
- Algorithm：实现加权随机抽签算法。

前端通过 Axios 调用 REST API，使用 Vue Router 管理页面路由，通过 Pinia 管理相关共享状态。

## 4. 核心业务流程

```mermaid
flowchart TD
    A[邮箱注册与登录] --> B[创建商品]
    B --> C[发布商品]
    C --> D[买家预约]
    D --> E[加权抽签与候补排序]
    E --> F[卖家开始匹配]
    F --> G[邀请候选买家]
    G --> H{买家响应}
    H -->|拒绝或超时| I[候补递补]
    I --> G
    H -->|接受| J[建立正式交易]
    J --> K[线下履约]
    K --> L{履约结果}
    L -->|双方确认| M[交易完成]
    L -->|双方同意取消| N[交易取消]
    L -->|履约超时| N
    L -->|管理员治理| N
    L -->|双方同意延期| K
    N --> O[商品下架]
    O -->|卖家重新上架| C
```

流程图展示核心业务路径，预约失败、匹配截止及其他异常分支以实际代码为准。

正式交易采用线下履约方式，不涉及在线支付。

## 5. 主要业务参数

正常运行环境默认参数：

| 参数 | 默认值 |
| --- | --- |
| 优先预约窗口 | 1 分钟 |
| 冷却期 | 30 分钟 |
| 卖家响应期限 | 30 分钟 |
| 买家邀请响应期限 | 15 分钟 |
| 整体匹配期限 | 60 分钟 |
| 正式交易履约期限 | 72 小时 |
| 履约延期 | 双方同意后延期 48 小时 |
| 成功延期次数 | 最多一次 |
| 卖家重新上架冷却期 | 30 分钟 |
| 买家取消预约冷却期 | 10 分钟 |
| 最大有效预约数量 | 5 |
| 最大抽签权重 | 10 |

相关配置见：

`backend/src/main/java/com/campustrade/config/ReservationProperties.java`

交易成立后，双方可以查看对方设置的交易联系方式。

双方独立确认履约。只有双方均确认后，交易才会完成，关联商品转换为已售出状态。

交易取消后，商品下架，卖家可以根据业务规则重新上架。历史交易记录予以保留。

## 6. 工程目录

```text
CampusTrade/
├── backend/
│   ├── src/
│   │   ├── main/
│   │   │   ├── java/com/campustrade/
│   │   │   │   ├── algorithm/
│   │   │   │   ├── common/
│   │   │   │   ├── config/
│   │   │   │   ├── controller/
│   │   │   │   ├── dto/
│   │   │   │   ├── exception/
│   │   │   │   ├── mapper/
│   │   │   │   ├── model/
│   │   │   │   ├── security/
│   │   │   │   └── service/
│   │   │   └── resources/
│   │   │       ├── application.yml
│   │   │       └── db/migration/
│   │   └── test/
│   ├── pom.xml
│   ├── mvnw.cmd
│   └── run.ps1
├── frontend/
│   ├── src/
│   │   ├── api/
│   │   ├── components/
│   │   ├── router/
│   │   ├── stores/
│   │   └── views/
│   ├── package.json
│   └── vite.config.ts
├── scripts/
│   └── integration/
├── AGENTS.md
└── README.md
```

## 7. 环境准备

建议安装：

- JDK 21
- MySQL 8.4
- Node.js 24
- npm
- Python 3
- Git
- Chrome 或 Microsoft Edge

后端使用 Maven Wrapper，无需额外安装全局 Maven。

克隆仓库：

```powershell
git clone https://github.com/jhzheng-241220179/campus-trade.git
cd campus-trade
```

以下命令以 Windows PowerShell 环境为例。

## 8. 数据库初始化

### 8.1 创建正常数据库及账户

使用 MySQL 管理账户执行：

```sql
CREATE DATABASE campustrade
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

CREATE USER 'campustrade_app'@'localhost'
    IDENTIFIED BY 'REPLACE_WITH_YOUR_PASSWORD';

GRANT SELECT, INSERT, UPDATE, DELETE
    ON campustrade.*
    TO 'campustrade_app'@'localhost';
```

请替换示例密码，不要将真实密码写入源码。

应用账户仅具有正常业务所需的数据访问权限。

### 8.2 执行数据库迁移

数据库结构由 Flyway 管理，迁移文件位于：

`backend/src/main/resources/db/migration/`

当前数据库版本为 V11。

在项目根目录进入后端：

```powershell
cd backend

try {
    $env:FLYWAY_URL = "jdbc:mysql://localhost:3306/campustrade"
    $env:FLYWAY_USER = "root"
    $env:FLYWAY_LOCATIONS = "filesystem:src/main/resources/db/migration"
    $env:FLYWAY_BASELINE_ON_MIGRATE = "false"
    $env:FLYWAY_CLEAN_DISABLED = "true"

    $secure = Read-Host "MySQL administrator password" -AsSecureString
    $env:FLYWAY_PASSWORD = [System.Net.NetworkCredential]::new("", $secure).Password

    .\mvnw.cmd flyway:migrate

    if ($LASTEXITCODE -ne 0) {
        throw "Database migration failed."
    }

    .\mvnw.cmd flyway:validate
} finally {
    Remove-Item Env:FLYWAY_URL -ErrorAction SilentlyContinue
    Remove-Item Env:FLYWAY_USER -ErrorAction SilentlyContinue
    Remove-Item Env:FLYWAY_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:FLYWAY_LOCATIONS -ErrorAction SilentlyContinue
    Remove-Item Env:FLYWAY_BASELINE_ON_MIGRATE -ErrorAction SilentlyContinue
    Remove-Item Env:FLYWAY_CLEAN_DISABLED -ErrorAction SilentlyContinue
    Remove-Variable secure -ErrorAction SilentlyContinue
}
```

正常应用启动时不自动执行数据库迁移。

对于全新数据库，Flyway 从 V1 开始依次执行迁移。

对于早期已经建立 V1 Baseline 的数据库，保留原有迁移历史，不重新执行 V1 建表语句。

不要随意修改已经执行过的迁移文件。

## 9. 正常环境运行

### 9.1 初始化本地 HMAC 密钥

首次运行前执行：

```powershell
$dir = Join-Path $env:USERPROFILE ".campustrade"
$path = Join-Path $dir "verification-hmac.txt"

New-Item -ItemType Directory -Path $dir -Force | Out-Null

if (-not (Test-Path -LiteralPath $path)) {
    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()

    try {
        $rng.GetBytes($bytes)

        $secret = [Convert]::ToBase64String($bytes)

        ConvertTo-SecureString $secret -AsPlainText -Force |
            ConvertFrom-SecureString |
            Set-Content -LiteralPath $path
    } finally {
        $rng.Dispose()
        Remove-Variable secret, bytes -ErrorAction SilentlyContinue
    }
}
```

密钥保存在当前 Windows 用户目录中，不进入 Git 仓库。

Windows PowerShell 默认使用与当前用户及计算机关联的保护机制保存 SecureString，因此该文件不能作为跨机器通用配置直接复制。

已有密钥时不重新生成。

### 9.2 配置邮件服务

项目默认使用 QQ 邮箱 SMTP：

- SMTP 主机：smtp.qq.com
- SMTP 端口：465
- SSL：启用

需要提前在 QQ 邮箱中开启 SMTP 服务，并获取授权码。

真实邮箱授权码不得提交到 Git 仓库。

### 9.3 启动后端

在项目根目录执行：

```powershell
cd backend
.\run.ps1
```

按提示输入：

- MySQL 应用账户密码。
- QQ 邮箱地址。
- SMTP 授权码。

后端默认监听 8080 端口。

正常环境默认启用预约、交易匹配及履约超时定时任务。

### 9.4 启动前端

另开终端，在项目根目录执行：

```powershell
cd frontend

npm ci

npm run dev -- --host 127.0.0.1 --port 5173 --strictPort
```

访问：

http://127.0.0.1:5173

Vite 默认将 `/api` 请求转发至：

http://localhost:8080

### 9.5 管理员账户初始化

项目不预置固定管理员密码。

需要管理员账户时，先通过正常注册流程建立并验证个人账户，再由数据库管理员按实际需要设置角色。

例如：

```sql
UPDATE campustrade.users
SET role = 'ADMIN'
WHERE email = 'REPLACE_WITH_VERIFIED_EMAIL'
  AND email_verified = TRUE
  AND status = 'ACTIVE';
```

角色修改后应退出并重新登录。

普通用户不能通过注册接口自行获得管理员权限。

## 10. 测试环境

测试环境与正常环境隔离。

| 配置 | 正常环境 | 接口测试环境 |
| --- | --- | --- |
| 数据库 | campustrade | campustrade_test |
| 后端端口 | 8080 | 8081 |
| 前端端口 | 5173 | 5174 |
| 定时任务 | 开启 | 开启 |
| 整体匹配期限 | 60 分钟 | 60 秒 |
| 买家邀请响应期限 | 15 分钟 | 20 秒 |

Java 自动化测试默认关闭定时任务，避免后台任务影响测试数据。

### 10.1 初始化测试数据库

使用 MySQL 管理账户创建测试数据库及两个独立账户：

```sql
CREATE DATABASE campustrade_test
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

CREATE USER 'campustrade_test_app'@'localhost'
    IDENTIFIED BY 'REPLACE_WITH_TEST_APP_PASSWORD';

CREATE USER 'campustrade_test_migrator'@'localhost'
    IDENTIFIED BY 'REPLACE_WITH_TEST_MIGRATOR_PASSWORD';

GRANT SELECT, INSERT, UPDATE, DELETE
    ON campustrade_test.*
    TO 'campustrade_test_app'@'localhost';

GRANT ALL PRIVILEGES
    ON campustrade_test.*
    TO 'campustrade_test_migrator'@'localhost';
```

数据库迁移账户仅用于隔离的测试数据库。

### 10.2 Java 自动化测试

在 backend 目录执行：

```powershell
try {
    $db = Read-Host "Test database app password" -AsSecureString
    $env:CT_TEST_DB_PASSWORD = [System.Net.NetworkCredential]::new("", $db).Password

    $flyway = Read-Host "Test migrator password" -AsSecureString
    $env:CT_TEST_FLYWAY_PASSWORD = [System.Net.NetworkCredential]::new("", $flyway).Password

    $env:CT_TEST_HMAC_SECRET = (
        [Guid]::NewGuid().ToString("N") +
        [Guid]::NewGuid().ToString("N")
    )

    .\mvnw.cmd test
} finally {
    Remove-Item Env:CT_TEST_DB_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:CT_TEST_FLYWAY_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:CT_TEST_HMAC_SECRET -ErrorAction SilentlyContinue
    Remove-Variable db, flyway -ErrorAction SilentlyContinue
}
```

真实 SMTP 发送测试默认跳过，仅在需要时手动验证。

### 10.3 前端构建

在 frontend 目录执行：

```powershell
npm ci
npm run build
```

构建包含 TypeScript 类型检查。

构建结果位于 `frontend/dist/`。

Vite 开发服务器用于本地开发与演示，正式公网部署需要另行配置静态资源托管、API 反向代理及 HTTPS。

### 10.4 HTTP 接口集成测试

从项目根目录启动测试后端：

```powershell
.\scripts\integration\run-backend.ps1
```

另开终端：

```powershell
cd scripts\integration

python -m venv .venv

.\.venv\Scripts\Activate.ps1

python -m pip install -r requirements.txt
```

执行测试：

```powershell
python .\smoke_test.py
python .\test_reservation.py
python .\test_reservation_security.py
python .\test_trade_matching.py
python .\test_trade_response.py
python .\test_trade_query.py
python .\test_trade_fulfillment.py
python .\test_trade_negotiation.py
python .\test_trade_history.py
```

测试过程中按提示输入测试数据库应用账户密码。

部分测试通过数据库直接构造测试数据，以验证接口行为与事务一致性，因此禁止针对正常数据库运行。

### 10.5 浏览器 E2E 测试

启动测试后端后，另开终端启动前端：

```powershell
cd frontend

$env:CAMPUSTRADE_API_TARGET = "http://127.0.0.1:8081"

npm run dev -- --host 127.0.0.1 --port 5174 --strictPort
```

在 Python 测试终端执行：

```powershell
$env:CAMPUSTRADE_BROWSER_CHANNEL = "chrome"

python .\test_trade_e2e.py
python .\test_trade_lifecycle_e2e.py
```

默认使用系统已安装的 Chrome。

如果使用 Microsoft Edge，可以设置：

```powershell
$env:CAMPUSTRADE_BROWSER_CHANNEL = "msedge"
```

如果使用 Playwright 管理的 Chromium，需要先安装相应浏览器组件。

### 10.6 事务故障注入测试

专项测试文件：

`test_trade_final_transactions.py`

该测试用于验证：

- 第二条数据库更新失败后的完整事务回滚。
- 多商品管理员治理的原子性。
- 并发治理操作的状态一致性。

执行前，需要由数据库管理员在测试数据库中创建临时故障注入触发器：

```sql
USE campustrade_test;

DELIMITER $$

CREATE TRIGGER ct_it_cancel_failure
BEFORE UPDATE ON products
FOR EACH ROW
BEGIN
    IF OLD.status = 'TRADING'
        AND NEW.status = 'OFF_SHELF'
        AND OLD.description = 'DAY33_INJECT_CANCEL_FAILURE'
        AND EXISTS (
            SELECT 1
            FROM trades
            WHERE product_id = OLD.id
              AND status = 'CANCELLED'
        )
    THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT =
                'DAY33 injected product update failure';
    END IF;
END$$

DELIMITER ;
```

启动测试后端后执行：

```powershell
python .\test_trade_final_transactions.py
```

无论测试成功还是失败，测试结束后均需删除触发器：

```sql
DROP TRIGGER IF EXISTS
    campustrade_test.ct_it_cancel_failure;
```

该触发器不属于正式业务结构，不进入 Flyway 迁移，也不应在正常数据库中创建。

## 11. 工程设计特点

### 事务一致性

通过 Spring 事务管理、数据库行锁、状态校验及约束维护商品、预约和正式交易之间的一致性。

### 加权随机抽签

基于预约业务规则生成带权重的候选顺序，并保存抽签结果，以支持后续邀请与候补递补。

### 状态管理

通过明确的商品、预约轮次及交易状态限制业务操作，避免非法状态转换。

### 安全控制

通过 Session、Spring Security、CSRF 防护、账户状态检查、角色校验和业务对象归属检查实现访问控制。

### 隐私保护

交易联系方式仅在符合权限及交易状态要求时提供给正式交易对方。

历史交易查询不再返回对方联系方式。

邮箱验证用于证明邮箱控制权，不等同于真实校园身份认证。

### 自动化验证

结合单元测试、真实数据库集成测试、HTTP 接口测试及浏览器 E2E 测试验证核心业务。

通过故障注入验证关键事务回滚行为。

## 12. 当前验收情况

截至 Day 33，开发者已完成：

- Java 全量自动化回归，真实 SMTP 测试按设计跳过。
- TypeScript 类型检查及前端生产构建。
- 全部 HTTP 接口测试脚本。
- 预约、匹配、履约及管理员治理浏览器测试。
- 三组关键事务及并发治理补充测试。
- 全新数据库 V1 至 V11 初始化。
- 已有数据库 Flyway 迁移兼容性检查。
- 正常环境实际运行及人工验收。

以上结果基于本地开发环境，不代表商业级生产环境认证或大规模性能验证。

## 13. 当前项目边界

CampusTrade 当前以单实例、本地开发和演示为主。

暂不包含：

- 在线支付。
- 即时聊天。
- 复杂交易仲裁。
- 校园统一身份认证。
- 分布式定时任务调度。
- 大规模高并发及高可用部署。

当前历史交易使用商品关联信息，未独立保存完整商品标题快照。

传统 OFFSET 分页在跨请求数据发生变化时可能出现记录移动。

项目尚未开展系统化压力测试，不对吞吐量、并发容量及生产可用性作未经验证的承诺。

## 14. 项目长期规划

项目分为四个阶段：

1. 完成完整软件工程及业务闭环。
2. 基于实际源码系统学习相关技术。
3. 基于项目开展核心技术研究与工程实验。
4. 将真实技术能力与个人贡献转化为求职竞争力。

详细目标及协作规范见 `AGENTS.md`。

本项目采用 AI 辅助开发方式。项目最终目标是提高开发者自身理解、设计、验证、维护和改进软件系统的能力。