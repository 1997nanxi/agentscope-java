# Chat Attachment Content Parsing Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在后端增加"附件内容解析层"，将上传的 PDF、Excel、CSV、DOCX、HTML、纯文本文件内容提取为文本，以 `TextBlock` 注入 `Msg.content`，让 Agent 直接"看到"文件内容。

**Architecture:** 新增 `AttachmentParser` 接口 + `AttachmentParserRegistry`（按 MIME 路由，先注册先匹配）。6 个 Parser 实现（PDF→PDFBox, Excel/DOCX→POI, HTML→jsoup, CSV/TXT→JDK）。在 `ChatController.buildUserMessage` 中调用 `registry.tryParse()`，解析结果以 TextBlock 注入，同时保留原始 DataBlock。解析失败降级为跳过（不阻断聊天）。

**Tech Stack:** Java 17 + Spring Boot WebFlux（后端）；Apache PDFBox 3.0.3（PDF）；Apache POI 5.3.0（Excel/DOCX）；jsoup 1.18.1（HTML）；JUnit 5 + Mockito（测试）。

**Design Spec:** `docs/superpowers/specs/2026-06-10-attachment-content-parsing-design.md`

---

## File Structure

| 文件 | 动作 | 职责 |
|------|------|------|
| `src/main/java/io/agentscope/claw2/web/attachment/AttachmentParser.java` | 新增 | 接口：`supports(mimeType)` + `parse(fileName, mimeType, content)` |
| `src/main/java/io/agentscope/claw2/web/attachment/ParserResult.java` | 新增 | record：`text` + `truncated` + `metadata` |
| `src/main/java/io/agentscope/claw2/web/attachment/AttachmentParserRegistry.java` | 新增 | Registry：按 MIME 路由，截断，错误降级 |
| `src/main/java/io/agentscope/claw2/web/attachment/TextAttachmentParser.java` | 新增 | text/plain → UTF-8 字符串 |
| `src/main/java/io/agentscope/claw2/web/attachment/CsvAttachmentParser.java` | 新增 | text/csv → Markdown 表格 |
| `src/main/java/io/agentscope/claw2/web/attachment/HtmlAttachmentParser.java` | 新增 | text/html → jsoup 正文提取 |
| `src/main/java/io/agentscope/claw2/web/attachment/PdfAttachmentParser.java` | 新增 | application/pdf → PDFBox 文本提取 |
| `src/main/java/io/agentscope/claw2/web/attachment/ExcelAttachmentParser.java` | 新增 | Excel → POI Markdown 表格 |
| `src/main/java/io/agentscope/claw2/web/attachment/DocxAttachmentParser.java` | 新增 | DOCX → POI 段落 + 表格 |
| `src/main/java/io/agentscope/claw2/web/config/AttachmentParserConfig.java` | 新增 | @Configuration，注册 Parser beans |
| `src/main/java/io/agentscope/claw2/web/api/ChatController.java` | 修改 | 注入 Registry，修改 `buildUserMessage`（去 static），调用解析 |
| `src/main/resources/application.yml` | 修改 | 新增 `paw.attachment.max-content-chars` |
| `pom.xml` | 修改 | 新增 PDFBox、POI、jsoup 依赖 |

> **所有路径的根目录：** `agentscope-examples/agents/agentscope-paw/`

---

## Task 1: Maven 依赖

**Files:**
- Modify: `pom.xml:48-148`

---

- [ ] **Step 1: 在 pom.xml 的 `<dependencies>` 末尾添加 3 个新依赖**

在 `pom.xml` 的 `</dependencies>` 关闭标签前（当前第 148 行 `reactor-test` 之后）添加：

```xml
        <!-- PDF parsing -->
        <dependency>
            <groupId>org.apache.pdfbox</groupId>
            <artifactId>pdfbox</artifactId>
            <version>3.0.3</version>
        </dependency>

        <!-- Excel / DOCX parsing -->
        <dependency>
            <groupId>org.apache.poi</groupId>
            <artifactId>poi-ooxml</artifactId>
            <version>5.3.0</version>
        </dependency>

        <!-- HTML parsing -->
        <dependency>
            <groupId>org.jsoup</groupId>
            <artifactId>jsoup</artifactId>
            <version>1.18.1</version>
        </dependency>
```

---

- [ ] **Step 2: 验证依赖下载**

Run: `mvn dependency:resolve -pl agentscope-examples/agents/agentscope-paw -q`
Expected: BUILD SUCCESS（无报错）

---

- [ ] **Step 3: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/pom.xml
git commit -m "feat(paw): add PDFBox, POI, jsoup dependencies for attachment parsing"
```

---

## Task 2: ParserResult record + 测试

**Files:**
- Create: `src/main/java/io/agentscope/claw2/web/attachment/ParserResult.java`
- Create: `src/test/java/io/agentscope/claw2/web/attachment/ParserResultTest.java`

---

- [ ] **Step 1: Write the failing test**

Create `src/test/java/io/agentscope/claw2/web/attachment/ParserResultTest.java`:

```java
package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ParserResultTest {

    @Test
    void constructor_normalizesNullTextToEmpty() {
        ParserResult r = new ParserResult(null, false, null);
        assertEquals("", r.text());
        assertFalse(r.truncated());
        assertNotNull(r.metadata());
        assertTrue(r.metadata().isEmpty());
    }

    @Test
    void constructor_preservesValues() {
        ParserResult r = new ParserResult("hello", true, Map.of("pages", "3"));
        assertEquals("hello", r.text());
        assertTrue(r.truncated());
        assertEquals("3", r.metadata().get("pages"));
    }
}
```

---

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=ParserResultTest -q`
Expected: FAIL — `ParserResult` class does not exist

---

- [ ] **Step 3: Write minimal implementation**

Create `src/main/java/io/agentscope/claw2/web/attachment/ParserResult.java`:

```java
package io.agentscope.claw2.web.attachment;

import java.util.Map;

/**
 * Result of parsing an attachment file.
 *
 * @param text extracted text content (may be empty, never null)
 * @param truncated true if text was truncated due to content budget
 * @param metadata parser-specific metadata (e.g., "pages" -> "5", "title" -> "Report")
 */
public record ParserResult(String text, boolean truncated, Map<String, String> metadata) {

    public ParserResult {
        if (text == null) text = "";
        if (metadata == null) metadata = Map.of();
    }
}
```

---

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=ParserResultTest -q`
Expected: PASS (2 tests)

---

- [ ] **Step 5: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/attachment/ParserResult.java
git add agentscope-examples/agents/agentscope-paw/src/test/java/io/agentscope/claw2/web/attachment/ParserResultTest.java
git commit -m "feat(paw): add ParserResult record for attachment parsing"
```

---

## Task 3: AttachmentParser 接口

**Files:**
- Create: `src/main/java/io/agentscope/claw2/web/attachment/AttachmentParser.java`

> 接口本身无需独立测试（纯接口，通过 Registry 和各 Parser 的测试覆盖）。

