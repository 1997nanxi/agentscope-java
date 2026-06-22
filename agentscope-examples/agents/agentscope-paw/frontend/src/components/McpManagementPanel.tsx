/**
 * MCP 服务器运行时管理面板。
 *
 * 展示所有已配置的 MCP 服务器及其运行时状态（连接/断开/错误），
 * 支持添加、移除、重连、连接测试等操作。
 *
 * 调用后端 /api/agents/{agentId}/mcp/* 系列 REST 端点。
 */
import React, { useCallback, useEffect, useState } from 'react';
import {
  McpServerConfig,
  McpServerInfo,
  McpTestResult,
  fetchMcpServers,
  addMcpServer,
  removeMcpServer,
  reconnectMcpServer,
  testMcpConnection,
} from '../api/tools';

interface Props {
  agentId: string;
  /** 外部触发刷新（如从其他面板保存后刷新） */
  refreshKey?: number;
  /** 操作成功后通知父组件刷新（如 Active Tools 面板） */
  onRefresh?: () => void;
}

// ============================================================
//  样式常量（与 ToolsActivePanel / ToolsCatalogPanel 保持一致）
// ============================================================

const S: Record<string, React.CSSProperties> = {
  root: {
    padding: '20px 24px',
    display: 'flex',
    flexDirection: 'column',
    gap: 16,
    height: '100%',
    minHeight: 0,
  },
  headerRow: {
    display: 'flex',
    alignItems: 'center',
    gap: 12,
  },
  title: {
    fontSize: '1.05rem',
    fontWeight: 600,
    color: '#0f172a',
  },
  sub: {
    fontSize: '0.82rem',
    color: '#64748b',
  },
  primaryBtn: {
    padding: '8px 16px',
    background: 'linear-gradient(135deg,#6366f1 0%,#8b5cf6 100%)',
    color: '#ffffff',
    border: 'none',
    borderRadius: 8,
    cursor: 'pointer',
    fontSize: '0.86rem',
    fontWeight: 600,
    boxShadow: '0 1px 3px rgba(99,102,241,0.3)',
  },
  refreshBtn: {
    background: '#f8fafc',
    border: '1px solid #e2e8f0',
    color: '#475569',
    borderRadius: 7,
    padding: '6px 12px',
    cursor: 'pointer',
    fontSize: '0.78rem',
    fontWeight: 500,
  },
  list: {
    display: 'flex',
    flexDirection: 'column',
    gap: 8,
    overflow: 'auto',
    flex: 1,
    minHeight: 0,
  },
  card: {
    border: '1px solid #e2e8f0',
    borderRadius: 10,
    padding: '12px 14px',
    background: '#ffffff',
    display: 'flex',
    alignItems: 'flex-start',
    gap: 12,
  },
  cardName: {
    fontWeight: 600,
    color: '#0f172a',
    fontSize: '0.92rem',
  },
  cardDesc: {
    color: '#64748b',
    fontSize: '0.82rem',
    marginTop: 3,
    lineHeight: 1.45,
  },
  // 状态指示灯样式
  statusDot: {
    width: 10,
    height: 10,
    borderRadius: '50%',
    flexShrink: 0,
    marginTop: 4,
  },
  statusConnected: { background: '#22c55e', boxShadow: '0 0 4px rgba(34,197,94,0.5)' },
  statusConnecting: { background: '#f59e0b', boxShadow: '0 0 4px rgba(245,158,11,0.5)' },
  statusConfigured: { background: '#94a3b8' },
  statusDisconnected: { background: '#ef4444' },
  statusError: { background: '#ef4444', boxShadow: '0 0 4px rgba(239,68,68,0.5)' },
  // 操作按钮
  actionBtn: {
    borderRadius: 6,
    padding: '4px 10px',
    cursor: 'pointer',
    fontSize: '0.74rem',
    fontWeight: 500,
    border: '1px solid',
    flexShrink: 0,
  },
  removeBtn: {
    background: '#fef2f2',
    borderColor: '#fecaca',
    color: '#b91c1c',
  },
  reconnectBtn: {
    background: '#eff6ff',
    borderColor: '#bfdbfe',
    color: '#1d4ed8',
  },
  empty: {
    padding: 32,
    textAlign: 'center',
    color: '#94a3b8',
    fontSize: '0.88rem',
  },
  err: {
    color: '#dc2626',
    fontSize: '0.85rem',
    background: '#fef2f2',
    border: '1px solid #fecaca',
    borderRadius: 8,
    padding: '8px 12px',
  },
  success: {
    color: '#166534',
    fontSize: '0.85rem',
    background: '#f0fdf4',
    border: '1px solid #bbf7d0',
    borderRadius: 8,
    padding: '8px 12px',
  },
  // 添加服务器表单
  formOverlay: {
    position: 'fixed',
    inset: 0,
    background: 'rgba(15,23,42,0.45)',
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    zIndex: 90,
  },
  formCard: {
    background: '#ffffff',
    borderRadius: 12,
    width: 'min(560px, 92vw)',
    maxHeight: '85vh',
    overflow: 'auto',
    padding: '20px 22px',
    boxShadow: '0 24px 60px rgba(15,23,42,0.3)',
  },
  formLabel: {
    display: 'block',
    fontSize: '0.78rem',
    fontWeight: 600,
    color: '#334155',
    marginTop: 12,
    marginBottom: 4,
  },
  formInput: {
    width: '100%',
    boxSizing: 'border-box' as const,
    padding: '8px 11px',
    border: '1px solid #cbd5e1',
    borderRadius: 7,
    fontSize: '0.86rem',
    outline: 'none',
    fontFamily: 'ui-monospace, SFMono-Regular, Menlo, monospace',
  },
  formSelect: {
    width: '100%',
    boxSizing: 'border-box' as const,
    padding: '8px 11px',
    border: '1px solid #cbd5e1',
    borderRadius: 7,
    fontSize: '0.86rem',
    outline: 'none',
    background: '#ffffff',
  },
};

