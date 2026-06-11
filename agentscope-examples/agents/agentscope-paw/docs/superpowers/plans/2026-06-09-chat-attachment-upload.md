# Chat Attachment Upload (ImageBlock + DataBlock + Ctrl+V Paste) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让 ChatPanel 聊天界面支持发送图片（→ `ImageBlock`）和通用文件（→ `DataBlock`），通过 Ctrl+V 粘贴、文件选择按钮两种方式上传附件，与文本消息一起发给 Agent。

**Architecture:** 采用 JSON 内联 Base64 方案（方案 C1）：前端用 FileReader 将文件读为 base64 字符串，随现有 `POST /chat/stream` JSON 请求体一起发送；后端解码 base64 构建 `Base64Source`，根据 MIME type 选择 `ImageBlock`（image/*）或 `DataBlock`（其他），与 `TextBlock` 一起装入 `Msg.content` 传给 `HarnessGateway.run()`。

**Tech Stack:** Java 17 + Spring WebFlux + Jackson（后端）；React 18 + TypeScript（前端）；agentscope-core `ContentBlock`/`ImageBlock`/`DataBlock`/`Base64Source` 消息模型。

**Constraints:**
- 单文件 ≤ 10 MB（前端拦截）
- 每次发送附件数 ≤ 5 个（前端拦截）
- WebFlux 请求体上限需从默认 256 KB 提升到 50 MB

---

## File Structure

| 文件 | 动作 | 职责 |
|------|------|------|
| `src/main/java/io/agentscope/claw2/web/api/ChatController.java` | 修改 | 扩展 `ChatRequest` record；修改 `executeChat` 构建多 ContentBlock 消息；新增 `toContentBlock` 辅助方法 |
| `src/main/resources/application.yml` | 修改 | 添加 `spring.codec.max-in-memory-size: 50MB` |
| `frontend/src/api/chat.ts` | 修改 | 新增 `AttachmentPayload` interface；`ChatRequest` 增加 `attachments?` 字段 |
| `frontend/src/components/ChatPanel.tsx` | 修改 | 新增粘贴处理器、文件选择按钮、附件预览 chips、Message interface 扩展、发送携带 attachments |

---

## Task 1: 后端 — 扩展 ChatRequest 支持附件

**Files:**
- Modify: `src/main/java/io/agentscope/claw2/web/api/ChatController.java:93-94`

**依赖的 core 类（已存在，不需要修改）：**
- `io.agentscope.core.message.ContentBlock`（sealed 父类）
- `io.agentscope.core.message.TextBlock`
- `io.agentscope.core.message.ImageBlock`（`ImageBlock.builder().source(Base64Source).build()`）
- `io.agentscope.core.message.DataBlock`（`DataBlock.builder().source(Base64Source).name(fileName).build()`）
- `io.agentscope.core.message.Base64Source`（`new Base64Source(mediaType, data)`）

---

- [ ] **Step 1: 在 ChatController.java 顶部添加必要的 import**

在文件顶部 `import` 块（第 17-54 行之间）追加：

```java
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.DataBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.TextBlock;
import java.util.ArrayList;
```

> 注意：`java.util.List` 和 `java.util.Map` 已在现有 import 中，无需重复添加。

---

- [ ] **Step 2: 新增 AttachmentPayload record**

在第 94 行 `ChatRequest` record 定义**之前**插入：

```java
/**
 * A single attachment sent inline as base64. The backend converts each entry
 * into an {@link ImageBlock} (when {@code mediaType} starts with "image/") or
 * a {@link DataBlock} (for all other types).
 *
 * @param name      human-readable file name (e.g. "screenshot.png")
 * @param mediaType MIME type (e.g. "image/png", "text/plain")
 * @param data      base64-encoded file content (no data-URI prefix)
 */
public record AttachmentPayload(String name, String mediaType, String data) {}
```

---

- [ ] **Step 3: 扩展 ChatRequest record 增加 attachments 字段**

将第 94 行的：

```java
public record ChatRequest(String message, String sessionKey) {}
```

替换为：

```java
/**
 * Request body for both chat endpoints.
 *
 * @param message     the text message
 * @param sessionKey  optional session key for routing (reserved for future use)
 * @param attachments optional list of inline base64 attachments; may be null or empty
 */
public record ChatRequest(
        String message, String sessionKey, List<AttachmentPayload> attachments) {}
