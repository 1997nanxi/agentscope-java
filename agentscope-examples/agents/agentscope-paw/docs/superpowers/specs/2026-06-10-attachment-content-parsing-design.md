# Chat Attachment Content Parsing — Design Spec

> **Date:** 2026-06-10  
> **Status:** Draft  
> **Author:** Claude + User  

---

## 1. 背景与目标

### 1.1 现状

agentscope-paw 的聊天附件功能（`ChatController` + `ChatPanel`）已实现：
- 前端通过 FileReader 将文件读为 base64，以 `AttachmentPayload(name, mediaType, data)` 随 JSON 请求体发送
- 后端根据 MIME 类型构建 `ImageBlock`（image/*）或 `DataBlock`（其他），包装在 `Base64Source` 中
- 附件以原始二进制透传给 Agent（LLM），后端不做任何内容解析

### 1.2 问题

LLM 无法直接理解 PDF、Excel、DOCX、HTML 等二进制文件的 Base64 内容，导致：
- 用户上传 PDF 报告，Agent 无法读取文字
- 用户上传 Excel 表格，Agent 看不到数据
- 用户上传 HTML（保存的网页），Agent 无法提取正文

### 1.3 目标

**在后端增加"附件内容解析层"**，在消息到达 Agent 之前，将支持的文件格式内容提取为文本，以 `TextBlock` 形式注入到 `Msg.content` 中，让 Agent 直接"看到"文件内容。

### 1.4 支持的文件类型

| 格式 | MIME 类型 | 解析库 |
|------|-----------|--------|
| PDF | `application/pdf` | Apache PDFBox 3.0.3 |
| Excel | `application/vnd.ms-excel`, `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet` | Apache POI 5.3.0 |
| CSV | `text/csv` | JDK（纯 Java） |
| DOCX | `application/vnd.openxmlformats-officedocument.wordprocessingml.document` | Apache POI 5.3.0 |
| HTML | `text/html` | jsoup 1.18.1 |
| 纯文本 | `text/plain` | JDK（纯 Java） |

---

## 2. 架构设计

### 2.1 整体架构

```
┌─────────────────────────────────────────────────────────────────┐
│ ChatController.stream() / send()                                │
│   └─ buildUserMessage(text, attachments)                        │
│         │                                                       │
│         ├─ TextBlock(user message)                              │
│         ├─ for each attachment:                                 │
│         │     ├─ registry.tryParse(name, mime, decodedBytes)    │
│         │     │     └─ Optional<ParserResult>                   │
│         │     │           ├─ text: 提取内容                     │
│         │     │           ├─ truncated: 是否截断                │
│         │     │           └─ metadata: 页数/sheet名等           │
│         │     ├─ [有结果] TextBlock("📎 [文件内容: name]\n...") │
│         │     └─ DataBlock / ImageBlock（保留原始 base64）      │
│         └─ Msg.content → HarnessGateway.run() → Agent           │
└─────────────────────────────────────────────────────────────────┘
```

### 2.2 关键设计决策

| 决策点 | 选择 | 原因 |
|--------|------|------|
| 解析时机 | `buildUserMessage` 内，同步解析 | 简单可靠，Agent 直接拿到文本，无需多轮工具调用 |
| 解析失败处理 | 降级：跳过 TextBlock，只保留 DataBlock + warn 日志 | 不阻断主聊天流程 |
| 原始文件保留 | DataBlock 始终保留，TextBlock 并行注入 | Agent 既有可读文本，也有原始文件（供下载等场景） |
| 内容截断 | 默认 20,000 字符 budget，超出截断，`truncated=true` | 防止大文件导致 LLM context overflow |
| URL/网页处理 | 用户上传 HTML 文件，非后端爬取 | 避免反爬/认证问题，走现有附件通道 |
| MIME 路由 | Parser 列表有序，先注册先匹配（`supports()` 顺序） | 简单，Excel 的两种 MIME 可在同一 Parser 内处理 |

### 2.3 最终 Msg.content 结构示例

用户上传 `report.pdf` 并说"分析这份报告"：

```json
{
  "role": "USER",
  "content": [
    { "type": "text", "text": "分析这份报告" },
    { "type": "text", "text": "📎 [文件内容: report.pdf]\n--- Page 1 ---\n本报告分析了..." },
    { "type": "data", "source": { "media_type": "application/pdf", "data": "JVBER..." } }
  ]
}
```

---

## 3. 文件结构

### 3.1 新增文件

```
agentscope-paw/src/main/java/io/agentscope/claw2/web/attachment/
├── AttachmentParser.java              // 接口
├── ParserResult.java                  // record：text + truncated + metadata
├── AttachmentParserRegistry.java      // Registry：按 MIME 路由到具体 Parser
├── PdfAttachmentParser.java           // PDF → Apache PDFBox
├── ExcelAttachmentParser.java         // XLS/XLSX → Apache POI
├── CsvAttachmentParser.java           // CSV → 纯 Java
├── DocxAttachmentParser.java          // DOCX → Apache POI
├── TextAttachmentParser.java          // text/plain → 纯 Java
└── HtmlAttachmentParser.java          // HTML → jsoup
```

```
agentscope-paw/src/main/java/io/agentscope/claw2/web/config/
└── AttachmentParserConfig.java        // @Configuration，注册 Parser beans
```

### 3.2 修改文件

| 文件 | 改动说明 |
|------|----------|
| `ChatController.java` | 注入 `AttachmentParserRegistry`；修改 `buildUserMessage` 调用解析 |
| `application.yml` | 新增 `paw.attachment.max-content-chars` 配置（可选） |
| `pom.xml` | 新增 PDFBox、POI、jsoup 依赖 |

---

## 4. 核心接口设计

### 4.1 AttachmentParser

```java
package io.agentscope.claw2.web.attachment;

/**
 * Parses file content from an attachment into extractable text.
 * Implementations should be stateless and thread-safe.
 */