// ============================================================
//  状态指示灯颜色映射
// ============================================================

function statusStyle(status: string): React.CSSProperties {
  const base = S.statusDot;
  switch (status) {
    case 'CONNECTED':
      return { ...base, ...S.statusConnected };
    case 'CONNECTING':
      return { ...base, ...S.statusConnecting };
    case 'CONFIGURED':
      return { ...base, ...S.statusConfigured };
    case 'DISCONNECTED':
      return { ...base, ...S.statusDisconnected };
    case 'ERROR':
      return { ...base, ...S.statusError };
    default:
      return { ...base, ...S.statusConfigured };
  }
}

function statusLabel(status: string): string {
  switch (status) {
    case 'CONNECTED':
      return '已连接';
    case 'CONNECTING':
      return '连接中';
    case 'CONFIGURED':
      return '已配置';
    case 'DISCONNECTED':
      return '已断开';
    case 'ERROR':
      return '错误';
    default:
      return status;
  }
}

// ============================================================
//  主组件
// ============================================================

export default function McpManagementPanel({ agentId, refreshKey, onRefresh }: Props) {
  const [servers, setServers] = useState<McpServerInfo[]>([]);
  const [loading, setLoading] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const [actionMsg, setActionMsg] = useState<string | null>(null);
  const [showAddForm, setShowAddForm] = useState(false);

  // 加载 MCP 服务器列表
  const load = useCallback(async () => {
    setLoading(true);
    setErr(null);
    try {
      const data = await fetchMcpServers(agentId);
      setServers(data);
    } catch (e: unknown) {
      setErr(e instanceof Error ? e.message : 'Failed to load MCP servers');
    } finally {
      setLoading(false);
    }
  }, [agentId]);

  useEffect(() => {
    load();
  }, [load, refreshKey]);

  // 移除服务器
  async function handleRemove(name: string) {
    setActionMsg(null);
    setErr(null);
    try {
      await removeMcpServer(agentId, name);
      setActionMsg(`MCP server "${name}" removed.`);
      await load();
      onRefresh?.();
    } catch (e: unknown) {
      setErr(e instanceof Error ? e.message : 'Remove failed');
    }
  }

  // 重连服务器
  async function handleReconnect(name: string) {
    setActionMsg(null);
    setErr(null);
    try {
      const info = await reconnectMcpServer(agentId, name);
      setActionMsg(`MCP server "${info.name}" reconnected (${info.toolCount} tools).`);
      await load();
      onRefresh?.();
    } catch (e: unknown) {
      setErr(e instanceof Error ? e.message : 'Reconnect failed');
    }
  }

  // 添加服务器成功后刷新
  async function handleAddSuccess() {
    setShowAddForm(false);
    await load();
    onRefresh?.();
  }

  return (
    <div style={S.root}>
      {/* 头部 */}
      <div style={S.headerRow}>
        <div style={{ flex: 1 }}>
          <div style={S.title}>MCP 服务器管理</div>
          <div style={S.sub}>运行时管理 MCP 服务器连接，支持热添加/移除/重连</div>
        </div>
        <button style={S.refreshBtn} onClick={load} disabled={loading}>
          {loading ? '...' : '↻ 刷新'}
        </button>
        <button style={S.primaryBtn} onClick={() => setShowAddForm(true)}>
          + 添加服务器
        </button>
      </div>

      {/* 错误/成功提示 */}
      {err && <div style={S.err}>⚠ {err}</div>}
      {actionMsg && <div style={S.success}>✓ {actionMsg}</div>}

      {/* 服务器列表 */}
      <div style={S.list}>
        {!loading && servers.length === 0 && (
          <div style={S.empty}>
            暂无 MCP 服务器。点击 <b>+ 添加服务器</b> 开始配置。
          </div>
        )}
        {servers.map((server) => (
          <McpServerCard
            key={server.name}
            server={server}
            onRemove={() => handleRemove(server.name)}
            onReconnect={() => handleReconnect(server.name)}
          />
        ))}
      </div>

      {/* 添加服务器表单 */}
      {showAddForm && (
        <McpAddServerForm
          agentId={agentId}
          onCancel={() => setShowAddForm(false)}
          onSuccess={handleAddSuccess}
        />
      )}
    </div>
  );
}