```

> Jackson 会自动处理向后兼容：旧客户端不传 `attachments` 字段时，反序列化为 `null`，不影响现有调用。

---

- [ ] **Step 4: 新增 toContentBlock 辅助方法**

在 `messageOf` 方法（原第 333 行）之后，新增：

```java
/**
 * Converts an {@link AttachmentPayload} into the appropriate {@link ContentBlock}.
 * Image MIME types (image/*) become {@link ImageBlock}; everything else becomes
 * {@link DataBlock} with the original file name preserved.
 */
private static ContentBlock toContentBlock(AttachmentPayload att) {
    Base64Source source = new Base64Source(att.mediaType(), att.data());
    if (att.mediaType() != null && att.mediaType().startsWith("image/")) {
        return ImageBlock.builder().source(source).build();
    }
    return DataBlock.builder().source(source).name(att.name()).build();
}
```

---

- [ ] **Step 5: 新增 buildUserMessage 方法，替换 messageOf 使用**

将 `messageOf` 方法（原第 333-335 行）：

```java
private static Msg messageOf(String text) {
    return Msg.builder().role(MsgRole.USER).textContent(text).build();
}
```

替换为：

```java
/**
 * Builds a USER {@link Msg} that carries a {@link TextBlock} for the message
 * text plus one {@link ContentBlock} per attachment (image or data).
 * Falls back to text-only when {@code attachments} is null or empty.
 */
private static Msg buildUserMessage(String text, List<AttachmentPayload> attachments) {
    if (attachments == null || attachments.isEmpty()) {
        return Msg.builder().role(MsgRole.USER).textContent(text).build();
    }
    List<ContentBlock> blocks = new ArrayList<>(attachments.size() + 1);
    blocks.add(TextBlock.builder().text(text).build());
    for (AttachmentPayload att : attachments) {
        if (att != null && att.data() != null && !att.data().isEmpty()) {
            blocks.add(toContentBlock(att));
        }
    }
    return Msg.builder().role(MsgRole.USER).content(blocks).build();
}
```

---

- [ ] **Step 6: 更新 executeChat 方法签名和调用**

将 `executeChat`（原第 328-331 行）：

```java
private Mono<Msg> executeChat(String agentId, String message) {
    RouteResult route = resolveRoute(agentId, message);
    return gateway.run(route.context(), List.of(messageOf(message)), route.outboundAddress());
}
```

替换为：

```java
private Mono<Msg> executeChat(String agentId, String message, List<AttachmentPayload> attachments) {
    RouteResult route = resolveRoute(agentId, message);
    Msg userMsg = buildUserMessage(message, attachments);
    return gateway.run(route.context(), List.of(userMsg), route.outboundAddress());
}
```

---

- [ ] **Step 7: 更新 stream() 方法中的 executeChat 调用（第 130 行）**

将第 130 行：

```java
                executeChat(agentId, req.message())
```

替换为：

```java
                executeChat(agentId, req.message(), req.attachments())
```

---

- [ ] **Step 8: 更新 send() 方法中的 executeChat 调用（第 194 行）**

将第 194 行：

```java
        return executeChat(agentId, req.message())
```

替换为：

```java
        return executeChat(agentId, req.message(), req.attachments())
```

---

- [ ] **Step 9: 验证编译**

Run: `mvn compile -pl agentscope-examples/agents/agentscope-paw -am -q`
Expected: BUILD SUCCESS（无编译错误）

---

- [ ] **Step 10: Commit 后端改动**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/api/ChatController.java
git commit -m "feat(paw): extend ChatRequest with inline base64 attachments

- Add AttachmentPayload record (name, mediaType, base64 data)
- Extend ChatRequest with optional attachments list (backward-compatible)
- Build multi-ContentBlock USER messages: TextBlock + ImageBlock (image/*) or DataBlock (other)
- Update executeChat/stream/send to propagate attachments to gateway"
```

---

## Task 2: 后端 — 提升 WebFlux 请求体上限

**Files:**
- Modify: `src/main/resources/application.yml:4-11`

**背景：** Spring WebFlux 默认 `max-in-memory-size` 为 256 KB。一张普通截图 base64 后约 300 KB–1 MB，超过此限制会导致 `DataBufferLimitException`。需要提升到 50 MB 以支持 10 MB 以内文件。

---

- [ ] **Step 1: 在 application.yml 的 spring 块中添加 codec 配置**

将 `application.yml` 第 4-11 行：