public interface AttachmentParser {

    /**
     * Returns true if this parser supports the given MIME type.
     * Called in registry registration order; first match wins.
     */
    boolean supports(String mimeType);

    /**
     * Parses the decoded file content and returns extracted text.
     *
     * @param fileName human-readable file name (for metadata/logging)
     * @param mimeType MIME type of the file
     * @param content  decoded file bytes (never null)
     * @return parsed result; never null
     * @throws Exception on parse failure; caught by registry and degraded
     */
    ParserResult parse(String fileName, String mimeType, byte[] content) throws Exception;
}
```

### 4.2 ParserResult

```java
package io.agentscope.claw2.web.attachment;

import java.util.Map;

/**
 * Result of parsing an attachment file.
 *
 * @param text      extracted text content (may be empty, never null)
 * @param truncated true if text was truncated due to content budget
 * @param metadata  parser-specific metadata (e.g., "pages" → "5", "title" → "Report")
 */
public record ParserResult(
    String text,
    boolean truncated,
    Map<String, String> metadata
) {
    public ParserResult {
        if (text == null) text = "";
        if (metadata == null) metadata = Map.of();
    }
}
```

### 4.3 AttachmentParserRegistry

```java
package io.agentscope.claw2.web.attachment;

import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Routes attachment parsing to the first matching AttachmentParser.
 * Handles truncation and error degradation centrally.
 */
public class AttachmentParserRegistry {

    private static final Logger log = LoggerFactory.getLogger(AttachmentParserRegistry.class);

    private final List<AttachmentParser> parsers;  // ordered; first match wins
    private final int maxContentChars;

    public AttachmentParserRegistry(List<AttachmentParser> parsers, int maxContentChars) {
        this.parsers = List.copyOf(parsers);
        this.maxContentChars = maxContentChars;
    }

