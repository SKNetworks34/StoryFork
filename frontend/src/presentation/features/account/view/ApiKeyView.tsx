import { useState } from 'react'

import { API_KEY_NAME_MAX } from '../../../../domain/entities/apiKey'
import { Go } from '../../../shared/Go'
import { kstDateTime } from '../../../shared/format'
import { Sheet } from '../../../shared/Sheet'
import { useApiKeyViewModel } from '../viewmodel/useApiKeyViewModel'

/** 계정 탭 API Key: MCP 서버 접속용 키 발급·복사·폐기. */
export function ApiKeyView() {
  const vm = useApiKeyViewModel()
  const [name, setName] = useState('')
  const [revokeId, setRevokeId] = useState<string | null>(null)

  const mcpUrl = `${typeof location !== 'undefined' ? location.origin : ''}/mcp`
  const closeRevoke = () => { vm.clearRevokeError(); setRevokeId(null) }

  return (
    <>
      <h2>API Key</h2>
      <p className="note2">MCP 서버 접속에만 쓰여요.</p>
      <section className="tcard mecard" aria-labelledby="api-key-connect-title">
        <h3 id="api-key-connect-title">MCP 연결</h3>
        <p className="small">엔드포인트 <code>{mcpUrl}</code></p>
        <p className="small" style={{ marginTop: 8 }}><Go to="/docs#mcp">사용 안내 · MCP 연결 · 요금제별 한도</Go></p>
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
        {vm.error && <p role="alert">{vm.error}</p>}
      </section>
      {vm.issued && (
        <section className="tcard mecard" aria-labelledby="api-key-once-title" role="status">
          <h3 id="api-key-once-title">발급된 키</h3>
          <p className="small">이 창을 닫으면 다시 볼 수 없어요.</p>
          <label className="field">원문<input id="api-key-once" className="inp" readOnly value={vm.issued.key} /></label>
          {vm.copyHint && <p className="small">{vm.copyHint}</p>}
          <div className="rowend" style={{ flexWrap: 'wrap', gap: 8 }}>
            <button type="button" className="btn" onClick={() => { void vm.copyIssued() }}>{vm.copied ? '복사했어요' : '복사'}</button>
            <button type="button" className="btn" onClick={() => vm.clearIssued()}>닫기</button>
          </div>
        </section>
      )}
      <section className="tcard mecard" aria-labelledby="api-key-list-title" aria-busy={!vm.items && !vm.loadError}>
        <h3 id="api-key-list-title">내 키</h3>
        {vm.loadError ? <>
          <p role="alert">{vm.loadError}</p>
          <button type="button" className="btn sm" onClick={vm.retry}>다시 불러오기</button>
        </> : !vm.items ? <p role="status">목록을 불러오고 있어요.</p>
          : vm.items.length === 0 ? <p className="muted small">발급된 키가 없어요.</p>
            : <ul className="device-list">{vm.items.map((item) => (
              <li key={item.id} className="rp">
                <b>{item.name}</b>
                <p className="small muted">{item.prefix}… · 생성 {kstDateTime(item.createdAt)} · 마지막 사용 {item.lastUsedAt ? kstDateTime(item.lastUsedAt) : '없음'}</p>
                <button type="button" className="btn" disabled={vm.pending} onClick={() => { vm.clearRevokeError(); setRevokeId(item.id) }}>폐기</button>
              </li>
            ))}</ul>}
      </section>
      {revokeId && (
        <Sheet sid="api-key-revoke" label="API Key 폐기" onClose={vm.pending ? () => {} : closeRevoke} role="alertdialog">
          <div className="sh-h"><h3>API Key 폐기</h3><button type="button" className="x" aria-label="닫기" disabled={vm.pending} onClick={closeRevoke}>✕</button></div>
          <p>이 키를 바로 폐기할까요? 폐기하면 MCP 접속에 쓸 수 없어요.</p>
          {vm.revokeError && <p role="alert">{vm.revokeError}</p>}
          <div className="rowend" style={{ flexWrap: 'wrap', marginTop: 12 }}>
            <button type="button" className="btn" disabled={vm.pending} onClick={closeRevoke}>취소</button>
            <button type="button" className="btn" disabled={vm.pending} onClick={() => { void vm.revoke(revokeId).then((ok) => { if (ok) { vm.clearRevokeError(); setRevokeId(null) } }) }}>{vm.pending ? '폐기 중…' : '폐기'}</button>
          </div>
        </Sheet>
      )}
    </>
  )
}
