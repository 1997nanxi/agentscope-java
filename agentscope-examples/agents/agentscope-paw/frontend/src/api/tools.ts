export interface ActiveTool {
  name: string;
  description?: string;
  source: 'built-in' | 'mcp' | string;
  group?: string;
}

export interface ActiveToolsResponse {
  tools: ActiveTool[];
  warnings?: string[];
}

export interface BuiltinToolInfo {
  id: string;
  description?: string;
  group?: string;
}

export interface McpServerConfig {
  transport: 'stdio' | 'sse' | 'http' | 'streamable-http' | string;
  url?: string;
  command?: string;
  args?: string[];
  env?: Record<string, string>;
  headers?: Record<string, string>;
  queryParams?: Record<string, string>;
  enableTools?: string[];
  readOnlyTools?: string[];
  timeout?: string; // ISO-8601 duration, e.g. "PT30S"
}

export interface ToolsConfig {
  allow?: string[];
  deny?: string[];
  mcpServers?: Record<string, McpServerConfig>;
}

export interface McpCatalogEntry {
  id: string;
  name: string;
  description?: string;
  transport: string;
  url?: string;
  command?: string;
  args?: string[];
  env?: Record<string, string>;
  headers?: Record<string, string>;
  queryParams?: Record<string, string>;
  requiredEnv?: string[];
  docsUrl?: string;
}

const JSON_HEADERS = { 'Content-Type': 'application/json' } as const;

function base(agentId: string): string {
  return `/api/agents/${encodeURIComponent(agentId)}/tools`;
}

async function readError(res: Response, fallback: string): Promise<Error> {
  try {
    const body = await res.json();
    if (body && typeof body === 'object' && 'message' in body && typeof body.message === 'string') {
      return new Error(body.message);
    }
  } catch {
    // ignore
  }
  return new Error(`${fallback} (${res.status})`);
}

export async function fetchActive(agentId: string): Promise<ActiveToolsResponse> {
  const res = await fetch(`${base(agentId)}/active`);
  if (!res.ok) throw await readError(res, 'Failed to load active tools');
  return res.json();
}

export async function fetchConfig(agentId: string): Promise<ToolsConfig> {
  const res = await fetch(`${base(agentId)}/config`);
  if (!res.ok) throw await readError(res, 'Failed to load tools config');
  return res.json();
}

export async function saveConfig(agentId: string, cfg: ToolsConfig): Promise<ToolsConfig> {
  const res = await fetch(`${base(agentId)}/config`, {
    method: 'PUT',
    headers: JSON_HEADERS,
    body: JSON.stringify(cfg),
  });
  if (!res.ok) throw await readError(res, 'Failed to save tools config');
  return res.json();
}

export async function fetchBuiltinCatalog(agentId: string): Promise<BuiltinToolInfo[]> {
  const res = await fetch(`${base(agentId)}/catalog/builtins`);
  if (!res.ok) throw await readError(res, 'Failed to load built-in catalog');
  return res.json();
}

// ============================================================
//  MCP 服务器运行时管理 API（Phase 1 新增）
// ============================================================

/** MCP 服务器运行时连接状态 */
export type McpServerStatus =
  | 'CONFIGURED'
  | 'CONNECTING'
  | 'CONNECTED'
  | 'DISCONNECTED'
  | 'ERROR';

/** MCP 服务器运行时状态信息（对应后端 McpServerInfo record） */
export interface McpServerInfo {
  name: string;
  status: McpServerStatus;
  transport?: string;
  url?: string;
  toolCount: number;
  error?: string;
  readOnlyTools?: string[];
}

/** MCP 连接测试结果（对应后端 TestConnectionResult record） */
export interface McpTestResult {
  success: boolean;
  toolCount: number;
  toolNames: string[];
  error?: string;
}

/** MCP 管理 API 基础路径 */
function mcpBase(agentId: string): string {
  return `/api/agents/${encodeURIComponent(agentId)}/mcp`;
}

/** 列出所有 MCP 服务器及其运行时状态 */
export async function fetchMcpServers(agentId: string): Promise<McpServerInfo[]> {
  const res = await fetch(`${mcpBase(agentId)}/servers`);
  if (!res.ok) throw await readError(res, 'Failed to load MCP servers');
  return res.json();
}

/** 运行时添加 MCP 服务器（热注册，无需重启 Agent） */
export async function addMcpServer(
  agentId: string,
  name: string,
  config: McpServerConfig,
): Promise<McpServerInfo> {
  const res = await fetch(`${mcpBase(agentId)}/servers/${encodeURIComponent(name)}`, {
    method: 'POST',
    headers: JSON_HEADERS,
    body: JSON.stringify(config),
  });
  if (!res.ok) throw await readError(res, 'Failed to add MCP server');
  return res.json();
}

/** 运行时移除 MCP 服务器（热注销） */
export async function removeMcpServer(agentId: string, name: string): Promise<void> {
  const res = await fetch(`${mcpBase(agentId)}/servers/${encodeURIComponent(name)}`, {
    method: 'DELETE',
  });
  if (!res.ok) throw await readError(res, 'Failed to remove MCP server');
}

/** 重连指定的 MCP 服务器 */
export async function reconnectMcpServer(
  agentId: string,
  name: string,
): Promise<McpServerInfo> {
  const res = await fetch(
    `${mcpBase(agentId)}/servers/${encodeURIComponent(name)}/reconnect`,
    { method: 'POST' },
  );
  if (!res.ok) throw await readError(res, 'Failed to reconnect MCP server');
  return res.json();
}

/** 测试 MCP 服务器连接（不持久化，用于添加前验证） */
export async function testMcpConnection(
  agentId: string,
  config: McpServerConfig,
): Promise<McpTestResult> {
  const res = await fetch(`${mcpBase(agentId)}/servers/test`, {
    method: 'POST',
    headers: JSON_HEADERS,
    body: JSON.stringify(config),
  });
  if (!res.ok) throw await readError(res, 'Failed to test MCP connection');
  return res.json();
}

export async function fetchMcpCatalog(agentId: string): Promise<McpCatalogEntry[]> {
  const res = await fetch(`${base(agentId)}/catalog/mcp-servers`);
  if (!res.ok) throw await readError(res, 'Failed to load MCP catalog');
  return res.json();
}