    public int getMaxContentChars() {
        return maxContentChars;
    }

    /**
     * Attempts to parse the given attachment content.
     * Returns empty if no parser supports the MIME type, or if parsing fails (degraded).
     */
    public Optional<ParserResult> tryParse(String fileName, String mimeType, byte[] content) {
        if (mimeType == null || mimeType.isBlank()) return Optional.empty();

        for (AttachmentParser parser : parsers) {
            if (!parser.supports(mimeType)) continue;
            try {
                ParserResult result = parser.parse(fileName, mimeType, content);
                return Optional.of(truncateIfNeeded(result));
            } catch (Exception e) {
                log.warn("Attachment parse failed (degraded): file={}, mime={}, error={}",
                         fileName, mimeType, e.getMessage());
                return Optional.empty();  // degrade: skip TextBlock injection
            }
        }
        return Optional.empty();  // no parser found
    }

    private ParserResult truncateIfNeeded(ParserResult result) {
        if (result.text().length() <= maxContentChars) return result;
        String truncated = result.text().substring(0, maxContentChars)
            + "\n\n... [内容已截断，共 " + result.text().length() + " 字符]";
        return new ParserResult(truncated, true, result.metadata());
    }
}
```

---

## 5. 各 Parser 实现规范

### 5.1 PdfAttachmentParser

- **库：** `org.apache.pdfbox:pdfbox:3.0.3`
- **MIME 匹配：** `application/pdf`
- **输出格式：** 纯文本，页间用 `\n\n--- Page N ---\n\n` 分隔
- **metadata：** `pages` → 总页数
- **核心逻辑：**
  ```java
  import org.apache.pdfbox.Loader;
  // PDFBox 3.x: PDDocument.load() was removed; use Loader.loadPDF()
  try (PDDocument doc = Loader.loadPDF(content)) {
      PDFTextStripper stripper = new PDFTextStripper();
      StringBuilder sb = new StringBuilder();
      int pages = doc.getNumberOfPages();
      for (int i = 1; i <= pages; i++) {
          stripper.setStartPage(i);
          stripper.setEndPage(i);
          sb.append("\n\n--- Page ").append(i).append(" ---\n\n");
          sb.append(stripper.getText(doc));
      }
      return new ParserResult(sb.toString().trim(), false, Map.of("pages", String.valueOf(pages)));
  }
  ```
- **限制：** 扫描版 PDF（纯图片）提取为空，降级跳过（不阻塞流程）

### 5.2 ExcelAttachmentParser

- **库：** `org.apache.poi:poi-ooxml:5.3.0`
- **MIME 匹配：**
  - `application/vnd.ms-excel`（.xls）
  - `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`（.xlsx）
- **输出格式：** 每个 sheet 输出 Markdown 表格，sheet 间用 `\n\n## Sheet: {name}\n\n` 分隔
- **metadata：** `sheets` → sheet 数量，`sheetNames` → 逗号分隔的 sheet 名
- **核心逻辑：**
  ```java
  // Security: limit ZIP inflation ratio to prevent decompression bombs
  org.apache.poi.openxml4j.util.ZipSecureFile.setMinInflateRatio(0.01);
  try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(content))) {
      StringBuilder sb = new StringBuilder();
      List<String> names = new ArrayList<>();
      for (int i = 0; i < wb.getNumberOfSheets(); i++) {
          Sheet sheet = wb.getSheetAt(i);
          names.add(sheet.getSheetName());
          sb.append("\n\n## Sheet: ").append(sheet.getSheetName()).append("\n\n");
          appendMarkdownTable(sb, sheet);
      }
      return new ParserResult(sb.toString().trim(), false,
          Map.of("sheets", String.valueOf(wb.getNumberOfSheets()),
                 "sheetNames", String.join(",", names)));
  }
  ```
- **表格转换：** 首行作为表头，单元格用 `|` 分隔，超出行数受 budget 控制