---

- [ ] **Step 1: 创建 AttachmentParser 接口**

Create `src/main/java/io/agentscope/claw2/web/attachment/AttachmentParser.java`:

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
     * @param content decoded file bytes (never null)
     * @return parsed result; never null
     * @throws Exception on parse failure; caught by registry and degraded
     */
    ParserResult parse(String fileName, String mimeType, byte[] content) throws Exception;
}
```

---

- [ ] **Step 2: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/attachment/AttachmentParser.java
git commit -m "feat(paw): add AttachmentParser interface for content extraction"
```

---

## Task 4: AttachmentParserRegistry + 测试

**Files:**
- Create: `src/main/java/io/agentscope/claw2/web/attachment/AttachmentParserRegistry.java`
- Create: `src/test/java/io/agentscope/claw2/web/attachment/AttachmentParserRegistryTest.java`

---

- [ ] **Step 1: Write the failing test**

Create `src/test/java/io/agentscope/claw2/web/attachment/AttachmentParserRegistryTest.java`:

```java
package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class AttachmentParserRegistryTest {

    @Test
    void tryParse_returnsEmpty_whenMimeTypeIsNull() {
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(), 1000);
        assertTrue(registry.tryParse("f.txt", null, new byte[0]).isEmpty());
    }

    @Test
    void tryParse_returnsEmpty_whenNoParserMatches() {
        AttachmentParser noMatch = new AttachmentParser() {
            @Override
            public boolean supports(String mimeType) { return false; }
            @Override
            public ParserResult parse(String fileName, String mimeType, byte[] content) {
                return new ParserResult("", false, Map.of());
            }
        };
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(noMatch), 1000);
        assertTrue(registry.tryParse("f.xyz", "application/xyz", new byte[0]).isEmpty());
    }

    @Test
    void tryParse_returnsResult_fromFirstMatchingParser() {
        AttachmentParser matching = new AttachmentParser() {
            @Override
            public boolean supports(String mimeType) { return "text/plain".equals(mimeType); }
            @Override
            public ParserResult parse(String fileName, String mimeType, byte[] content) {
                return new ParserResult("parsed!", false, Map.of());
            }
        };
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(matching), 1000);
        Optional<ParserResult> result = registry.tryParse("f.txt", "text/plain", new byte[0]);
        assertTrue(result.isPresent());
        assertEquals("parsed!", result.get().text());
    }

    @Test
    void tryParse_degradesToEmpty_whenParserThrows() {
        AttachmentParser broken = new AttachmentParser() {
            @Override
            public boolean supports(String mimeType) { return true; }
            @Override
            public ParserResult parse(String fileName, String mimeType, byte[] content)
                    throws Exception { throw new RuntimeException("boom"); }
        };
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(broken), 1000);
        assertTrue(registry.tryParse("f.bin", "application/octet-stream", new byte[0]).isEmpty());
    }

    @Test
    void tryParse_truncates_whenTextExceedsBudget() {
        AttachmentParser longParser = new AttachmentParser() {
            @Override
            public boolean supports(String mimeType) { return true; }
            @Override
            public ParserResult parse(String fileName, String mimeType, byte[] content) {
                return new ParserResult("x".repeat(500), false, Map.of());
            }
        };
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(longParser), 100);
        Optional<ParserResult> result = registry.tryParse("f.txt", "text/plain", new byte[0]);
        assertTrue(result.isPresent());
        assertTrue(result.get().truncated());
        assertTrue(result.get().text().length() < 500);
        assertTrue(result.get().text().contains("内容已截断"));
    }

    @Test
    void tryParse_doesNotTruncate_whenWithinBudget() {
        AttachmentParser shortParser = new AttachmentParser() {
            @Override
            public boolean supports(String mimeType) { return true; }
            @Override
            public ParserResult parse(String fileName, String mimeType, byte[] content) {
                return new ParserResult("short", false, Map.of());
            }
        };
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(shortParser), 100);
        Optional<ParserResult> result = registry.tryParse("f.txt", "text/plain", new byte[0]);
        assertTrue(result.isPresent());
        assertFalse(result.get().truncated());
        assertEquals("short", result.get().text());
    }

    @Test
    void getMaxContentChars_returnsConfiguredValue() {
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(), 42);
        assertEquals(42, registry.getMaxContentChars());
    }
}
```

---

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=AttachmentParserRegistryTest -q`
Expected: FAIL — `AttachmentParserRegistry` class does not exist

---

- [ ] **Step 3: Write minimal implementation**

Create `src/main/java/io/agentscope/claw2/web/attachment/AttachmentParserRegistry.java`:

```java
package io.agentscope.claw2.web.attachment;

import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Routes attachment parsing to the first matching {@link AttachmentParser}.
 * Handles truncation and error degradation centrally.
 */
public class AttachmentParserRegistry {

    private static final Logger log = LoggerFactory.getLogger(AttachmentParserRegistry.class);

    private final List<AttachmentParser> parsers;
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
                return Optional.empty();
            }
        }
        return Optional.empty();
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

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=AttachmentParserRegistryTest -q`
Expected: PASS (7 tests)

---

- [ ] **Step 5: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/attachment/AttachmentParserRegistry.java
git add agentscope-examples/agents/agentscope-paw/src/test/java/io/agentscope/claw2/web/attachment/AttachmentParserRegistryTest.java
git commit -m "feat(paw): add AttachmentParserRegistry with truncation and error degradation"
```

---

## Task 5: TextAttachmentParser + 测试

**Files:**
- Create: `src/main/java/io/agentscope/claw2/web/attachment/TextAttachmentParser.java`
- Create: `src/test/java/io/agentscope/claw2/web/attachment/TextAttachmentParserTest.java`

---

- [ ] **Step 1: Write the failing test**

Create `src/test/java/io/agentscope/claw2/web/attachment/TextAttachmentParserTest.java`:

```java
package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class TextAttachmentParserTest {

    private final TextAttachmentParser parser = new TextAttachmentParser();

    @Test
    void supports_textPlain() {
        assertTrue(parser.supports("text/plain"));
    }

    @Test
    void doesNotSupport_otherMime() {
        assertFalse(parser.supports("text/html"));
        assertFalse(parser.supports("text/csv"));
        assertFalse(parser.supports("application/pdf"));
    }

    @Test
    void parse_returnsUtf8String() {
        byte[] content = "Hello, 世界!".getBytes(StandardCharsets.UTF_8);
        ParserResult result = parser.parse("test.txt", "text/plain", content);
        assertEquals("Hello, 世界!", result.text());
        assertFalse(result.truncated());
        assertTrue(result.metadata().isEmpty());
    }

    @Test
    void parse_handlesEmptyContent() {
        ParserResult result = parser.parse("empty.txt", "text/plain", new byte[0]);
        assertEquals("", result.text());
    }
}
```

