import { creditHistorySign, creditHistorySourceLine, creditHistoryTitle, creditKindLabel, creditNeverExpires } from '../../../../domain/entities/creditLedger'
import type { CreditPurchase } from '../../../../domain/entities/creditPurchase'
import type { PlanCatalogItem } from '../../../../domain/entities/plan'
import { openPolicy } from '../../../shared/events'
import { kstDateTime } from '../../../shared/format'
import { Go } from '../../../shared/Go'
import type { useAccountViewModel } from '../viewmodel/useAccountViewModel'
import { usePayViewModel } from '../viewmodel/usePayViewModel'

type VM = ReturnType<typeof useAccountViewModel>
const num = (n: number) => n.toLocaleString('ko-KR')

function purchaseTitle(x: CreditPurchase): string {
  if (x.productCode === 'plan-pro') return 'Pro 요금제 구독'
  if (x.productCode === 'plan-max') return 'Max 요금제 구독'
  return `${num(x.credits)} 크레딧 충전`
}

/** U33 결제 내역: 요금제·모의 충전·결제 내역·크레딧 원장. */
export function PayView({ vm }: { vm: VM }) {
  const { data, isLoading, isError, retry } = vm.credit
  const pay = usePayViewModel()
  const first = data?.balance.items.find((x) => !creditNeverExpires(x))
  // 같은 달 지급분은 소멸 시각이 같으므로, 가장 빠른 시각에 소멸하는 모든 지급분을 합칩니다(만료 없는 구매분은 제외).
  const expiring = first ? data?.balance.items.filter((x) => x.expiresAt === first.expiresAt) ?? [] : []
  const next = first && { expiresAt: first.expiresAt, kinds: expiring.map((x) => creditKindLabel(x.kind)).join('·'), remaining: expiring.reduce((sum, x) => sum + x.remaining, 0) }
  return <>
    <h2>결제 내역</h2>
    <p className="muted" style={{ marginTop: 0 }}>모의 결제 — 실제로 결제되지 않아요.</p>
    <PlanCard pay={pay} onGranted={retry} />
    <div className="tcard mecard" style={{ marginBottom: 14 }}>
      <h3 className="st">크레딧 충전</h3>
      {pay.productsLoading && <p role="status">상품을 불러오고 있어요.</p>}
      {pay.productsError && <div role="alert"><p>상품을 불러오지 못했어요.</p><button type="button" className="btn sm" onClick={pay.retryProducts}>다시 불러오기</button></div>}
      {!!pay.products.length && (
        <div className="kpi" style={{ gridTemplateColumns: 'repeat(3,minmax(0,1fr))', marginTop: 8 }}>
          {pay.products.map((p) => (
            <div key={p.code}>
              <small>{num(p.credits)} 크레딧</small>
              <b>{num(p.priceKrw)}원</b>
              <button
                type="button"
                className="btn sm pri"
                style={{ marginTop: 8 }}
                disabled={pay.busyCode !== null || pay.busyPlan !== null}
                onClick={() => { void pay.buy(p, retry) }}
              >{pay.busyCode === p.code ? '결제 중…' : '충전하기'}</button>
            </div>
          ))}
        </div>
      )}
      <p className="small" style={{ marginTop: 8 }}><Go to="/docs#credits">자세히 보기</Go></p>
      {pay.error && <p role="alert" style={{ marginTop: 8 }}>{pay.error}</p>}
    </div>
    <div className="tcard mecard" style={{ marginBottom: 14 }}>
      <h3 className="st">결제 내역 {pay.purchases.length}</h3>
      {pay.purchasesLoading && <p role="status">결제 내역을 불러오고 있어요.</p>}
      {pay.purchasesError && <div role="alert"><p>결제 내역을 불러오지 못했어요.</p><button type="button" className="btn sm" onClick={pay.retryPurchases}>다시 불러오기</button></div>}
      {!pay.purchasesLoading && !pay.purchasesError && (pay.purchases.length
        ? <div className="list">{pay.purchases.map((x) => (
          <div className="rp" key={x.id}>
            <b>{purchaseTitle(x)}</b>
            <span> {num(x.priceKrw)}원 · {num(x.credits)} 크레딧</span>
            <small className="muted"> {kstDateTime(x.createdAt)}</small>
          </div>
        ))}</div>
        : <p className="muted" style={{ padding: '28px 0', textAlign: 'center' }}>결제 내역이 없어요.</p>)}
    </div>
    {isLoading && <p role="status">크레딧을 불러오고 있어요.</p>}
    {isError && <div role="alert"><p>크레딧을 불러오지 못했어요. 잠시 후 다시 시도해 주세요.</p><button type="button" className="btn sm" onClick={retry}>다시 불러오기</button></div>}
    {data && <>
      <div className="kpi" style={{ gridTemplateColumns: 'repeat(2,minmax(0,1fr))' }}>
        <div><small>보유 크레딧</small><b>{num(data.balance.total)}</b><span className="small muted">소멸이 빠른 크레딧부터 사용돼요</span></div>
        <div><small>가장 빠른 소멸 예정</small><b>{next ? kstDateTime(next.expiresAt) : '—'}</b><span className="small muted">{next ? `${next.kinds} ${num(next.remaining)}` : '소멸 예정인 크레딧이 없어요'}</span></div>
      </div>
      <div className="tcard mecard" style={{ marginTop: 14 }}>
        <h3 className="st">지급·사용·소멸 내역 {data.history.length}</h3>
        {data.history.length
          ? <div className="list">{data.history.map((x, i) => {
            const source = creditHistorySourceLine(x)
            return (
              <div className="rp" key={`${x.occurredAt}-${x.type}-${x.kind}-${i}`}>
                <b>{creditHistoryTitle(x)}</b>
                <span> {creditHistorySign[x.type]}{num(x.amount)}</span>
                <small className="muted"> {kstDateTime(x.occurredAt)}</small>
                {source && <small className="small muted"> {source}</small>}
              </div>
            )
          })}</div>
          : <p className="muted" style={{ padding: '28px 0', textAlign: 'center' }}>지급·사용 내역이 없어요.</p>}
        <div className="policy">모의 결제로 충전한 구매 크레딧은 만료되지 않아요. <button type="button" className="btn sm" onClick={openPolicy}>정책 안내</button></div>
      </div>
    </>}
  </>
}