```yaml
spring:
  application:
    name: agentscope-claw
  webflux:
    static-path-pattern: /**
  resources:
    static-locations:
      - classpath:/static/
```

替换为：

```yaml
spring:
  application:
    name: agentscope-claw
  webflux:
    static-path-pattern: /**
  codec:
    max-in-memory-size: 50MB
  resources:
    static-locations:
      - classpath:/static/
```

---

- [ ] **Step 2: 验证配置无语法错误**

Run: `mvn compile -pl agentscope-examples/agents/agentscope-paw -am -q`
Expected: BUILD SUCCESS

---

- [ ] **Step 3: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/resources/application.yml
git commit -m "feat(paw): raise WebFlux max-in-memory-size to 50MB for attachment support"
```

---

## Task 3: 前端 — 扩展 chat.ts 类型定义

**Files:**
- Modify: `frontend/src/api/chat.ts:1-14`

---

- [ ] **Step 1: 在 chat.ts 顶部新增 AttachmentPayload interface**

在第 1 行 `export interface ChatRequest` **之前**插入：

```typescript
/** Inline base64 attachment matching the backend AttachmentPayload record. */
export interface AttachmentPayload {
  /** Human-readable file name, e.g. "screenshot.png" */
  name: string;
  /** MIME type, e.g. "image/png", "text/plain" */
  mediaType: string;
  /** Base64-encoded file content (no data: URI prefix) */
  data: string;
}
```

---

- [ ] **Step 2: 扩展 ChatRequest interface 增加 attachments 字段**

将：

```typescript
export interface ChatRequest {
  message: string;
  sessionKey?: string;
}
```

替换为：

```typescript
export interface ChatRequest {
  message: string;
  sessionKey?: string;
  /** Optional inline base64 attachments (images or files) */
  attachments?: AttachmentPayload[];
}
```

---

- [ ] **Step 3: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/frontend/src/api/chat.ts
git commit -m "feat(paw-ui): add AttachmentPayload type and extend ChatRequest with attachments"
```

---

## Task 4: 前端 — ChatPanel 粘贴上传 + 文件选择 + 附件预览

**Files:**
- Modify: `frontend/src/components/ChatPanel.tsx`

**本 Task 改动量最大（约 110 行新增），分步进行，每步均可独立验证。**

---

- [ ] **Step 1: 更新 import，引入 AttachmentPayload**

将第 3 行：

```typescript
import { currentSession, stream } from '../api/chat';
```

替换为：

```typescript
import { AttachmentPayload, currentSession, stream } from '../api/chat';
```

---

- [ ] **Step 2: 扩展 Message interface 支持显示附件**

将第 16-22 行的 `Message` interface：

```typescript
interface Message {
  id: string;
  role: Role;
  text: string;
  tools: ToolEntry[];
  pending?: boolean;
}
```

替换为：

```typescript
interface Message {
  id: string;
  role: Role;
  text: string;
  tools: ToolEntry[];
  pending?: boolean;
  /** Attachments sent with this message (for display in user bubble) */
  attachments?: AttachmentPayload[];
}
```

---

- [ ] **Step 3: 添加附件相关样式常量**

在 `S` 对象（第 24 行开始）末尾，`sendDisabled` 行（第 77 行）之后，添加：

```typescript
  attachmentBar: {
    display: 'flex', flexWrap: 'wrap', gap: 8,
    padding: '0 28px 10px', background: '#ffffff',
  },
  attachmentChip: {
    display: 'flex', alignItems: 'center', gap: 6,
    background: '#f1f5f9', border: '1px solid #e2e8f0',
    borderRadius: 8, padding: '4px 8px', fontSize: '0.82rem', color: '#475569',
    position: 'relative' as const,
  },
  attachmentRemove: {
    background: 'transparent', border: 'none', color: '#94a3b8',
    cursor: 'pointer', fontSize: '1rem', lineHeight: 1, padding: '0 2px',
  },
  thumb: {
    width: 36, height: 36, objectFit: 'cover' as const,
    borderRadius: 4, border: '1px solid #e2e8f0',
  },
  attachBtn: {
    background: '#ffffff', border: '1px solid #cbd5e1', color: '#64748b',
    borderRadius: 10, cursor: 'pointer', padding: '0 12px',
    fontSize: '1.1rem', display: 'flex', alignItems: 'center',
  },
  bubbleAttBar: {
    display: 'flex', flexWrap: 'wrap', gap: 6, marginBottom: 8,
  },
  bubbleAttChip: {
    display: 'flex', alignItems: 'center', gap: 4,
    background: 'rgba(255,255,255,0.18)', borderRadius: 6, padding: '3px 8px',
    fontSize: '0.8rem',
  },
```