// ============================================================
//  服务器卡片组件
// ============================================================

interface CardProps {
  server: McpServerInfo;
  onRemove: () => void;
  onReconnect: () => void;
}

function McpServerCard({ server, onRemove, onReconnect }: CardProps) {
  return (
    <div style={S.card}>
      {/* 状态指示灯 */}
      <div style={statusStyle(server.status)} title={statusLabel(server.status)} />

      {/* 服务器信息 */}
      <div style={{ flex: 1, minWidth: 0 }}>
        <div style={S.cardName}>
          {server.name}
          <span
            style={{
              fontSize: '0.72rem',
              fontWeight: 500,
              color: '#64748b',
              marginLeft: 8,
              padding: '1px 6px',
              background: '#f1f5f9',
              borderRadius: 4,
            }}
          >
            {server.transport}
          </span>
          {server.toolCount > 0 && (
            <span
              style={{
                fontSize: '0.72rem',
                fontWeight: 500,
                color: '#0e7490',
                marginLeft: 6,
                padding: '1px 6px',
                background: '#ecfeff',
                borderRadius: 4,
              }}
            >
              {server.toolCount} tools
            </span>
          )}
        </div>
        {server.url && <div style={S.cardDesc}>{server.url}</div>}
        {server.error && (
          <div style={{ ...S.cardDesc, color: '#dc2626' }}>
            Error: {server.error}
          </div>
        )}
        <div style={{ ...S.cardDesc, fontSize: '0.76rem' }}>
          状态: <b>{statusLabel(server.status)}</b>
        </div>
        {server.readOnlyTools && server.readOnlyTools.length > 0 && (
          <div style={{ ...S.cardDesc, fontSize: '0.76rem', marginTop: 4 }}>
            <span
              style={{
                display: 'inline-block',
                padding: '1px 5px',
                background: '#fef3c7',
                color: '#92400e',
                borderRadius: 3,
                fontSize: '0.7rem',
                fontWeight: 600,
                marginRight: 4,
              }}
            >
              免确认
            </span>
            {server.readOnlyTools.join(', ')}
          </div>
        )}
      </div>

      {/* 操作按钮 */}
      <div style={{ display: 'flex', gap: 6, flexShrink: 0 }}>
        {server.status === 'CONNECTED' || server.status === 'ERROR' ? (
          <button
            style={{ ...S.actionBtn, ...S.reconnectBtn }}
            onClick={onReconnect}
            title="重连"
          >
            ↻ 重连
          </button>
        ) : null}
        <button
          style={{ ...S.actionBtn, ...S.removeBtn }}
          onClick={onRemove}
          title="移除"
        >
          ✕ 移除
        </button>
      </div>
    </div>
  );
}

