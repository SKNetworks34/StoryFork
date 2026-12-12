import { useState } from 'react'

import { API_KEY_NAME_MAX } from '../../../../domain/entities/apiKey'
import { Go } from '../../../shared/Go'
import { PLAN_CATALOG } from '../../../../domain/entities/plan'
import { kstDateTime } from '../../../shared/format'
import { Sheet } from '../../../shared/Sheet'
import { useApiKeyViewModel } from '../viewmodel/useApiKeyViewModel'

const mcpLimitLine = PLAN_CATALOG
  .map((p) => `${p.name} ${p.mcpPerMinute}/분·${p.mcpPerDay.toLocaleString('en-US')}/일`)
  .join(' · ')

/** 계정 탭 API Key: MCP 서버 접속용 키 발급·복사·폐기. */
export function ApiKeyView() {
  const vm = useApiKeyViewModel()
  const [name, setName] = useState('')
  const [revokeId, setRevokeId] = useState<string | null>(null)
  const [copied, setCopied] = useState(false)
  const [copyHint, setCopyHint] = useState('')

  const copy = async () => {
    if (!vm.issued) return
    try {
      await navigator.clipboard.writeText(vm.issued.key)
      setCopied(true)
      setCopyHint('')
    } catch {
      setCopied(false)
      setCopyHint('직접 선택해 복사해 주세요')
      const input = document.getElementById('api-key-once') as HTMLInputElement | null
      input?.select()
    }
  }

  const mcpUrl = `${typeof location !== 'undefined' ? location.origin : ''}/mcp`
  const example = JSON.stringify({
    mcpServers: {
      storyfork: {
        url: mcpUrl,
        headers: { Authorization: 'Bearer sfk_...' },
      },
    },
  }, null, 2)

  return (
    <>
      <h2>API Key</h2>
      <p className="note2">MCP 서버 접속에만 쓰여요.</p>
      <section className="tcard mecard" aria-labelledby="api-key-connect-title">
        <h3 id="api-key-connect-title">MCP 연결</h3>
        <p className="small">엔드포인트 <code>{mcpUrl}</code></p>
        <p className="small muted">요금제별 한도: {mcpLimitLine}</p>
        <p className="small muted" style={{ marginTop: 8 }}>Claude Desktop·Cursor 설정 예시</p>
        <pre className="small" style={{ whiteSpace: 'pre-wrap', marginTop: 4 }}>{example}</pre>
        <p className="small" style={{ marginTop: 8 }}><Go to="/docs#mcp">사용 안내 · MCP 연결</Go></p>
      </section>
      <section className="tcard mecard" aria-labelledby="api-key-issue-title" aria-busy={vm.pending}>
        <h3 id="api-key-issue-title">새 키 발급</h3>
        <form className="auth-form" noValidate onSubmit={(e) => {
          e.preventDefault()
          void vm.issue(name).then((ok) => { if (ok) setName('') })
        }}>
          <label className="field">이름<input className="inp" maxLength={API_KEY_NAME_MAX} disabled={vm.pending} value={name} onChange={(e) => setName(e.target.value)} required /></label>
          <div className="rowend"><button type="submit" className="btn pri" disabled={vm.pending}>{vm.pending ? '발급 중…' : '발급'}</button></div>
        </form>
      </section>
      {vm.issued && (
        <section className="tcard mecard" aria-labelledby="api-key-once-title" role="status">
          <h3 id="api-key-once-title">발급된 키</h3>
          <p role="alert" className="small">이 창을 닫으면 다시 볼 수 없어요.</p>
          <label className="field">원문<input id="api-key-once" className="inp" readOnly value={vm.issued.key} /></label>
          {copyHint && <p className="small" role="status">{copyHint}</p>}
          <div className="rowend" style={{ flexWrap: 'wrap', gap: 8 }}>
            <button type="button" className="btn" onClick={() => { void copy() }}>{copied ? '복사했어요' : '복사'}</button>
            <button type="button" className="btn" onClick={() => { setCopied(false); setCopyHint(''); vm.clearIssued() }}>닫기</button>
          </div>
        </section>
      )}
      <section className="tcard mecard" aria-labelledby="api-key-list-title" aria-busy={!vm.items && !vm.loadError}>
        <h3 id="api-key-list-title">내 키</h3>
        {vm.error && <p role="alert">{vm.error}</p>}
        {vm.loadError ? <>
          <p role="alert">{vm.loadError}</p>
          <button type="button" className="btn sm" onClick={vm.retry}>다시 불러오기</button>
        </> : !vm.items ? <p role="status">목록을 불러오고 있어요.</p>
          : vm.items.length === 0 ? <p className="muted small">발급된 키가 없어요.</p>
            : <ul className="device-list">{vm.items.map((item) => (
              <li key={item.id} className="rp">
                <b>{item.name}</b>
                <p className="small muted">{item.prefix}… · 생성 {kstDateTime(item.createdAt)} · 마지막 사용 {item.lastUsedAt ? kstDateTime(item.lastUsedAt) : '없음'}</p>
                <button type="button" className="btn" disabled={vm.pending} onClick={() => setRevokeId(item.id)}>폐기</button>
              </li>
            ))}</ul>}
      </section>
      {revokeId && (
        <Sheet sid="api-key-revoke" label="API Key 폐기" onClose={vm.pending ? () => {} : () => setRevokeId(null)} role="alertdialog">
          <div className="sh-h"><h3>API Key 폐기</h3><button type="button" className="x" aria-label="닫기" disabled={vm.pending} onClick={() => setRevokeId(null)}>✕</button></div>
          <p>이 키를 바로 폐기할까요? 폐기하면 MCP 접속에 쓸 수 없어요.</p>
          <div className="rowend" style={{ flexWrap: 'wrap', marginTop: 12 }}>
            <button type="button" className="btn" disabled={vm.pending} onClick={() => setRevokeId(null)}>취소</button>
            <button type="button" className="btn" disabled={vm.pending} onClick={() => { void vm.revoke(revokeId).then((ok) => { if (ok) setRevokeId(null) }) }}>{vm.pending ? '폐기 중…' : '폐기'}</button>
          </div>
        </Sheet>
      )}
    </>
  )
}