---

- [ ] **Step 4: 添加 fileToAttachment 辅助函数**

在 `nextId` 函数（第 81 行）之后，`STORAGE_PREFIX` 常量（第 83 行）之前，添加：

```typescript
/** Max single-file size: 10 MB */
const MAX_FILE_SIZE = 10 * 1024 * 1024;
/** Max attachments per message */
const MAX_ATTACHMENTS = 5;

/**
 * Reads a File as a base64 AttachmentPayload.
 * Rejects with a user-friendly error when the file exceeds MAX_FILE_SIZE.
 */
function fileToAttachment(file: File): Promise<AttachmentPayload> {
  if (file.size > MAX_FILE_SIZE) {
    return Promise.reject(
      new Error(`"${file.name}" exceeds 10 MB limit (${(file.size / 1024 / 1024).toFixed(1)} MB)`)
    );
  }
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => {
      const result = reader.result as string;
      const commaIdx = result.indexOf(',');
      resolve({
        name: file.name || 'pasted-image.png',
        mediaType: file.type || 'application/octet-stream',
        data: result.slice(commaIdx + 1),
      });
    };
    reader.onerror = () => reject(reader.error ?? new Error('FileReader failed'));
    reader.readAsDataURL(file);
  });
}
```

---

- [ ] **Step 5: 在 ChatPanel 组件中添加 attachments state**

在第 119 行 `const [sessionKey, setSessionKey] = useState<string | null>(null);` 之后，添加：

```typescript
  const [attachments, setAttachments] = useState<AttachmentPayload[]>([]);
```

---

- [ ] **Step 6: 添加附件操作回调函数**

在 `persistSession` 回调（第 123-129 行）之后，添加：

```typescript
  const addAttachments = useCallback((newAtts: AttachmentPayload[]) => {
    setAttachments(prev => {
      const remaining = MAX_ATTACHMENTS - prev.length;
      if (remaining <= 0) return prev;
      return [...prev, ...newAtts.slice(0, remaining)];
    });
  }, []);

  const removeAttachment = useCallback((index: number) => {
    setAttachments(prev => prev.filter((_, i) => i !== index));
  }, []);
```

---

- [ ] **Step 7: 添加粘贴处理器 handlePaste**

在 `handleKeyDown` 函数（第 255-259 行）之后，添加：

```typescript
  /**
   * Intercepts paste events on the textarea. When the clipboard contains files
   * (e.g. a screenshot copied to clipboard), reads them as attachments instead
   * of pasting binary data into the text field. Plain text paste is unaffected.
   */
  function handlePaste(e: React.ClipboardEvent<HTMLTextAreaElement>) {
    const items = e.clipboardData?.items;
    if (!items) return;
    const fileItems: DataTransferItem[] = [];
    for (const item of Array.from(items)) {
      if (item.kind === 'file') fileItems.push(item);
    }
    if (fileItems.length === 0) return; // plain text paste — let default happen
    e.preventDefault();
    const files = fileItems.map(item => item.getAsFile()).filter((f): f is File => f != null);
    Promise.all(files.map(fileToAttachment))
      .then(atts => addAttachments(atts))
      .catch(err => {
        const msg: Message = {
          id: nextId(), role: 'system',
          text: `⚠️ ${err instanceof Error ? err.message : 'Failed to read file'}`,
          tools: [],
        };
        setMessages(prev => [...prev, msg]);
      });
  }
```

---

- [ ] **Step 8: 添加文件选择按钮处理器**

在 `handlePaste` 之后，添加：

```typescript
  function handleAttachClick() {
    const input = document.createElement('input');
    input.type = 'file';
    input.multiple = true;
    input.style.display = 'none';
    input.onchange = () => {
      const files = Array.from(input.files ?? []);
      Promise.all(files.map(fileToAttachment))
        .then(atts => addAttachments(atts))
        .catch(err => {
          const msg: Message = {
            id: nextId(), role: 'system',
            text: `⚠️ ${err instanceof Error ? err.message : 'Failed to read file'}`,
            tools: [],
          };
          setMessages(prev => [...prev, msg]);
        })
        .finally(() => input.remove());
    };
    document.body.appendChild(input);
    input.click();
  }
```