### 5.3 CsvAttachmentParser

- **库：** 无（JDK `BufferedReader`）
- **MIME 匹配：** `text/csv`
- **输出格式：** Markdown 表格（首行作为表头）
- **metadata：** `rows` → 数据行数
- **核心逻辑：**
  - 读取首行作为表头（处理引号转义）
  - 输出 `| col1 | col2 |` + `|------|------|` + 数据行
  - 行数过多时截断

### 5.4 DocxAttachmentParser

- **库：** `org.apache.poi:poi-ooxml:5.3.0`（与 Excel 共用）
- **MIME 匹配：** `application/vnd.openxmlformats-officedocument.wordprocessingml.document`
- **输出格式：** 段落文本 `\n` 分隔；表格转 Markdown 表格
- **metadata：** `paragraphs` → 段落数，`tables` → 表格数
- **核心逻辑：**
  ```java
  // Security: limit ZIP inflation ratio to prevent decompression bombs
  // (default 0.01 = 1% ratio; a 10MB ZIP can expand to at most ~1GB)
  org.apache.poi.openxml4j.util.ZipSecureFile.setMinInflateRatio(0.01);
  try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(content))) {
      StringBuilder sb = new StringBuilder();
      // Use getBodyElements() to preserve document order (paragraphs + tables interleaved)
      for (IBodyElement element : doc.getBodyElements()) {
          if (element instanceof XWPFParagraph p) {
              sb.append(p.getText()).append("\n");
          } else if (element instanceof XWPFTable table) {
              sb.append("\n");
              appendMarkdownTable(sb, table);
          }
      }
      return new ParserResult(sb.toString().trim(), false,
          Map.of("paragraphs", String.valueOf(doc.getParagraphs().size()),
                 "tables", String.valueOf(doc.getTables().size())));
  }
  ```

### 5.5 HtmlAttachmentParser

- **库：** `org.jsoup:jsoup:1.18.1`
- **MIME 匹配：** `text/html`
- **输出格式：** 正文纯文本，保留段落换行（`\n\n` 分隔段落）
- **metadata：** `title` → `<title>` 标签内容
- **核心逻辑：**
  ```java
  Document doc = Jsoup.parse(new ByteArrayInputStream(content), "UTF-8", "");
  String title = doc.title();
  // 移除 script/style 等无关标签
  doc.select("script, style, nav, footer, header").remove();
  // 在块级元素后插入换行，保留段落结构
  doc.select("p, div, h1, h2, h3, h4, h5, h6, li, tr, br").append("\n");
  String text = doc.body() != null ? doc.body().text() : doc.text();
  // 清理多余空行
  String formatted = text.replaceAll("\\n{3,}", "\n\n").trim();
  Map<String, String> meta = title.isEmpty() ? Map.of() : Map.of("title", title);
  return new ParserResult(formatted, false, meta);
  ```

### 5.6 TextAttachmentParser

- **库：** 无（JDK）
- **MIME 匹配：** `text/plain`
- **输出格式：** 原文直接输出
- **metadata：** 无
- **核心逻辑：** `new String(content, StandardCharsets.UTF_8)`
- **注意：** 放最后注册，避免误匹配 `text/*` 子类型

---

## 6. ChatController 集成

### 6.1 构造函数变更

```java
public ChatController(
        ClawBootstrap bootstrap,
        AgentCatalogService catalogService,
        ToolEventBus toolEventBus,
        AttachmentParserRegistry parserRegistry) {   // 新增
    this.gateway = bootstrap.gateway();
    this.sessionAgentManager = bootstrap.gateway().sessionAgentManager();
    this.catalogService = catalogService;
    this.toolEventBus = toolEventBus;
    this.channelManager = bootstrap.channelManager();
    this.parserRegistry = parserRegistry;
}
```

### 6.2 buildUserMessage 改造

