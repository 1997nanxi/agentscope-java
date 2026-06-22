# 项目进度追踪 — AgentScope 基金季报 AI 审核

> 每次完成核心功能、解决大Bug、或调整架构后，请主动更新此文件。

---

## 项目概述

基于 AgentScope Java 框架构建公募基金季度报告「基金经理文字」AI审核服务。
通过 `curl POST /api/audit/review` 触发 Agent 执行审核，输出批注版 Word + Markdown 报告。

**源代码路径：** `agentscope-java/agentscope-examples/agents/fund-report-reviewer/`

---

## 当前状态（2026-06-22）

### 已完成

- [x] Maven 模块搭建：`fund-report-reviewer`（Spring Boot 3.4.1 + AgentScope 1.0.12）
- [x] LLM 接入：OpenAI 兼容接口 → DeepSeek V4 Pro（`deepseek-chat`）
- [x] Python 工具桥接：`PythonToolBridge` subprocess，4 个 Tool 零重写
- [x] REST API：`POST /api/audit/review`，支持路径覆盖
- [x] 输出生成：`python3 output_generator.py` → 批注 Word + Markdown 报告
- [x] **SKILL.md 作为系统提示词**：`buildSystemPrompt()` 加载 SKILL.md 全文（去 YAML 头）+ rules_template.json，不手写提示词
- [x] **预处理集成**：`loadInputs()` 检测到只传 docx 没传 section_text/market → 自动调 `main.py --agent-mode`
- [x] **自然语言模式**：`POST /api/audit/review` 新增 `question` 字段 + 报告目录配置（`loadReportData` 工具）
- [x] **端到端一键审核**：curl 只传 docx_path 即可跑全流程（预处理 → Agent审核 → 输出），约 3 分钟
- [x] JDK 17 环境（Temurin 17.0.19）

### 当前审核产出

| 运行 | 问题数 | 备注 |
|------|--------|------|
| demo2（旧提示词，maxIters=15） | 9 | 只审到第11段就停 |
| demo4（SKILL.md 加载） | 42 | 语义类规则明显提升 |
| e2e_test（SKILL.md + 自动预处理） | 38 | 端到端一键 |

### 待解决

- [ ] **R6/R7 数据核验零检出**：Agent 不主动调用 lookup_index/lookup_industry，非提示词问题，是 DeepSeek 模型行为倾向（擅长语义、不擅主动触发工具调用）。下一步考虑代码强制预调用工具，把基准数据直接注入用户消息
- [ ] **审核数量差距**：38-42 issues vs Claude Code Skill 的 228+ issues（差距约 5-6 倍），需进一步分析是模型能力差异还是 ReActAgent 机制限制
- [ ] **输出稳定性**：DeepSeek 偶发非 JSON 输出，parser 已做 Markdown/JSON Lines 容错，但仍有不确定性
- [ ] **API key 硬编码**：当前写死在 application.yml，上线前需改回环境变量

### 架构决策记录

1. **subprocess 而非 MCP** — MCP Client 初始化阻塞，选择 PythonToolBridge
2. **SKILL.md 直接加载** — 系统提示词 = SKILL.md 原文 + rules_template.json，不手写
3. **预处理集成服务内** — 改 `loadInputs()` 而非加新接口，docx → 自动预处理 → 审核一条龙
4. **自然语言模式** — 同一端点 `/api/audit/review`，通过 `question` 字段区分模式

### 下一步计划

1. **强制工具预调用**：审核前代码遍历文中指数/行业名称，预先调 lookup_index/lookup_industry，把结果写入用户消息，让模型只需「比对」而非「决定调用工具」
2. DeepSeek vs Claude 审核完整度对比，分析差距根因
3. 考虑支持更多 LLM provider
4. API key 从环境变量读取（非硬编码）

---

## 历史记录

### 2026-06-22

- 系统提示词改为加载 SKILL.md 原文（不再手写）
- 预处理集成：docx → 自动 main.py --agent-mode → 审核
- 自然语言模式：question 字段 + 报告目录 + loadReportData 工具
- 编译通过、端到端验证：38 issues
- maxIters 设为 100

### 2026-06-18

- 项目初始化、API 参数化、输出命名隔离
- 首次端到端验证
- 发现 R6 遗漏 + NPE 修复 + JSON parser 健壮性