---

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=TextAttachmentParserTest -q`
Expected: FAIL — `TextAttachmentParser` class does not exist

---

- [ ] **Step 3: Write minimal implementation**

Create `src/main/java/io/agentscope/claw2/web/attachment/TextAttachmentParser.java`:

```java
package io.agentscope.claw2.web.attachment;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Parses {@code text/plain} files by decoding bytes as UTF-8.
 */
public class TextAttachmentParser implements AttachmentParser {

    @Override
    public boolean supports(String mimeType) {
        return "text/plain".equals(mimeType);
    }

    @Override
    public ParserResult parse(String fileName, String mimeType, byte[] content) {
        String text = new String(content, StandardCharsets.UTF_8);
        return new ParserResult(text, false, Map.of());
    }
}
```

---

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=TextAttachmentParserTest -q`
Expected: PASS (4 tests)

---

- [ ] **Step 5: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/attachment/TextAttachmentParser.java
git add agentscope-examples/agents/agentscope-paw/src/test/java/io/agentscope/claw2/web/attachment/TextAttachmentParserTest.java
git commit -m "feat(paw): add TextAttachmentParser for text/plain files"
```

---

## Task 6: CsvAttachmentParser + 测试

**Files:**
- Create: `src/main/java/io/agentscope/claw2/web/attachment/CsvAttachmentParser.java`
- Create: `src/test/java/io/agentscope/claw2/web/attachment/CsvAttachmentParserTest.java`

---

- [ ] **Step 1: Write the failing test**

Create `src/test/java/io/agentscope/claw2/web/attachment/CsvAttachmentParserTest.java`:

```java
package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class CsvAttachmentParserTest {

    private final CsvAttachmentParser parser = new CsvAttachmentParser();

    @Test
    void supports_textCsv() {
        assertTrue(parser.supports("text/csv"));
    }

    @Test
    void doesNotSupport_otherMime() {
        assertFalse(parser.supports("text/plain"));
        assertFalse(parser.supports("text/csv;charset=utf-8"));
    }

    @Test
    void parse_producesMarkdownTable() {
        String csv = "name,age\nAlice,30\nBob,25";
        ParserResult result = parser.parse("data.csv", "text/csv",
                csv.getBytes(StandardCharsets.UTF_8));
        String text = result.text();
        assertTrue(text.contains("| name | age |"), "header row expected");
        assertTrue(text.contains("|------|-----|"), "separator row expected");
        assertTrue(text.contains("| Alice | 30 |"), "data row expected");
        assertTrue(text.contains("| Bob | 25 |"), "data row expected");
        assertEquals("2", result.metadata().get("rows"));
    }

    @Test
    void parse_handlesQuotedFields() {
        String csv = "name,desc\n\"Alice\",\"hello, world\"";
        ParserResult result = parser.parse("q.csv", "text/csv",
                csv.getBytes(StandardCharsets.UTF_8));
        assertTrue(result.text().contains("hello, world"));
    }

    @Test
    void parse_handlesEmptyContent() {
        ParserResult result = parser.parse("empty.csv", "text/csv", new byte[0]);
        assertEquals("", result.text());
        assertEquals("0", result.metadata().get("rows"));
    }

    @Test
    void parse_headerOnly_producesHeaderButNoDataRows() {
        String csv = "col1,col2";
        ParserResult result = parser.parse("h.csv", "text/csv",
                csv.getBytes(StandardCharsets.UTF_8));
        assertTrue(result.text().contains("| col1 | col2 |"));
        assertTrue(result.text().contains("|------|------|"));
        assertEquals("0", result.metadata().get("rows"));
    }
}
```

---

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=CsvAttachmentParserTest -q`
Expected: FAIL — `CsvAttachmentParser` class does not exist

---

- [ ] **Step 3: Write minimal implementation**

Create `src/main/java/io/agentscope/claw2/web/attachment/CsvAttachmentParser.java`:

```java
package io.agentscope.claw2.web.attachment;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Parses {@code text/csv} files into Markdown tables.
 * Uses JDK {@link BufferedReader} — no external dependencies.
 */
public class CsvAttachmentParser implements AttachmentParser {

    @Override
    public boolean supports(String mimeType) {
        return "text/csv".equals(mimeType);
    }

    @Override
    public ParserResult parse(String fileName, String mimeType, byte[] content) throws Exception {
        List<String[]> rows = parseCsvRows(content);
        if (rows.isEmpty()) {
            return new ParserResult("", false, Map.of("rows", "0"));
        }

        String[] header = rows.get(0);
        StringBuilder sb = new StringBuilder();
        sb.append("| ").append(String.join(" | ", header)).append(" |\n");
        sb.append("|");
        for (int i = 0; i < header.length; i++) {
            sb.append("------|");
        }
        sb.append("\n");

        int dataRows = 0;
        for (int i = 1; i < rows.size(); i++) {
            String[] row = rows.get(i);
            sb.append("| ").append(String.join(" | ", row)).append(" |\n");
            dataRows++;
        }

        return new ParserResult(sb.toString().trim(), false,
                Map.of("rows", String.valueOf(dataRows)));
    }

    private List<String[]> parseCsvRows(byte[] content) throws Exception {
        List<String[]> rows = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new ByteArrayInputStream(content), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                rows.add(parseCsvLine(line));
            }
        }
        return rows;
    }

    /**
     * Simple CSV line parser that handles quoted fields (RFC 4180 subset).
     * Does not handle embedded newlines in quoted fields.
     */
    private String[] parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    current.append(c);
                }
            } else {
                if (c == '"') {
                    inQuotes = true;
                } else if (c == ',') {
                    fields.add(current.toString().trim());
                    current.setLength(0);
                } else {
                    current.append(c);
                }
            }
        }
        fields.add(current.toString().trim());
        return fields.toArray(new String[0]);
    }
}
```

---

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=CsvAttachmentParserTest -q`
Expected: PASS (6 tests)

---

- [ ] **Step 5: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/attachment/CsvAttachmentParser.java
git add agentscope-examples/agents/agentscope-paw/src/test/java/io/agentscope/claw2/web/attachment/CsvAttachmentParserTest.java
git commit -m "feat(paw): add CsvAttachmentParser for text/csv files"
```

---

## Task 7: HtmlAttachmentParser + 测试

**Files:**
- Create: `src/main/java/io/agentscope/claw2/web/attachment/HtmlAttachmentParser.java`
- Create: `src/test/java/io/agentscope/claw2/web/attachment/HtmlAttachmentParserTest.java`

---

- [ ] **Step 1: Write the failing test**

Create `src/test/java/io/agentscope/claw2/web/attachment/HtmlAttachmentParserTest.java`:

```java
package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class HtmlAttachmentParserTest {

    private final HtmlAttachmentParser parser = new HtmlAttachmentParser();

    @Test
    void supports_textHtml() {
        assertTrue(parser.supports("text/html"));
    }

    @Test
    void doesNotSupport_otherMime() {
        assertFalse(parser.supports("text/plain"));
        assertFalse(parser.supports("application/xml"));
    }

    @Test
    void parse_extractsBodyText() {
        String html = "<html><body><p>Hello world</p></body></html>";
        ParserResult result = parser.parse("page.html", "text/html",
                html.getBytes(StandardCharsets.UTF_8));
        assertTrue(result.text().contains("Hello world"));
    }

    @Test
    void parse_removesScriptAndStyle() {
        String html = "<html><head><style>.x{}</style></head>"
                + "<body><script>alert(1)</script><p>visible</p></body></html>";
        ParserResult result = parser.parse("page.html", "text/html",
                html.getBytes(StandardCharsets.UTF_8));
        assertFalse(result.text().contains("alert"));
        assertFalse(result.text().contains(".x{}"));
        assertTrue(result.text().contains("visible"));
    }

    @Test
    void parse_extractsTitle() {
        String html = "<html><head><title>My Page</title></head><body><p>content</p></body></html>";
        ParserResult result = parser.parse("page.html", "text/html",
                html.getBytes(StandardCharsets.UTF_8));
        assertEquals("My Page", result.metadata().get("title"));
    }

    @Test
    void parse_preservesParagraphBreaks() {
        String html = "<html><body><p>First</p><p>Second</p></body></html>";
        ParserResult result = parser.parse("page.html", "text/html",
                html.getBytes(StandardCharsets.UTF_8));
        assertTrue(result.text().contains("First"));
        assertTrue(result.text().contains("Second"));
        String text = result.text();
        int firstIdx = text.indexOf("First");
        int secondIdx = text.indexOf("Second");
        assertTrue(secondIdx > firstIdx);
        String between = text.substring(firstIdx + 5, secondIdx);
        assertTrue(between.contains("\n"), "paragraphs should be separated by newlines");
    }

    @Test
    void parse_handlesEmptyContent() {
        ParserResult result = parser.parse("empty.html", "text/html", new byte[0]);
        assertEquals("", result.text());
    }
}
```

---

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=HtmlAttachmentParserTest -q`
Expected: FAIL — `HtmlAttachmentParser` class does not exist

---

- [ ] **Step 3: Write minimal implementation**

Create `src/main/java/io/agentscope/claw2/web/attachment/HtmlAttachmentParser.java`:

```java
package io.agentscope.claw2.web.attachment;

import java.io.ByteArrayInputStream;
import java.util.Map;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

/**
 * Parses {@code text/html} files using jsoup.
 * Strips script/style/nav/footer/header, preserves paragraph structure.
 */
public class HtmlAttachmentParser implements AttachmentParser {

    @Override
    public boolean supports(String mimeType) {
        return "text/html".equals(mimeType);
    }

    @Override
    public ParserResult parse(String fileName, String mimeType, byte[] content) throws Exception {
        Document doc = Jsoup.parse(new ByteArrayInputStream(content), "UTF-8", "");
        String title = doc.title();

        // Remove non-content elements
        doc.select("script, style, nav, footer, header").remove();

        // Append newlines after block-level elements to preserve paragraph structure
        doc.select("p, div, h1, h2, h3, h4, h5, h6, li, tr, br").append("\n");

        String text = doc.body() != null ? doc.body().text() : doc.text();

        // Collapse excessive blank lines
        String formatted = text.replaceAll("\\n{3,}", "\n\n").trim();

        Map<String, String> meta = title.isEmpty() ? Map.of() : Map.of("title", title);
        return new ParserResult(formatted, false, meta);
    }
}
```

---

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=HtmlAttachmentParserTest -q`
Expected: PASS (6 tests)

---

- [ ] **Step 5: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/attachment/HtmlAttachmentParser.java
git add agentscope-examples/agents/agentscope-paw/src/test/java/io/agentscope/claw2/web/attachment/HtmlAttachmentParserTest.java
git commit -m "feat(paw): add HtmlAttachmentParser using jsoup"
```

---

## Task 8: PdfAttachmentParser + 测试

**Files:**
- Create: `src/main/java/io/agentscope/claw2/web/attachment/PdfAttachmentParser.java`
- Create: `src/test/java/io/agentscope/claw2/web/attachment/PdfAttachmentParserTest.java`

---

- [ ] **Step 1: Write the failing test**

Create `src/test/java/io/agentscope/claw2/web/attachment/PdfAttachmentParserTest.java`:

```java
package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class PdfAttachmentParserTest {

    private final PdfAttachmentParser parser = new PdfAttachmentParser();

    @Test
    void supports_applicationPdf() {
        assertTrue(parser.supports("application/pdf"));
    }

    @Test
    void doesNotSupport_otherMime() {
        assertFalse(parser.supports("text/plain"));
        assertFalse(parser.supports("application/zip"));
    }

    @Test
    void parse_extractsTextFromSimplePdf() throws Exception {
        // Programmatically create a minimal one-page PDF with PDFBox
        try (org.apache.pdfbox.pdmodel.PDDocument doc =
                     new org.apache.pdfbox.pdmodel.PDDocument()) {
            org.apache.pdfbox.pdmodel.PDPage page =
                    new org.apache.pdfbox.pdmodel.PDPage();
            doc.addPage(page);
            try (org.apache.pdfbox.pdmodel.PDPageContentStream cs =
                         new org.apache.pdfbox.pdmodel.PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(org.apache.pdfbox.pdmodel.font.PDType1Font.HELVETICA, 12);
                cs.newLineAtOffset(100, 700);
                cs.showText("Hello PDF world");
                cs.endText();
            }
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            doc.save(baos);

            ParserResult result = parser.parse("test.pdf", "application/pdf", baos.toByteArray());
            assertTrue(result.text().contains("Hello PDF world"));
            assertEquals("1", result.metadata().get("pages"));
        }
    }

    @Test
    void parse_degradesOnInvalidContent() {
        // Invalid PDF bytes should cause an exception; registry catches and degrades.
        assertThrows(Exception.class, () ->
                parser.parse("bad.pdf", "application/pdf", new byte[]{1, 2, 3}));
    }
}
```

> **Note:** We don't generate a real PDF in the unit test (that would require a PDF writer dependency).
> The valid-PDF path is covered by the manual integration test in Task 14.
> This test verifies the degradation path — invalid bytes cause an exception, which the registry catches.

---

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=PdfAttachmentParserTest -q`
Expected: FAIL — `PdfAttachmentParser` class does not exist

---

- [ ] **Step 3: Write minimal implementation**

Create `src/main/java/io/agentscope/claw2/web/attachment/PdfAttachmentParser.java`:

```java
package io.agentscope.claw2.web.attachment;

import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

/**
 * Parses {@code application/pdf} files using Apache PDFBox 3.x.
 * Extracts text page by page, separated by {@code --- Page N ---} markers.
 *
 * <p>Scanned PDFs (image-only) will produce empty text — the registry degrades gracefully.
 */
public class PdfAttachmentParser implements AttachmentParser {

    @Override
    public boolean supports(String mimeType) {
        return "application/pdf".equals(mimeType);
    }

    @Override
    public ParserResult parse(String fileName, String mimeType, byte[] content) throws Exception {
        try (PDDocument doc = Loader.loadPDF(content)) {
            PDFTextStripper stripper = new PDFTextStripper();
            int pages = doc.getNumberOfPages();
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i <= pages; i++) {
                stripper.setStartPage(i);
                stripper.setEndPage(i);
                sb.append("\n\n--- Page ").append(i).append(" ---\n\n");
                sb.append(stripper.getText(doc));
            }
            return new ParserResult(sb.toString().trim(), false,
                    Map.of("pages", String.valueOf(pages)));
        }
    }
}
```

---

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=PdfAttachmentParserTest -q`
Expected: PASS (3 tests)

---

- [ ] **Step 5: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/attachment/PdfAttachmentParser.java
git add agentscope-examples/agents/agentscope-paw/src/test/java/io/agentscope/claw2/web/attachment/PdfAttachmentParserTest.java
git commit -m "feat(paw): add PdfAttachmentParser using PDFBox 3.x"
```

---

## Task 9: ExcelAttachmentParser + 测试

**Files:**
- Create: `src/main/java/io/agentscope/claw2/web/attachment/ExcelAttachmentParser.java`
- Create: `src/test/java/io/agentscope/claw2/web/attachment/ExcelAttachmentParserTest.java`

---

- [ ] **Step 1: Write the failing test**

Create `src/test/java/io/agentscope/claw2/web/attachment/ExcelAttachmentParserTest.java`:

```java
package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ExcelAttachmentParserTest {

    private final ExcelAttachmentParser parser = new ExcelAttachmentParser();

    @Test
    void supports_xls() {
        assertTrue(parser.supports("application/vnd.ms-excel"));
    }

    @Test
    void supports_xlsx() {
        assertTrue(parser.supports(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
    }

    @Test
    void doesNotSupport_otherMime() {
        assertFalse(parser.supports("text/plain"));
        assertFalse(parser.supports("application/pdf"));
    }

    @Test
    void parse_extractsSheetDataAsMarkdown() throws Exception {
        // Create a minimal XLSX workbook programmatically using POI
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb =
                     new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            org.apache.poi.ss.usermodel.Sheet sheet = wb.createSheet("Sales");
            org.apache.poi.ss.usermodel.Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("Product");
            header.createCell(1).setCellValue("Qty");
            org.apache.poi.ss.usermodel.Row data = sheet.createRow(1);
            data.createCell(0).setCellValue("Widget");
            data.createCell(1).setCellValue(42);

            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            wb.write(baos);

            ParserResult result = parser.parse("test.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    baos.toByteArray());
            assertTrue(result.text().contains("Product"));
            assertTrue(result.text().contains("Widget"));
            assertTrue(result.text().contains("42"));
            assertEquals("1", result.metadata().get("sheets"));
            assertEquals("Sales", result.metadata().get("sheetNames"));
        }
    }

    @Test
    void parse_degradesOnInvalidContent() {
        assertThrows(Exception.class, () ->
                parser.parse("bad.xlsx",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        new byte[]{1, 2, 3}));
    }
}
```

---

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=ExcelAttachmentParserTest -q`
Expected: FAIL — `ExcelAttachmentParser` class does not exist

---

- [ ] **Step 3: Write minimal implementation**

Create `src/main/java/io/agentscope/claw2/web/attachment/ExcelAttachmentParser.java`:

```java
package io.agentscope.claw2.web.attachment;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

/**
 * Parses Excel files ({@code .xls} and {@code .xlsx}) into Markdown tables.
 * Each sheet becomes a separate Markdown table with a {@code ## Sheet: name} header.
 *
 * <p>Sets {@link ZipSecureFile#setMinInflateRatio(double)} to 0.01 to guard against
 * ZIP decompression bombs (DOCX/XLSX are ZIP-based).
 */
public class ExcelAttachmentParser implements AttachmentParser {

    // Set once at class-load time. 0.01 is the POI default; declared
    // explicitly so the security intent is visible in code review.
    static {
        ZipSecureFile.setMinInflateRatio(0.01);
    }

    @Override
    public boolean supports(String mimeType) {
        return "application/vnd.ms-excel".equals(mimeType)
                || "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        .equals(mimeType);
    }

    @Override
    public ParserResult parse(String fileName, String mimeType, byte[] content) throws Exception {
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
    }

    private void appendMarkdownTable(StringBuilder sb, Sheet sheet) {
        if (sheet.getPhysicalNumberOfRows() == 0) return;

        List<String[]> rows = new ArrayList<>();
        int maxCols = 0;
        for (Row row : sheet) {
            int lastCell = row.getLastCellNum();
            if (lastCell <= 0) continue;
            String[] cells = new String[lastCell];
            for (int c = 0; c < lastCell; c++) {
                cells[c] = getCellValueAsString(row.getCell(c));
            }
            rows.add(cells);
            maxCols = Math.max(maxCols, lastCell);
        }

        if (rows.isEmpty() || maxCols == 0) return;

        // Header row
        sb.append("| ");
        for (int c = 0; c < maxCols; c++) {
            sb.append(rows.get(0).length > c ? rows.get(0)[c] : "").append(" | ");
        }
        sb.append("\n");

        // Separator
        sb.append("|");
        for (int c = 0; c < maxCols; c++) {
            sb.append("------|");
        }
        sb.append("\n");

        // Data rows
        for (int i = 1; i < rows.size(); i++) {
            String[] row = rows.get(i);
            sb.append("| ");
            for (int c = 0; c < maxCols; c++) {
                sb.append(row.length > c ? row[c] : "").append(" | ");
            }
            sb.append("\n");
        }
    }

    private String getCellValueAsString(Cell cell) {
        if (cell == null) return "";
        if (cell.getCellType() == CellType.NUMERIC) {
            double val = cell.getNumericCellValue();
            if (val == Math.floor(val) && !Double.isInfinite(val)) {
                return String.valueOf((long) val);
            }
            return String.valueOf(val);
        }
        return cell.toString().trim();
    }
}
```

---

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=ExcelAttachmentParserTest -q`
Expected: PASS (4 tests)

---

