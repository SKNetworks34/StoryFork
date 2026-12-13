import { useEffect, useMemo, useState } from 'react'
import { useLocation } from 'react-router'

import { DOCS_FAQ, DOCS_SECTIONS, filterFaq } from '../../../../domain/entities/docsContent'
import { PLAN_CATALOG } from '../../../../domain/entities/plan'
import { Go } from '../../../shared/Go'
import { Footer, Gnb } from '../../../shared/shell/Gnb'
import { useDocumentTitle } from '../../../shared/useDocumentTitle'
import './docs.css'

const TOC = [
  ...DOCS_SECTIONS.map((s) => ({ id: s.id, title: s.title })),
  { id: 'faq', title: 'FAQ' },
]

const num = (n: number) => n.toLocaleString('ko-KR')

function jumpTo(id: string) {
  const el = document.getElementById(id.replace(/^#/, ''))
  if (!el) return
  el.scrollIntoView?.({ block: 'start' })
  if (!el.hasAttribute('tabindex')) el.tabIndex = -1
  el.focus({ preventScroll: true })
}

/** 공개 사용 안내·FAQ. 정적 상수만 쓰고 API는 없다. */
export function DocsPage() {
  useDocumentTitle('사용 안내')
  const { hash, key } = useLocation()
  const [query, setQuery] = useState('')
  const faq = useMemo(() => filterFaq(DOCS_FAQ, query), [query])
  const mcpUrl = `${typeof location !== 'undefined' ? location.origin : ''}/mcp`
  // Claude Desktop은 stdio만 받으므로 mcp-remote로 HTTP MCP를 감싼다. Cursor는 url/headers도 된다.
  const claudeExample = JSON.stringify({
    mcpServers: {
      storyfork: {
        command: 'npx',
        args: ['-y', 'mcp-remote', mcpUrl, '--header', 'Authorization: Bearer sfk_...'],
      },
    },
  }, null, 2)
  const cursorExample = JSON.stringify({
    mcpServers: {
      storyfork: {
        url: mcpUrl,
        headers: { Authorization: 'Bearer sfk_...' },
      },
    },
  }, null, 2)

  useEffect(() => {
    if (hash) jumpTo(hash)
  }, [hash, key])

  return (
    <>
      <Gnb />
      <main className="wrap docs-page" id="main" tabIndex={-1}>
        <nav className="docs-toc-nav" aria-label="문서 목차">
          <ul className="docs-toc">
            {TOC.map((item) => (
              <li key={item.id}>
                <Go to={`#${item.id}`}>{item.title}</Go>
              </li>
            ))}
          </ul>
        </nav>
        <div className="docs-body">
          <header>
            <h1>사용 안내</h1>
            <p className="muted" style={{ marginTop: 8 }}>작품·세계관·Fork·집필 AI·크레딧·외부 에이전트 연결을 한곳에서 안내해요.</p>
          </header>
          {DOCS_SECTIONS.map((section) => (
            <section key={section.id} id={section.id} className="docs-section" aria-labelledby={`docs-${section.id}-title`}>
              <h2 id={`docs-${section.id}-title`}>{section.title}</h2>
              {section.paragraphs.map((p) => <p key={p}>{p}</p>)}
              {section.id === 'credits' && (
                <p><Go to="/me/pay">결제 내역으로 가기</Go></p>
              )}
              {section.id === 'mcp' && (
                <>
                  <h3>엔드포인트</h3>
                  <p>엔드포인트 <code>{mcpUrl}</code></p>
                  <p>API Key는 <Go to="/me/api-keys">계정 › API Key</Go>에서 발급해요.</p>
                  <h3>요금제별 MCP 한도</h3>
                  <table>
                    <thead>
                      <tr><th>요금제</th><th>분당</th><th>일</th></tr>
                    </thead>
                    <tbody>
                      {PLAN_CATALOG.map((p) => (
                        <tr key={p.code}>
                          <td>{p.name}</td>
                          <td>{num(p.mcpPerMinute)}</td>
                          <td>{num(p.mcpPerDay)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                  <h3>Claude Desktop 설정 예시 (stdio)</h3>
                  <pre className="small">{claudeExample}</pre>
                  <h3>Cursor 설정 예시</h3>
                  <pre className="small">{cursorExample}</pre>
                  <h3>외부 키로 못 쓰는 도구</h3>
                  <p>삭제 · 발행 · 예약 · 공개 전환 · 연결 변경(세계관 연결·변경) · 확정 버전 저장 · Fork 정책 변경 도구는 API Key로 호출할 수 없어요.</p>
                </>
              )}
            </section>
          ))}
          <section id="faq" className="docs-section" aria-labelledby="docs-faq-title">
            <h2 id="docs-faq-title">FAQ</h2>
            <div className="docs-faq-search">
              <label className="field" htmlFor="docs-faq-q">FAQ 검색
                <input
                  id="docs-faq-q"
                  className="inp"
                  type="search"
                  value={query}
                  onChange={(e) => setQuery(e.target.value)}
                  placeholder="질문이나 답에서 찾기"
                />
              </label>
            </div>
            <p role="status">{faq.length === 0 ? '검색 결과가 없어요' : ''}</p>
            {faq.length > 0 && (
              <div className="docs-faq-list">
                {faq.map((item) => (
                  <details key={item.q}>
                    <summary>{item.q}</summary>
                    <p>{item.a}</p>
                  </details>
                ))}
              </div>
            )}
          </section>
        </div>
      </main>
      <Footer />
    </>
  )
}