---

- [ ] **Step 9: 修改 handleSend — 发送时携带附件**

找到 `handleSend` 函数内，第 199 行附近的 `for await` 调用：

```typescript
      for await (const evt of stream(agentId, { message: text, sessionKey: sessionKey ?? undefined })) {
```

替换为：

```typescript
      const sentAttachments = attachments.length > 0 ? attachments : undefined;
      setAttachments([]); // clear immediately after capturing
      for await (const evt of stream(agentId, {
        message: text,
        sessionKey: sessionKey ?? undefined,
        attachments: sentAttachments,
      })) {
```

同时，将 `userMsg` 构建（第 194 行）：

```typescript
    const userMsg: Message = { id: nextId(), role: 'user', text, tools: [] };
```

替换为：

```typescript
    const userMsg: Message = {
      id: nextId(), role: 'user', text, tools: [],
      attachments: attachments.length > 0 ? [...attachments] : undefined,
    };
```

---

- [ ] **Step 10: 更新 canSend 逻辑 — 允许只有附件时也能发送**

将第 187 行：

```typescript
  const canSend = useMemo(() => !busy && !restoring && input.trim().length > 0, [busy, restoring, input]);
```

替换为：

```typescript
  const canSend = useMemo(
    () => !busy && !restoring && (input.trim().length > 0 || attachments.length > 0),
    [busy, restoring, input, attachments],
  );
```

---

- [ ] **Step 11: 替换整个 composer 区块**

找到原第 345-363 行的 composer `<div>`：

```tsx
      <div style={S.composer}>
        <textarea
          ref={inputRef}
          style={S.textarea}
          value={input}
          onChange={e => setInput(e.target.value)}
          onKeyDown={handleKeyDown}
          placeholder={restoring ? 'Loading…' : `Message ${agentId}…`}
          rows={1}
          autoFocus
          disabled={restoring}
        />
        <button
          style={{ ...S.send, ...(canSend ? {} : S.sendDisabled) }}
          onClick={handleSend}
          disabled={!canSend}
        >
          {busy ? '…' : 'Send'}
        </button>
      </div>
```

整体替换为：

```tsx
      <div style={S.composer}>
        {attachments.length > 0 && (
          <div style={S.attachmentBar}>
            {attachments.map((att, i) => (
              <div key={i} style={S.attachmentChip}>
                {att.mediaType.startsWith('image/') ? (
                  <img
                    src={`data:${att.mediaType};base64,${att.data}`}
                    alt={att.name}
                    style={S.thumb}
                  />
                ) : (
                  <span>📎</span>
                )}
                <span title={att.name}>
                  {att.name.length > 20 ? att.name.slice(0, 18) + '…' : att.name}
                </span>
                <button
                  type="button"
                  style={S.attachmentRemove}
                  onClick={() => removeAttachment(i)}
                  title="Remove"
                >
                  ×
                </button>
              </div>
            ))}
          </div>
        )}
        <button
          type="button"
          style={S.attachBtn}
          onClick={handleAttachClick}
          disabled={busy || restoring || attachments.length >= MAX_ATTACHMENTS}
          title="Attach file"
        >
          📎
        </button>
        <textarea
          ref={inputRef}
          style={S.textarea}
          value={input}
          onChange={e => setInput(e.target.value)}
          onKeyDown={handleKeyDown}
          onPaste={handlePaste}
          placeholder={restoring ? 'Loading…' : `Message ${agentId}… (paste image with Ctrl+V)`}
          rows={1}
          autoFocus
          disabled={restoring}
        />
        <button
          style={{ ...S.send, ...(canSend ? {} : S.sendDisabled) }}
          onClick={handleSend}
          disabled={!canSend}
        >
          {busy ? '…' : 'Send'}
        </button>
      </div>
```

---

- [ ] **Step 12: 在用户消息气泡中显示附件**

找到 `messages.map` 渲染块（约第 324 行），将气泡内容：

```tsx
            {m.tools.length > 0 && (
              <div style={{ marginBottom: m.text ? 10 : 0 }}>
                {m.tools.map(t => (
                  <ToolCallBlock
                    key={t.id}
                    toolName={t.name}
                    toolCallId={t.id}
                    result={t.result}
                  />
                ))}
              </div>
            )}
            {m.text || (m.pending ? <span style={{ color: '#94a3b8' }}>…</span> : null)}
```