> **⚠️ 方法签名变更：** 现有 `buildUserMessage` 为 `private static` 方法。改造后需调用实例字段 `parserRegistry`，因此必须去掉 `static` 修饰符，变为实例方法。所有调用方（`executeChat`）已经是实例方法，无需额外调整。

```java
// 去掉 static 修饰符，因为需要访问实例字段 parserRegistry
private Msg buildUserMessage(String text, List<AttachmentPayload> attachments) {
    if (attachments == null || attachments.isEmpty()) {
        return Msg.builder().role(MsgRole.USER).textContent(text).build();
    }

    List<ContentBlock> blocks = new ArrayList<>();
    blocks.add(TextBlock.builder().text(text).build());

    for (AttachmentPayload att : attachments) {
        if (att == null || att.data() == null || att.data().isEmpty()) continue;

        byte[] decoded = java.util.Base64.getDecoder().decode(att.data());

        // 尝试解析内容
        Optional<ParserResult> parsed = parserRegistry.tryParse(
            att.name(), att.mediaType(), decoded);

        if (parsed.isPresent() && parsed.get().text() != null
                && !parsed.get().text().isBlank()) {
            ParserResult result = parsed.get();
            String header = buildParseHeader(att.name(), result);
            blocks.add(TextBlock.builder().text(header + result.text()).build());
        }

        // 始终保留原始 DataBlock / ImageBlock
        blocks.add(toContentBlock(att));
    }

    return Msg.builder().role(MsgRole.USER).content(blocks).build();
}

private String buildParseHeader(String fileName, ParserResult result) {
    StringBuilder sb = new StringBuilder();
    sb.append("📎 [文件内容: ").append(fileName).append("]");
    if (result.truncated()) {
        sb.append("（内容已截断，仅显示前 ")
          .append(parserRegistry.getMaxContentChars())
          .append(" 字符）");
    }
    sb.append("\n");
    return sb.toString();
}
```

### 6.3 AttachmentParserConfig

```java
package io.agentscope.claw2.web.config;

import io.agentscope.claw2.web.attachment.*;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AttachmentParserConfig {

    @Value("${paw.attachment.max-content-chars:20000}")
    private int maxContentChars;

    @Bean
    public AttachmentParserRegistry attachmentParserRegistry() {
        List<AttachmentParser> parsers = List.of(
            new PdfAttachmentParser(),
            new ExcelAttachmentParser(),
            new CsvAttachmentParser(),
            new DocxAttachmentParser(),
            new HtmlAttachmentParser(),
            new TextAttachmentParser()   // text/plain 放最后
        );
        return new AttachmentParserRegistry(parsers, maxContentChars);
    }
}
```

---

## 7. Maven 依赖

在 `agentscope-paw/pom.xml` 中新增：

```xml
<!-- PDF 解析 -->
<dependency>
    <groupId>org.apache.pdfbox</groupId>
    <artifactId>pdfbox</artifactId>
    <version>3.0.3</version>
</dependency>

<!-- Excel / DOCX 解析 -->
<dependency>
    <groupId>org.apache.poi</groupId>
    <artifactId>poi-ooxml</artifactId>
    <version>5.3.0</version>
</dependency>

<!-- HTML 解析 -->
<dependency>
    <groupId>org.jsoup</groupId>
    <artifactId>jsoup</artifactId>
    <version>1.18.1</version>
</dependency>
```

> CSV / Text 无需额外依赖，使用 JDK 内置能力。

---

## 8. 错误处理与降级

| 场景 | 处理方式 |
|------|----------|
| 无匹配 Parser | 跳过 TextBlock 注入，仅保留 DataBlock，不影响聊天 |
| 解析抛出异常 | `log.warn` + 跳过 TextBlock，保留 DataBlock |
| 解析结果为空（如扫描 PDF） | 跳过 TextBlock，保留 DataBlock |
| 内容超出 budget | 截断并标注 `truncated=true`，header 提示用户 |
| base64 解码失败 | 在 `buildUserMessage` 外层 catch，跳过该附件 |