// ============================================================
//  添加服务器表单（含连接测试）
// ============================================================

interface AddFormProps {
  agentId: string;
  onCancel: () => void;
  onSuccess: () => void;
}

function McpAddServerForm({ agentId, onCancel, onSuccess }: AddFormProps) {
  const [name, setName] = useState('');
  const [transport, setTransport] = useState('sse');
  const [url, setUrl] = useState('');
  const [command, setCommand] = useState('');
  const [headerJson, setHeaderJson] = useState('');
  const [readOnlyToolsStr, setReadOnlyToolsStr] = useState('');
  const [busy, setBusy] = useState(false);
  const [testing, setTesting] = useState(false);
  const [testResult, setTestResult] = useState<McpTestResult | null>(null);
  const [err, setErr] = useState<string | null>(null);

  // 构建配置对象
  function buildConfig(): McpServerConfig {
    const config: McpServerConfig = { transport };
    if (transport === 'stdio') {
      config.command = command;
    } else {
      config.url = url;
    }
    // 解析 headers JSON
    if (headerJson.trim()) {
      try {
        config.headers = JSON.parse(headerJson);
      } catch {
        // 忽略，提交时会报错
      }
    }
    // 解析 readOnlyTools（逗号分隔）
    const roTools = readOnlyToolsStr
      .split(',')
      .map((s) => s.trim())
      .filter((s) => s.length > 0);
    if (roTools.length > 0) {
      config.readOnlyTools = roTools;
    }
    return config;
  }

  // 测试连接
  async function handleTest() {
    setTesting(true);
    setTestResult(null);
    setErr(null);
    try {
      const result = await testMcpConnection(agentId, buildConfig());
      setTestResult(result);
    } catch (e: unknown) {
      setErr(e instanceof Error ? e.message : 'Test failed');
    } finally {
      setTesting(false);
    }
  }

  // 提交添加
  async function handleSubmit() {
    if (!name.trim()) {
      setErr('服务器名称不能为空');
      return;
    }
    setBusy(true);
    setErr(null);
    try {
      await addMcpServer(agentId, name.trim(), buildConfig());
      onSuccess();
    } catch (e: unknown) {
      setErr(e instanceof Error ? e.message : 'Add failed');
    } finally {
      setBusy(false);
    }
  }

  return (
    <div style={S.formOverlay} onClick={onCancel}>
      <div style={S.formCard} onClick={(e) => e.stopPropagation()}>
        <div style={{ fontSize: '1.02rem', fontWeight: 600, color: '#0f172a' }}>
          添加 MCP 服务器
        </div>

        {/* 服务器名称 */}
        <label style={S.formLabel}>服务器名称</label>
        <input
          style={S.formInput}
          value={name}
          onChange={(e) => setName(e.target.value)}
          disabled={busy}
          placeholder="例如: amap, modelscope"
        />

        {/* 传输类型 */}
        <label style={S.formLabel}>传输类型</label>
        <select
          style={S.formSelect}
          value={transport}
          onChange={(e) => setTransport(e.target.value)}
          disabled={busy}
        >
          <option value="sse">SSE</option>
          <option value="http">HTTP (Streamable)</option>
          <option value="stdio">Stdio</option>
        </select>

        {/* URL（HTTP 类传输） */}
        {transport !== 'stdio' && (
          <>
            <label style={S.formLabel}>服务器 URL</label>
            <input
              style={S.formInput}
              value={url}
              onChange={(e) => setUrl(e.target.value)}
              disabled={busy}
              placeholder="https://mcp.example.com/sse"
            />
          </>
        )}

        {/* 命令（Stdio 传输） */}
        {transport === 'stdio' && (
          <>
            <label style={S.formLabel}>启动命令</label>
            <input
              style={S.formInput}
              value={command}
              onChange={(e) => setCommand(e.target.value)}
              disabled={busy}
              placeholder="npx -y @modelcontextprotocol/server-xxx"
            />
          </>
        )}

        {/* Headers（可选） */}
        <label style={S.formLabel}>
          Headers <span style={{ fontWeight: 400, color: '#94a3b8' }}>（可选，JSON 格式）</span>
        </label>
        <textarea
          style={{ ...S.formInput, minHeight: 60, resize: 'vertical' }}
          value={headerJson}
          onChange={(e) => setHeaderJson(e.target.value)}
          disabled={busy}
          placeholder='{"Authorization": "Bearer xxx"}'
        />

        {/* ReadOnlyTools（可选） */}
        <label style={S.formLabel}>
          免确认工具{' '}
          <span style={{ fontWeight: 400, color: '#94a3b8' }}>
            （可选，逗号分隔的工具名列表，列出的工具跳过人机交互确认）
          </span>
        </label>
        <input
          style={S.formInput}
          value={readOnlyToolsStr}
          onChange={(e) => setReadOnlyToolsStr(e.target.value)}
          disabled={busy}
          placeholder="map_weather, map_geocode, map_search_places"
        />

        {/* 连接测试结果 */}
        {testResult && (
          <div
            style={{
              marginTop: 12,
              padding: '8px 12px',
              borderRadius: 8,
              background: testResult.success ? '#f0fdf4' : '#fef2f2',
              border: `1px solid ${testResult.success ? '#bbf7d0' : '#fecaca'}`,
              fontSize: '0.82rem',
              color: testResult.success ? '#166534' : '#dc2626',
            }}
          >
            {testResult.success ? (
              <>
                ✓ 连接成功！发现 {testResult.toolCount} 个工具：
                {testResult.toolNames.slice(0, 5).join(', ')}
                {testResult.toolNames.length > 5
                  ? ` ... 及其他 ${testResult.toolNames.length - 5} 个`
                  : ''}
              </>
            ) : (
              <>✕ 连接失败: {testResult.error}</>
            )}
          </div>
        )}

        {/* 错误信息 */}
        {err && (
          <div style={{ marginTop: 12, color: '#dc2626', fontSize: '0.82rem' }}>
            ⚠ {err}
          </div>
        )}

        {/* 操作按钮 */}
        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8, marginTop: 18 }}>
          <button
            onClick={onCancel}
            disabled={busy}
            style={{
              padding: '7px 14px',
              border: '1px solid #cbd5e1',
              background: '#ffffff',
              color: '#475569',
              borderRadius: 7,
              cursor: busy ? 'not-allowed' : 'pointer',
              fontSize: '0.86rem',
              fontWeight: 500,
            }}
          >
            取消
          </button>
          <button
            onClick={handleTest}
            disabled={testing || busy}
            style={{
              padding: '7px 14px',
              border: '1px solid #bbf7d0',
              background: '#f0fdf4',
              color: '#166534',
              borderRadius: 7,
              cursor: testing || busy ? 'not-allowed' : 'pointer',
              fontSize: '0.86rem',
              fontWeight: 500,
            }}
          >
            {testing ? '测试中...' : '🔗 测试连接'}
          </button>
          <button
            onClick={handleSubmit}
            disabled={busy || !name.trim()}
            style={{
              padding: '7px 18px',
              border: 'none',
              borderRadius: 7,
              background: 'linear-gradient(135deg,#6366f1 0%,#8b5cf6 100%)',
              color: '#ffffff',
              cursor: busy || !name.trim() ? 'not-allowed' : 'pointer',
              fontSize: '0.86rem',
              fontWeight: 600,
              opacity: busy || !name.trim() ? 0.6 : 1,
            }}
          >
            {busy ? '添加中...' : '添加服务器'}
          </button>
        </div>
      </div>
    </div>
  );
}