function PlanCard({ pay, onGranted }: { pay: ReturnType<typeof usePayViewModel>; onGranted: () => void }) {
  const loading = pay.planCatalogLoading || pay.memberPlanLoading
  const failed = pay.planCatalogError || pay.memberPlanError
  const retry = () => { pay.retryPlanCatalog(); pay.retryMemberPlan() }
  return (
    <div className="tcard mecard" style={{ marginBottom: 14 }}>
      <h3 className="st">요금제</h3>
      {loading && <p role="status">요금제를 불러오고 있어요.</p>}
      {failed && <div role="alert"><p>요금제를 불러오지 못했어요.</p><button type="button" className="btn sm" onClick={retry}>다시 불러오기</button></div>}
      {!loading && !failed && pay.memberPlan && (
        <>
          <p style={{ marginTop: 0 }}>
            현재 <b>{pay.memberPlan.plan.toUpperCase()}</b>
            {pay.memberPlan.expiresAt
              ? <> · 만료 {kstDateTime(pay.memberPlan.expiresAt)}</>
              : <> · 만료 없음</>}
          </p>
          {(() => {
            const limit = pay.planCatalog.find((p) => p.code === pay.memberPlan?.plan)?.mcpPerDay
            return limit != null
              ? <p className="small muted" style={{ marginTop: 4 }}>오늘 MCP 호출 {num(pay.memberPlan.mcpUsedToday)} / {num(limit)}</p>
              : null
          })()}
        </>
      )}
      {!!pay.planCatalog.length && (
        <div className="kpi" style={{ gridTemplateColumns: 'repeat(3,minmax(0,1fr))', marginTop: 8 }}>
          {pay.planCatalog.map((p) => (
            <PlanColumn key={p.code} item={p} pay={pay} onGranted={onGranted} />
          ))}
        </div>
      )}
      <p className="small" style={{ marginTop: 8 }}><Go to="/docs#credits">자세히 보기</Go></p>
      {pay.planError && <p role="alert" style={{ marginTop: 8 }}>{pay.planError}</p>}
    </div>
  )
}

function PlanColumn({
  item, pay, onGranted,
}: {
  item: PlanCatalogItem
  pay: ReturnType<typeof usePayViewModel>
  onGranted: () => void
}) {
  const reason = pay.subscribeBlockReason(item.code)
  const can = pay.canSubscribe(item.code)
  return (
    <div>
      <small>{item.name}</small>
      <b>{item.priceKrw === 0 ? '무료' : `${num(item.priceKrw)}원`}</b>
      <span className="small muted">{num(item.credits)} 크레딧 · MCP {num(item.mcpPerMinute)}/분 · {num(item.mcpPerDay)}/일</span>
      {can ? (
        <button
          type="button"
          className="btn sm pri"
          style={{ marginTop: 8 }}
          disabled={pay.busyPlan !== null || pay.busyCode !== null}
          onClick={() => { void pay.subscribe(item, onGranted) }}
        >{pay.busyPlan === item.code ? '결제 중…' : '구독하기'}</button>
      ) : (
        <p className="small muted" style={{ marginTop: 8 }}>{reason}</p>
      )}
    </div>
  )
}