---

## 8.1 安全考虑

### 8.1.1 ZIP 解压炸弹（DOCX/XLSX）

DOCX 和 XLSX 本质是 ZIP 文件。恶意 ZIP 可能包含高压缩比内容（如 10MB ZIP 解压为 10GB）。

**缓解措施：** POI 的 `ZipSecureFile.setMinInflateRatio(0.01)` 已在各 Parser 实现中调用，限制解压比例为 1%（即 10MB ZIP 最多解压为 1GB）。该值为 POI 默认值，显式声明以增强可读性。

### 8.1.2 XML 实体扩展（XXE）

POI 内部使用 SAX 解析 XML，默认禁用外部实体。POI 5.x 已内置 XXE 防护（`SecureSAXParserFactory`），无需额外配置。但应在测试中验证恶意 XML 不会触发文件读取或 SSRF。

### 8.1.3 恶意 PDF

PDFBox 对畸形 PDF 有一定容错能力，但极端情况可能导致长时间处理或 OOM。当前方案接受此风险（单用户本地工具），未来可通过 `Future.get(timeout)` 增加超时保护。

### 8.1.4 文件大小限制

前端已有 10MB 单文件限制，后端 WebFlux `max-in-memory-size: 50MB`，双重保护。解析过程在内存中操作，不会写入磁盘临时文件。

---

## 9. 测试策略

### 9.1 单元测试

每个 Parser 独立测试，覆盖：

- **正常解析：** 小文件（< 1KB）正确提取文本
- **大文件截断：** 内容超出 budget 时 `truncated=true`
- **异常降级：** 损坏文件抛异常，Registry 返回 `Optional.empty()`
- **空内容：** 空文件返回空 text

### 9.2 集成测试

- `ChatController` 端到端测试：上传 PDF → Agent 收到包含 TextBlock 的 Msg
- Spring context 加载测试：确认 `AttachmentParserRegistry` bean 正确注入

### 9.3 手动验证

- 上传各类文件（PDF/Excel/CSV/DOCX/HTML/TXT），确认 Agent 回复中能引用文件内容
- 上传损坏文件，确认不阻断聊天，控制台有 warn 日志
- 上传超大文件（> 20,000 字符），确认截断提示出现

---

## 10. 配置项

| 配置 | 默认值 | 说明 |
|------|--------|------|
| `paw.attachment.max-content-chars` | `20000` | 每个附件解析内容的最大字符数，超出截断 |

---

## 11. 未来扩展

- **OCR 支持：** 新增 `OcrPdfAttachmentParser`，用 Tesseract 处理扫描版 PDF
- **图片描述：** 调用视觉模型生成图片描述 TextBlock（需 harness 层支持）
- **异步解析：** 大文件改为异步解析 + 进度通知（需 SSE 扩展）
- **更多格式：** PPTX（POI HSLF）、Markdown、JSON 等

---

## 12. 文件清单

| 文件 | 动作 | 估算行数 |
|------|------|----------|
| `AttachmentParser.java` | 新增 | ~25 |
| `ParserResult.java` | 新增 | ~20 |
| `AttachmentParserRegistry.java` | 新增 | ~60 |
| `PdfAttachmentParser.java` | 新增 | ~50 |
| `ExcelAttachmentParser.java` | 新增 | ~80 |
| `CsvAttachmentParser.java` | 新增 | ~60 |
| `DocxAttachmentParser.java` | 新增 | ~60 |
| `HtmlAttachmentParser.java` | 新增 | ~40 |
| `TextAttachmentParser.java` | 新增 | ~25 |
| `AttachmentParserConfig.java` | 新增 | ~25 |
| `ChatController.java` | 修改 | ~30 改动 |
| `application.yml` | 修改 | ~3 |
| `pom.xml` | 修改 | ~15 |
| **总计** | | ~490 行 |