替换为：

```tsx
            {m.tools.length > 0 && (
              <div style={{ marginBottom: m.text ? 10 : 0 }}>
                {m.tools.map(t => (
                  <ToolCallBlock
                    key={t.id}
                    toolName={t.name}
                    toolCallId={t.id}
                    result={t.result}
                  />
                ))}
              </div>
            )}
            {m.attachments && m.attachments.length > 0 && (
              <div style={S.bubbleAttBar}>
                {m.attachments.map((att, i) => (
                  <span key={i} style={S.bubbleAttChip}>
                    {att.mediaType.startsWith('image/') ? (
                      <img
                        src={`data:${att.mediaType};base64,${att.data}`}
                        alt={att.name}
                        style={{ ...S.thumb, width: 28, height: 28 }}
                      />
                    ) : (
                      <span>📎</span>
                    )}
                    {att.name}
                  </span>
                ))}
              </div>
            )}
            {m.text || (m.pending ? <span style={{ color: '#94a3b8' }}>…</span> : null)}
```

---

- [ ] **Step 13: 验证 TypeScript 编译**

Run: `cd agentscope-examples/agents/agentscope-paw/frontend && npx tsc --noEmit`
Expected: 无错误输出

---

- [ ] **Step 14: Commit 前端改动**

```bash
git add agentscope-examples/agents/agentscope-paw/frontend/src/
git commit -m "feat(paw-ui): add Ctrl+V paste upload and file attachment support

- Ctrl+V on textarea intercepts image/file from clipboard, reads as base64
- Paperclip button opens file picker (multi-select, ≤ 5 files, ≤ 10 MB each)
- Attachment preview chips shown above textarea with remove button
- Attachments sent inline with ChatRequest as base64 AttachmentPayload[]
- User message bubbles display attached images/files
- canSend now true when attachments present even with empty text input"
```

---

## Task 5: 端到端验证

**Files:** 无需改动，纯验证。

---

- [ ] **Step 1: 启动 paw 应用**

Run: `mvn spring-boot:run -pl agentscope-examples/agents/agentscope-paw`
Expected: 应用启动于 `http://localhost:8081`，控制台无报错

---

- [ ] **Step 2: 验证纯文本聊天（回归测试）**

打开 `http://localhost:8081`，选择一个 Agent，发送纯文本消息（不带附件）。
Expected: 行为与改造前完全一致，Agent 正常回复。

---

- [ ] **Step 3: 验证 Ctrl+V 粘贴图片上传**

1. 在任意应用中截图（Ctrl+PrintScreen 或系统截图工具）
2. 聚焦到 paw ChatPanel textarea
3. 按 Ctrl+V

Expected:
- textarea 不粘贴乱码文字
- 截图缩略图出现在 textarea 上方的附件预览条
- 显示文件名 `pasted-image.png`

---

- [ ] **Step 4: 验证发送带附件消息**

1. 粘贴一张图片后，在 textarea 输入 "这张图片里有什么？"
2. 点击 Send 或按 Enter

Expected:
- 附件预览条消失
- 用户气泡显示文字 + 图片缩略图
- Agent 收到包含 ImageBlock 的消息（如 Agent 使用视觉模型，能识别图片内容）

---

- [ ] **Step 5: 验证文件选择按钮**

1. 点击 📎 按钮
2. 选择一个文本文件（如 README.md）

Expected: 文件名出现在附件预览条，带 📎 图标

---

- [ ] **Step 6: 验证限制保护**

1. 尝试粘贴/选择超过 10 MB 的文件
   Expected: 线程中出现 ⚠️ 系统提示 `"xxx" exceeds 10 MB limit (xx.x MB)`
2. 尝试添加第 6 个附件（已有 5 个时）
   Expected: 📎 按钮变为 disabled 状态

---

- [ ] **Step 7: 验证删除附件**

在附件预览条中点击某个附件的 × 按钮。
Expected: 该附件从预览条消失，其他附件保留。

---

## 完整改动文件清单

| 文件 | 改动类型 | 估算行数 |
|------|----------|----------|
| `ChatController.java` | 修改 | +55 行 |
| `application.yml` | 修改 | +2 行 |
| `frontend/src/api/chat.ts` | 修改 | +10 行 |
| `frontend/src/components/ChatPanel.tsx` | 修改 | +110 行 |

**总计：约 177 行新增/修改代码**