- [ ] **Step 5: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/attachment/ExcelAttachmentParser.java
git add agentscope-examples/agents/agentscope-paw/src/test/java/io/agentscope/claw2/web/attachment/ExcelAttachmentParserTest.java
git commit -m "feat(paw): add ExcelAttachmentParser for XLS/XLSX files"
```

---

## Task 10: DocxAttachmentParser + 测试

**Files:**
- Create: `src/main/java/io/agentscope/claw2/web/attachment/DocxAttachmentParser.java`
- Create: `src/test/java/io/agentscope/claw2/web/attachment/DocxAttachmentParserTest.java`

---

- [ ] **Step 1: Write the failing test**

Create `src/test/java/io/agentscope/claw2/web/attachment/DocxAttachmentParserTest.java`:

```java
package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class DocxAttachmentParserTest {

    private final DocxAttachmentParser parser = new DocxAttachmentParser();

    @Test
    void supports_docx() {
        assertTrue(parser.supports(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"));
    }

    @Test
    void doesNotSupport_otherMime() {
        assertFalse(parser.supports("text/plain"));
        assertFalse(parser.supports("application/pdf"));
        assertFalse(parser.supports("application/vnd.ms-excel"));
    }

    @Test
    void parse_extractsParagraphText() throws Exception {
        // Create a minimal DOCX programmatically using POI
        try (org.apache.poi.xwpf.usermodel.XWPFDocument doc =
                     new org.apache.poi.xwpf.usermodel.XWPFDocument()) {
            doc.createParagraph().setText("Hello DOCX world");
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            doc.write(baos);

            ParserResult result = parser.parse("test.docx",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    baos.toByteArray());
            assertTrue(result.text().contains("Hello DOCX world"));
            assertEquals("1", result.metadata().get("paragraphs"));
        }
    }

    @Test
    void parse_degradesOnInvalidContent() {
        assertThrows(Exception.class, () ->
                parser.parse("bad.docx",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        new byte[]{1, 2, 3}));
    }
}
```

---

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=DocxAttachmentParserTest -q`
Expected: FAIL — `DocxAttachmentParser` class does not exist

---

- [ ] **Step 3: Write minimal implementation**

Create `src/main/java/io/agentscope/claw2/web/attachment/DocxAttachmentParser.java`:

```java
package io.agentscope.claw2.web.attachment;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

/**
 * Parses {@code .docx} files using Apache POI XWPF.
 * Preserves document order (paragraphs and tables interleaved) via
 * {@link XWPFDocument#getBodyElements()}.
 *
 * <p>Sets {@link ZipSecureFile#setMinInflateRatio(double)} to 0.01 to guard against
 * ZIP decompression bombs.
 */
public class DocxAttachmentParser implements AttachmentParser {

    // Set once at class-load time. 0.01 is the POI default; declared
    // explicitly so the security intent is visible in code review.
    static {
        ZipSecureFile.setMinInflateRatio(0.01);
    }

    @Override
    public boolean supports(String mimeType) {
        return "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                .equals(mimeType);
    }

    @Override
    public ParserResult parse(String fileName, String mimeType, byte[] content) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(content))) {
            StringBuilder sb = new StringBuilder();
            int tableCount = 0;

            // Use getBodyElements() to preserve document order
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph p) {
                    String text = p.getText();
                    if (text != null && !text.isBlank()) {
                        sb.append(text).append("\n");
                    }
                } else if (element instanceof XWPFTable table) {
                    tableCount++;
                    sb.append("\n");
                    appendMarkdownTable(sb, table);
                }
            }

            return new ParserResult(sb.toString().trim(), false,
                    Map.of("paragraphs", String.valueOf(doc.getParagraphs().size()),
                            "tables", String.valueOf(tableCount)));
        }
    }

    private void appendMarkdownTable(StringBuilder sb, XWPFTable table) {
        List<XWPFTableRow> rows = table.getRows();
        if (rows.isEmpty()) return;

        int cols = rows.get(0).getTableCells().size();
        if (cols == 0) return;

        // Header row
        sb.append("| ");
        for (XWPFTableCell cell : rows.get(0).getTableCells()) {
            sb.append(cell.getText().trim()).append(" | ");
        }
        sb.append("\n");

        // Separator
        sb.append("|");
        for (int c = 0; c < cols; c++) {
            sb.append("------|");
        }
        sb.append("\n");

        // Data rows
        for (int i = 1; i < rows.size(); i++) {
            sb.append("| ");
            for (XWPFTableCell cell : rows.get(i).getTableCells()) {
                sb.append(cell.getText().trim()).append(" | ");
            }
            sb.append("\n");
        }
    }
}
```

---

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=DocxAttachmentParserTest -q`
Expected: PASS (3 tests)

---

- [ ] **Step 5: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/attachment/DocxAttachmentParser.java
git add agentscope-examples/agents/agentscope-paw/src/test/java/io/agentscope/claw2/web/attachment/DocxAttachmentParserTest.java
git commit -m "feat(paw): add DocxAttachmentParser for DOCX files"
```

---

## Task 11: AttachmentParserConfig (Spring 配置)

**Files:**
- Create: `src/main/java/io/agentscope/claw2/web/config/AttachmentParserConfig.java`
- Create: `src/test/java/io/agentscope/claw2/web/config/AttachmentParserConfigTest.java`

---

- [ ] **Step 1: Write the failing test**

Create `src/test/java/io/agentscope/claw2/web/config/AttachmentParserConfigTest.java`:

```java
package io.agentscope.claw2.web.config;

import static org.junit.jupiter.api.Assertions.*;

import io.agentscope.claw2.web.attachment.AttachmentParserRegistry;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class AttachmentParserConfigTest {

    @Test
    void registry_hasDefaultMaxContentChars() {
        AttachmentParserConfig config = new AttachmentParserConfig();
        config.setMaxContentChars(20000);
        AttachmentParserRegistry registry = config.attachmentParserRegistry();
        assertEquals(20000, registry.getMaxContentChars());
    }

    @Test
    void registry_createsNonNull() {
        AttachmentParserConfig config = new AttachmentParserConfig();
        config.setMaxContentChars(5000);
        AttachmentParserRegistry registry = config.attachmentParserRegistry();
        assertNotNull(registry);
    }

    @Test
    void registry_supportsTextPlain() {
        AttachmentParserConfig config = new AttachmentParserConfig();
        config.setMaxContentChars(1000);
        AttachmentParserRegistry registry = config.attachmentParserRegistry();
        var result = registry.tryParse("test.txt", "text/plain",
                "hello".getBytes(StandardCharsets.UTF_8));
        assertTrue(result.isPresent());
        assertEquals("hello", result.get().text());
    }

    @Test
    void registry_returnsEmpty_forUnsupportedMime() {
        AttachmentParserConfig config = new AttachmentParserConfig();
        config.setMaxContentChars(1000);
        AttachmentParserRegistry registry = config.attachmentParserRegistry();
        var result = registry.tryParse("test.xyz", "application/unknown", new byte[0]);
        assertTrue(result.isEmpty());
    }
}
```

---

- [ ] **Step 1b: Write Spring context loading test (spec §9.2)**

Create `src/test/java/io/agentscope/claw2/web/config/AttachmentParserConfigSpringTest.java`:

```java
package io.agentscope.claw2.web.config;

import static org.junit.jupiter.api.Assertions.*;

import io.agentscope.claw2.web.attachment.AttachmentParserRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

/**
 * Verifies that the Spring context loads with the AttachmentParserRegistry bean
 * correctly wired (spec §9.2 integration test).
 */
@SpringBootTest(classes = AttachmentParserConfig.class)
@TestPropertySource(properties = "paw.attachment.max-content-chars=15000")
class AttachmentParserConfigSpringTest {

    @Autowired
    private AttachmentParserRegistry registry;

    @Test
    void contextLoads_registryBeanExists() {
        assertNotNull(registry);
    }

    @Test
    void registry_usesConfiguredMaxContentChars() {
        assertEquals(15000, registry.getMaxContentChars());
    }
}
```

---

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=AttachmentParserConfigTest -q`
Expected: FAIL — `AttachmentParserConfig` class does not exist

---

- [ ] **Step 3: Write minimal implementation**

Create `src/main/java/io/agentscope/claw2/web/config/AttachmentParserConfig.java`:

```java
package io.agentscope.claw2.web.config;

import io.agentscope.claw2.web.attachment.AttachmentParser;
import io.agentscope.claw2.web.attachment.AttachmentParserRegistry;
import io.agentscope.claw2.web.attachment.CsvAttachmentParser;
import io.agentscope.claw2.web.attachment.DocxAttachmentParser;
import io.agentscope.claw2.web.attachment.ExcelAttachmentParser;
import io.agentscope.claw2.web.attachment.HtmlAttachmentParser;
import io.agentscope.claw2.web.attachment.PdfAttachmentParser;
import io.agentscope.claw2.web.attachment.TextAttachmentParser;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AttachmentParserConfig {

    @Value("${paw.attachment.max-content-chars:20000}")
    private int maxContentChars;

    /** Visible for testing — allows setter injection without Spring context. */
    void setMaxContentChars(int maxContentChars) {
        this.maxContentChars = maxContentChars;
    }

    @Bean
    public AttachmentParserRegistry attachmentParserRegistry() {
        // Order matters: specific parsers first, text/plain last (catches text/* subtypes)
        List<AttachmentParser> parsers = List.of(
                new PdfAttachmentParser(),
                new ExcelAttachmentParser(),
                new CsvAttachmentParser(),
                new DocxAttachmentParser(),
                new HtmlAttachmentParser(),
                new TextAttachmentParser()  // text/plain last
        );
        return new AttachmentParserRegistry(parsers, maxContentChars);
    }
}
```

---

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest="AttachmentParserConfigTest,AttachmentParserConfigSpringTest" -q`
Expected: PASS (6 tests: 4 unit + 2 Spring context)

---

- [ ] **Step 5: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/config/AttachmentParserConfig.java
git add agentscope-examples/agents/agentscope-paw/src/test/java/io/agentscope/claw2/web/config/AttachmentParserConfigTest.java
git add agentscope-examples/agents/agentscope-paw/src/test/java/io/agentscope/claw2/web/config/AttachmentParserConfigSpringTest.java
git commit -m "feat(paw): add AttachmentParserConfig Spring configuration"
```

---

## Task 12: ChatController 集成

**Files:**
- Modify: `src/main/java/io/agentscope/claw2/web/api/ChatController.java`
- Create: `src/test/java/io/agentscope/claw2/web/api/ChatControllerAttachmentTest.java`

---

- [ ] **Step 1: Write the failing test**

Create `src/test/java/io/agentscope/claw2/web/api/ChatControllerAttachmentTest.java`:

```java
package io.agentscope.claw2.web.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.agentscope.claw2.runtime.ClawBootstrap;
import io.agentscope.claw2.runtime.gateway.HarnessGateway;
import io.agentscope.claw2.runtime.session.SessionAgentManager;
import io.agentscope.claw2.web.attachment.AttachmentParserRegistry;
import io.agentscope.claw2.web.attachment.TextAttachmentParser;
import io.agentscope.claw2.web.catalog.AgentCatalogService;
import io.agentscope.claw2.web.toolbus.ToolEventBus;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.DataBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.harness.agent.gateway.ChannelManager;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ChatControllerAttachmentTest {

    private ChatController controller;

    @BeforeEach
    void setUp() {
        ClawBootstrap bootstrap = mock(ClawBootstrap.class);
        HarnessGateway gateway = mock(HarnessGateway.class);
        SessionAgentManager sam = mock(SessionAgentManager.class);
        when(bootstrap.gateway()).thenReturn(gateway);
        when(gateway.sessionAgentManager()).thenReturn(sam);
        when(bootstrap.channelManager()).thenReturn(mock(ChannelManager.class));

        AgentCatalogService catalog = mock(AgentCatalogService.class);
        ToolEventBus toolEventBus = mock(ToolEventBus.class);

        AttachmentParserRegistry registry = new AttachmentParserRegistry(
                List.of(new TextAttachmentParser()), 20000);

        controller = new ChatController(bootstrap, catalog, toolEventBus, registry);
    }

    @Test
    void buildUserMessage_withParsedAttachment_injectsTextBlockAndDataBlock() throws Exception {
        Method m = ChatController.class.getDeclaredMethod(
                "buildUserMessage", String.class, List.class);
        m.setAccessible(true);

        String base64 = Base64.getEncoder().encodeToString(
                "file content".getBytes(StandardCharsets.UTF_8));
        ChatController.AttachmentPayload att =
                new ChatController.AttachmentPayload("test.txt", "text/plain", base64);

        Msg msg = (Msg) m.invoke(controller, "hello", List.of(att));

        List<ContentBlock> blocks = msg.content();
        assertNotNull(blocks);
        // TextBlock(user) + TextBlock(parsed) + DataBlock(original)
        assertEquals(3, blocks.size());

        assertTrue(blocks.get(0) instanceof TextBlock);
        assertEquals("hello", ((TextBlock) blocks.get(0)).text());

        assertTrue(blocks.get(1) instanceof TextBlock);
        String parsedText = ((TextBlock) blocks.get(1)).text();
        assertTrue(parsedText.contains("文件内容: test.txt"), "should contain file header");
        assertTrue(parsedText.contains("file content"), "should contain parsed text");

        assertTrue(blocks.get(2) instanceof DataBlock);
    }

    @Test
    void buildUserMessage_withoutAttachments_returnsTextOnly() throws Exception {
        Method m = ChatController.class.getDeclaredMethod(
                "buildUserMessage", String.class, List.class);
        m.setAccessible(true);

        Msg msg = (Msg) m.invoke(controller, "hello", null);
        assertNotNull(msg.getTextContent());
        assertEquals("hello", msg.getTextContent());
    }

    @Test
    void buildUserMessage_withUnsupportedMime_skipsParsedTextBlock() throws Exception {
        Method m = ChatController.class.getDeclaredMethod(
                "buildUserMessage", String.class, List.class);
        m.setAccessible(true);

        String base64 = Base64.getEncoder().encodeToString(new byte[]{1, 2, 3});
        ChatController.AttachmentPayload att =
                new ChatController.AttachmentPayload("file.xyz", "application/unknown", base64);

        Msg msg = (Msg) m.invoke(controller, "hello", List.of(att));

        List<ContentBlock> blocks = msg.content();
        // TextBlock(user) + DataBlock(original) — no parsed TextBlock
        assertEquals(2, blocks.size());
        assertTrue(blocks.get(0) instanceof TextBlock);
        assertTrue(blocks.get(1) instanceof DataBlock);
    }
}
```

---

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=ChatControllerAttachmentTest -q`
Expected: FAIL — constructor signature mismatch (4th param doesn't exist yet)

---

- [ ] **Step 3: 修改 ChatController — 添加 import 和字段**

在 `ChatController.java` 的 import 区域添加：

```java
import io.agentscope.claw2.web.attachment.AttachmentParserRegistry;
import io.agentscope.claw2.web.attachment.ParserResult;
import java.util.Optional;
```

在字段区域（第 86 行 `private final ChannelRouter router = ...` 之后）添加：

```java
    private final AttachmentParserRegistry parserRegistry;
```

---

- [ ] **Step 4: 修改构造函数 — 增加 parserRegistry 参数**

将构造函数（第 88-97 行）替换为：

```java
    public ChatController(
            ClawBootstrap bootstrap,
            AgentCatalogService catalogService,
            ToolEventBus toolEventBus,
            AttachmentParserRegistry parserRegistry) {
        this.gateway = bootstrap.gateway();
        this.sessionAgentManager = bootstrap.gateway().sessionAgentManager();
        this.catalogService = catalogService;
        this.toolEventBus = toolEventBus;
        this.channelManager = bootstrap.channelManager();
        this.parserRegistry = parserRegistry;
    }
```

---

- [ ] **Step 5: 修改 buildUserMessage — 去掉 static，增加解析逻辑**

将 `buildUserMessage`（第 365-377 行）替换为：

```java
    /**
     * Builds a USER {@link Msg} that carries a {@link TextBlock} for the message
     * text, an optional parsed-content {@link TextBlock} per parseable attachment,
     * and one {@link ContentBlock} per attachment (image or data).
     * Falls back to text-only when {@code attachments} is null or empty.
     */
    private Msg buildUserMessage(String text, List<AttachmentPayload> attachments) {
        if (attachments == null || attachments.isEmpty()) {
            return Msg.builder().role(MsgRole.USER).textContent(text).build();
        }
        List<ContentBlock> blocks = new ArrayList<>(attachments.size() * 2 + 1);
        blocks.add(TextBlock.builder().text(text).build());
        for (AttachmentPayload att : attachments) {
            if (att == null || att.data() == null || att.data().isEmpty()) continue;

            byte[] decoded = java.util.Base64.getDecoder().decode(att.data());

            // Try to parse content for text injection
            Optional<ParserResult> parsed = parserRegistry.tryParse(
                    att.name(), att.mediaType(), decoded);

            if (parsed.isPresent() && parsed.get().text() != null
                    && !parsed.get().text().isBlank()) {
                ParserResult result = parsed.get();
                String header = buildParseHeader(att.name(), result);
                blocks.add(TextBlock.builder().text(header + result.text()).build());
            }

            // Always keep the original DataBlock / ImageBlock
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

---

- [ ] **Step 6: Run test to verify it passes**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=ChatControllerAttachmentTest -q`
Expected: PASS (3 tests)

---

- [ ] **Step 7: 确认全量测试通过**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -q`
Expected: ALL TESTS PASS

---

- [ ] **Step 8: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/api/ChatController.java
git add agentscope-examples/agents/agentscope-paw/src/test/java/io/agentscope/claw2/web/api/ChatControllerAttachmentTest.java
git commit -m "feat(paw): integrate attachment parsing into ChatController.buildUserMessage"
```

---

## Task 13: application.yml 配置

**Files:**
- Modify: `src/main/resources/application.yml`

---

- [ ] **Step 1: 在 application.yml 中添加附件解析配置**

在文件末尾 `logging:` 部分之前添加：

```yaml
# ---- Attachment parsing ----
paw:
  attachment:
    max-content-chars: 20000
```

---

- [ ] **Step 2: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/resources/application.yml
git commit -m "feat(paw): add paw.attachment.max-content-chars config"
```

---

## Task 14: 全量编译 + 手动验证

**Files:** 无新文件

---

- [ ] **Step 1: 全量编译**

Run: `mvn compile -pl agentscope-examples/agents/agentscope-paw -q`
Expected: BUILD SUCCESS

---

- [ ] **Step 2: 全量测试**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -q`
Expected: ALL TESTS PASS

---

- [ ] **Step 3: 手动验证 — 启动应用**

Run: `mvn spring-boot:run -pl agentscope-examples/agents/agentscope-paw`
Expected: 应用在 `http://localhost:8081` 启动

---

- [ ] **Step 4: 手动验证 — 上传各类文件**

在浏览器中打开 `http://localhost:8081`，依次上传以下文件并检查 Agent 回复：

1. **PDF 文件** — Agent 回复应引用 PDF 中的文字内容
2. **Excel 文件** (.xlsx) — Agent 回复应能看到表格数据
3. **CSV 文件** — Agent 回复应能看到表格数据
4. **DOCX 文件** — Agent 回复应能看到文档文字
5. **HTML 文件** — Agent 回复应能看到网页正文
6. **TXT 文件** — Agent 回复应能看到文本内容
7. **损坏文件** (改后缀的随机文件) — 不应阻断聊天，控制台有 warn 日志
8. **图片文件** — 仍按 ImageBlock 正常工作（不受影响）

---

- [ ] **Step 5: 验证截断 — 上传超大文件**

上传一个内容超过 20,000 字符的文件，确认：
- 聊天界面显示"内容已截断"提示
- Agent 回复基于截断后的内容

---

- [ ] **Step 6: 最终 Commit（如有修复）**

```bash
git add -A
git commit -m "feat(paw): attachment content parsing — verified and complete"
```

---

## 总结

| Task | 文件数 | 预计行数 | 核心交付 |
|------|--------|----------|----------|
| 1. Maven 依赖 | 1 | ~15 | PDFBox + POI + jsoup |
| 2. ParserResult | 2 | ~40 | record + 测试 |
| 3. AttachmentParser | 1 | ~25 | 接口 |
| 4. Registry | 2 | ~120 | 路由 + 截断 + 降级 |
| 5. TextParser | 2 | ~50 | text/plain |
| 6. CsvParser | 2 | ~120 | text/csv → Markdown |
| 7. HtmlParser | 2 | ~80 | text/html → jsoup |
| 8. PdfParser | 2 | ~70 | PDFBox 3.x |
| 9. ExcelParser | 2 | ~130 | POI Markdown 表格 |
| 10. DocxParser | 2 | ~110 | POI 段落 + 表格 |
| 11. Config | 2 | ~70 | Spring @Bean |
| 12. Controller 集成 | 2 | ~100 | buildUserMessage 改造 |
| 13. application.yml | 1 | ~5 | 配置项 |
| 14. 验证 | 0 | 0 | 手动 E2E |
| **总计** | **~23 文件** | **~935 行** | |
