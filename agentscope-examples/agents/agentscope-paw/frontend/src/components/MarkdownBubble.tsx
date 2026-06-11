import React, { useMemo } from 'react';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import type { Components } from 'react-markdown';

/**
 * Scoped style overrides so markdown elements fit snugly inside a chat bubble
 * without inheriting the browser's default element margins (which would add
 * unwanted top/bottom spacing to the first and last child of the bubble).
 */
const reset: React.CSSProperties = { margin: 0, padding: 0 };

const baseComponents: Components = {
  // Headings — compact, no extra margin
  h1: ({ node, ...props }) => <h1 style={{ ...reset, fontSize: '1.25rem', fontWeight: 700, marginTop: 14, marginBottom: 6 }} {...props} />,
  h2: ({ node, ...props }) => <h2 style={{ ...reset, fontSize: '1.12rem', fontWeight: 700, marginTop: 12, marginBottom: 5 }} {...props} />,
  h3: ({ node, ...props }) => <h3 style={{ ...reset, fontSize: '1.02rem', fontWeight: 600, marginTop: 10, marginBottom: 4 }} {...props} />,
  h4: ({ node, ...props }) => <h4 style={{ ...reset, fontSize: '0.95rem', fontWeight: 600, marginTop: 8, marginBottom: 3 }} {...props} />,

  // Paragraph — breathing room between paragraphs only
  p: ({ node, ...props }) => <p style={{ ...reset, marginTop: 0, marginBottom: 8, lineHeight: 1.6 }} {...props} />,

  // Lists
  ul: ({ node, ...props }) => <ul style={{ ...reset, paddingLeft: 22, marginBottom: 8 }} {...props} />,
  ol: ({ node, ...props }) => <ol style={{ ...reset, paddingLeft: 22, marginBottom: 8 }} {...props} />,
  li: ({ node, ...props }) => <li style={{ ...reset, marginBottom: 2, lineHeight: 1.6 }} {...props} />,

  // Inline code — subtle highlight; block code — dark background
  code: ({ node, className, children, ...props }) => {
    const isBlock = /language-/.test(className ?? '');
    if (isBlock) {
      return (
        <code
          className={className}
          style={{
            display: 'block',
            background: '#0f172a',
            color: '#e2e8f0',
            padding: '12px 14px',
            borderRadius: 8,
            fontSize: '0.84rem',
            lineHeight: 1.55,
            overflowX: 'auto',
            fontFamily: 'ui-monospace, SFMono-Regular, Menlo, Consolas, monospace',
            marginBottom: 8,
          }}
          {...(props as React.HTMLAttributes<HTMLElement>)}
        >
          {children}
        </code>
      );
    }
    return (
      <code
        style={{
          background: '#f1f5f9',
          color: '#c026d3',
          padding: '1px 6px',
          borderRadius: 4,
          fontSize: '0.86em',
          fontFamily: 'ui-monospace, SFMono-Regular, Menlo, Consolas, monospace',
        }}
        {...(props as React.HTMLAttributes<HTMLElement>)}
      >
        {children}
      </code>
    );
  },

  // Code block wrapper — let the <code> above handle styling
  pre: ({ node, ...props }) => <pre style={{ ...reset, marginBottom: 8 }} {...props} />,

  // Blockquote
  blockquote: ({ node, ...props }) => (
    <blockquote
      style={{
        ...reset,
        borderLeft: '3px solid #c7d2fe',
        paddingLeft: 12,
        marginLeft: 0,
        marginBottom: 8,
        color: '#475569',
        fontStyle: 'italic',
      }}
      {...props}
    />
  ),

  // Table
  table: ({ node, ...props }) => (
    <table
      style={{
        ...reset,
        borderCollapse: 'collapse',
        marginBottom: 8,
        fontSize: '0.88rem',
        width: '100%',
      }}
      {...props}
    />
  ),
  th: ({ node, ...props }) => (
    <th
      style={{
        border: '1px solid #e2e8f0',
        padding: '6px 10px',
        background: '#f8fafc',
        fontWeight: 600,
        textAlign: 'left',
      }}
      {...props}
    />
  ),
  td: ({ node, ...props }) => (
    <td style={{ border: '1px solid #e2e8f0', padding: '6px 10px' }} {...props} />
  ),

  // Links
  a: ({ node, ...props }) => (
    <a style={{ color: '#6366f1', textDecoration: 'underline' }} {...props} />
  ),

  // Horizontal rule
  hr: ({ node, ...props }) => (
    <hr style={{ ...reset, border: 'none', borderTop: '1px solid #e2e8f0', margin: '10px 0' }} {...props} />
  ),
};

interface MarkdownBubbleProps {
  source: string;
}

/**
 * Renders markdown text inside a chat bubble.
 *
 * Strips leading/trailing blank lines so the first/last child doesn't push
 * the bubble's internal padding, then delegates to react-markdown with
 * GitHub-Flavoured Markdown extensions (tables, strikethrough, task lists).
 */
const MarkdownBubble: React.FC<MarkdownBubbleProps> = ({ source }) => {
  const trimmed = useMemo(() => source.replace(/^\n+/, '').replace(/\n+$/, ''), [source]);
  return (
    <ReactMarkdown remarkPlugins={[remarkGfm]} components={baseComponents}>
      {trimmed}
    </ReactMarkdown>
  );
};

export default MarkdownBubble;
