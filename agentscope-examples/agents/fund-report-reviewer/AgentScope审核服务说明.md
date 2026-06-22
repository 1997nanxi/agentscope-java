# AgentScope Java 基金季报「基金经理文字」AI审核

基于 [AgentScope Java](https://github.com/agentscope-ai/agentscope-java) 框架构建的公募基金季度报告审核服务。REST API 触发 Agent 执行审核，输出批注版 Word + Markdown 问题清单。

**与 Claude Code Skill 共用同一套 SKILL.md + rules_template.json + Python 工具。**

## 目录结构

```
fund-report-reviewer/
├── pom.xml                          # Maven（AgentScope 1.0.12 + Spring Boot 3.4.1）
├── src/main/resources/
│   └── application.yml              # LLM 配置、路径默认值、报告目录
└── src/main/java/io/agentscope/fundreview/
    ├── FundReviewApp.java           # Spring Boot 启动入口
    ├── AuditController.java         # REST 端点 POST /api/audit/review
    ├── AuditService.java            # 核心：加载 SKILL.md → 预处理 → Agent → 输出
    ├── AuditConfig.java             # 配置属性绑定
    ├── AuditRequest.java            # API 请求体
    ├── AuditResult.java             # API 响应体
    └── PythonToolBridge.java        # 4个Python工具Java桥接（subprocess，零重写）
```

## 快速开始

### 环境

- JDK 17+（Temurin 推荐）
- Maven 3.9+
- Python 3（工具桥接 + 输出生成）
- DeepSeek API Key

### 启动

```bash
cd agentscope-examples/agents/fund-report-reviewer
mvn spring-boot:run
# → 监听 http://localhost:8080
```

### 调用

**方式一：只传 .docx（推荐，演示用）**

预处理（提取章节 + 拉行情）自动执行：

```bash
curl -X POST http://localhost:8080/api/audit/review \
  -H "Content-Type: application/json" \
  -d '{"docx_path":"/path/to/季报.docx","output_suffix":"demo1"}'
```

**方式二：指定预处理好的 JSON（跳过预处理）**

```bash
curl -X POST http://localhost:8080/api/audit/review \
  -H "Content-Type: application/json" \
  -d '{"section_text_path":"/path/to/section_text.json","market_path":"/path/to/market.json","output_suffix":"demo2"}'
```

**方式三：自然语言（报告目录匹配，Agent 自主取数）**

```bash
curl -X POST http://localhost:8080/api/audit/review-nl \
  -H "Content-Type: application/json" \
  -d '{"question":"审核 V1 的 2024年第三季度报"}'
```

## API 参数

| 参数 | 类型 | 端点 | 说明 |
|------|------|------|------|
| `docx_path` | string | `/review` | 原始 .docx 路径。只传此项时自动预处理 |
| `section_text_path` | string | `/review` | section_text.json 路径（显式指定时跳过预处理）|
| `market_path` | string | `/review` | market.json 行情数据路径 |
| `rules_path` | string | `/review` `/review-nl` | rules_template.json 路径 |
| `excel_path` | string | `/review` | 行情 Excel（预处理用）|
| `start_date` / `end_date` | string | `/review` | 报告期日期（默认从文件名推断）|
| `excel_only` | bool | `/review` | 仅用 Excel 跳过 baostock |
| `output_dir` | string | `/review` `/review-nl` | 输出目录 |
| `output_suffix` | string | `/review` `/review-nl` | 输出文件后缀 |
| `question` | string | `/review-nl` | 自然语言审核请求（例："审核 V1 的 Q3 报"）|

## 输出

每次审核 3 个文件：

| 文件 | 命名 |
|------|------|
| 批注 Word | `{原文件名}_{suffix}_AI审核意见.docx` |
| Markdown 清单 | `{原文件名}_{suffix}_issues_report.md` |
| 结构化数据 | `{原文件名}_{suffix}_issues.json` |

## 运行链路

### 链路一：显式路径模式 `POST /api/audit/review`

```
POST /api/audit/review  {"docx_path": "/path/to/季报.docx", ...}
  │
  └─ AuditService.loadInputs()
       ├── 未传 section_text_path → runPreprocessing()
       │     └── python3 main.py <docx> --agent-mode → section_text.json + market.json
       ├── sysPrompt = buildSystemPrompt(rules)
       │                = loadSkillMd() + rules_template.json 全文
       └── sectionPrompt = buildSectionPrompt(section)
                           = 基金名称 + 49段原文 + 审核要求
  └─ initToolkit(marketPath) → PythonToolBridge（4工具）
  └─ buildAgent() → ReActAgent(sysPrompt, DeepSeek, tools, maxIters=100)
  └─ agent.call(userMsg)
       ├── 语义规则（R1-R3/R11/R13/R18-R19/R22）→ LLM 自身判断
       ├── 数据规则（R4/R6/R7/R10）→ 调用 lookupIndex/lookupIndustry/lookupStock + 比对
       └── 格式规则（R14-R17）→ 调用 checkFormat
  └─ parseAuditResult() → generateOutputs() → Word + MD + JSON
```

### 链路二：自然语言模式 `POST /api/audit/review-nl`

```
POST /api/audit/review-nl  {"question": "审核 V1 的 2024年第三季度报"}
  │
  └─ AuditService.loadInputs()
       └─ req.question 有值 → loadFromQuestion()
            ├── sysPrompt = buildSystemPromptWithCatalog(rules)
            │                = SKILL.md + rules_template.json
            │                + 报告目录（含 loadReportData 调用指引）
            └── sectionPrompt = 用户的自然语言 + JSON输出指令
                                 （此时尚无段落数据）
  └─ initToolkit(marketPath) → PythonToolBridge（5工具，含 loadReportData）
  └─ buildAgent() → ReActAgent(sysPrompt, DeepSeek, tools, maxIters=100)
  └─ agent.call(userMsg)
       │
       ├── Step 1: Agent 调用 loadReportData("V1/2024年第三季度")
       │     ├── 查找报告目录 → 匹配 ReportEntry
       │     ├── 执行 python3 main.py --agent-mode（提取章节+行情）
       │     ├── 更新 marketPath → lookupIndex/lookupIndustry 数据就绪
       │     ├── 记录 docxPath/outputDir → 用于后续生成批注文档
       │     └── 返回段落全文给 Agent
       │
       ├── Step 2-N: 逐规则逐段审核
       │     ├── 语义规则（R1-R3/R11等）→ LLM 自身判断
       │     ├── 数据规则（R4/R6/R7/R10等）→ 调用 lookupIndex/lookupIndustry/lookupStock
       │     └── 格式规则（R14-R17）→ 调用 checkFormat
       │
       └── 输出 issues JSON

  └─ parseAuditResult()
  └─ generateOutputs()
       └── 使用 loadReportData 记录的 docxPath + outputDir → Word + MD + JSON
```

**两种模式的本质区别**：

| | 显式路径 `/review` | 自然语言 `/review-nl` |
|---|---|---|
| 数据加载 | 服务预加载（用户传路径） | Agent 自主调用 loadReportData |
| 预处理时机 | `loadInputs()` 中同步执行 | Agent 循环内第一步 |
| 适用场景 | 精确控制、批量、CI/CD | 演示、交互式、非技术用户 |

## 系统提示词

`buildSystemPrompt()` 两段式拼接，**不手写任何提示词**：

1. **SKILL.md 全文**（去掉 YAML 头）→ 含 §一~§六：审核流程、规则体系、工具定义、执行指引（§4.0 分寸感 + §4.1 步骤 + §4.2-§4.3 规则指引 + §4.4 输出规范 + §4.5 防重复）
2. **rules_template.json 完整 JSON** → 24条规则定义（含每个规则的 check_points、正反例等）

SKILL.md 从 `application.yml` 的 `mcp-server.work-dir` 指向的 ReportReview 目录加载。

## 24条规则 & 4项工具

24条规则定义在 `rules_template.json`，分三类：

| 引擎 | 数量 | 代表规则 | 执行方式 |
|------|------|----------|----------|
| python | 4条 | R14-R17 格式/标点/大小写/缩进 | 调 check_format |
| llm | 8条 | R1-R3/R11/R13/R18-R19/R22 | LLM 语义判断 |
| hybrid | 12条 | R4 个股/R6 指数/R7 行业/R10 错字 等 | 调 lookup_* + LLM 判断 |

4项 Python 工具（通过 PythonToolBridge subprocess）：

| 工具 | 功能 |
|------|------|
| `check_format(text, para_index)` | 格式/标点/大小写 |
| `lookup_index(name)` | 指数涨跌幅基准 |
| `lookup_industry(name, category)` | 行业涨跌幅基准 |
| `lookup_stock(name)` | 公司名查询 |

> 工具 Python 代码与 Claude Code Skill 完全相同，零重写。

## 与 Claude Code Skill 对比

| 维度 | Claude Code Skill | AgentScope（本项目） |
|------|-------------------|---------------------|
| 审核规范 | SKILL.md | 同一份 SKILL.md |
| 规则 | rules_template.json | 同一份 rules_template.json |
| 工具 | MCP 协议 | PythonToolBridge subprocess |
| LLM | Claude | DeepSeek V4 Pro |
| 调用方式 | 对话中 `/fund-report-review` | `curl POST /api/audit/review` |
| 部署 | 本地 CLI | Spring Boot 服务，可部署服务器 |

## 配置

```yaml
fund-review:
  llm:
    provider: deepseek
    model: deepseek-chat
    base-url: https://api.deepseek.com
  paths:
    rules: /path/to/rules_template.json
    section-text: /path/to/section_text.json   # 默认值
    market: /path/to/market.json               # 默认值
  mcp-server:
    work-dir: /path/to/ReportReview             # Python 脚本 + SKILL.md 所在
  reports:
    - id: "V1-Q3"
      docx_path: "/path/to/报告.docx"
      excel_path: "/path/to/行情.xlsx"
      excel_only: true
```

## 开发命令

```bash
mvn compile          # 编译
mvn spring-boot:run  # 启动
mvn package          # 打包 fat JAR
```
