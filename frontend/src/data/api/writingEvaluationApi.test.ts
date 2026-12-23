import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import '../../test/testLocks'
import { OperationsError, OperationsRejected } from '../../domain/entities/operations'
import { login } from './auth'
import { HttpWritingEvaluationRepository } from './llmOpsApi'

type Call = [string, { method?: string; body?: string }]
const ok = (value: unknown, status = 200) => vi.fn(async () => Response.json(value, { status }))

beforeEach(async () => {
  vi.stubGlobal('fetch', vi.fn(async (path: string) => path.endsWith('/csrf') ? Response.json({ csrfToken: 'w-csrf' }) : Response.json({ accessToken: 'w-bearer', user: { id: 'u1', email: 'u1@example.invalid', nickname: '운영자', operator: true } })))
  await login('u1@example.invalid', 'test-password')
})
afterEach(() => vi.unstubAllGlobals())

const run = { id: 'writing-v3-20261127', label: 'v3', source: 'import', modes: ['G', 'P'], roles: ['guard', 'qa'], startedAt: '2026-11-27T06:21:25.911364+00:00',
  status: 'completed', finishedAt: null, error: null, model: 'gpt-6-luna', judge: 'gpt-6-luna', appCommit: 'c925', costUsd: 1.5665, costEstimated: true,
  prompts: { qa: { source: 'code', versions: {}, commit: 'c925', files: { 'app/story_qa/prompt.py': 'aa' } } } }
const metric = { mode: 'G', metric: 'geval', mean: 0.98, scored: 150, planned: 150, productFailures: 0, unscored: 0, notApplicable: 0 }

describe('HttpWritingEvaluationRepository', () => {
  it('실행 목록과 상세(요약·시나리오 반복)를 그대로 읽고 비어 온 값은 null로 둔다', async () => {
    const detail = { ...run, summary: { counts: { G: { planned: 890, scored: 889 } }, roles: [{ role: 'qa', metrics: [metric], p: null }],
      pipeline: { official: null, held: true, roleScores: { qa: null }, missing: [{ case: 'p1', rep: 0, role: 'qa' }], passed: 0, scored: 1, total: 1,
        scenarios: [{ case: 'p1', label: '작품 질의응답 · 정답과 인용', role: 'qa', expected: '근거를 든다.', reps: [{ rep: 0, passed: false, traceId: null,
          observed: { zeroRoles: ['qa'], contract: false, error: null, http: null }, roles: ['guard', 'qa'] }] }] } } }
    const fetcher = vi.fn(async (path: string | URL | Request) => Response.json(String(path).endsWith('/writing-evaluations') ? { items: [run] } : detail))
    const repo = new HttpWritingEvaluationRepository(fetcher)

    expect(await repo.runs()).toEqual([run])
    const read = await repo.run('writing-v3-20261127')
    expect(read.summary?.pipeline?.held).toBe(true)
    expect(read.summary?.roles[0].metrics[0].mean).toBe(0.98)
    expect((fetcher.mock.calls as unknown as Call[]).map(([url]) => url)).toEqual(['/api/v1/operations/llmops/writing-evaluations', '/api/v1/operations/llmops/writing-evaluations/writing-v3-20261127'])
  })

  it('끝나지 않은 실행은 요약 없이 오고 모르는 상태는 형식 오류다', async () => {
    expect((await new HttpWritingEvaluationRepository(ok({ ...run, status: 'running', summary: null })).run('r')).summary).toBeNull()
    await expect(new HttpWritingEvaluationRepository(ok({ items: [{ ...run, status: 'paused' }] })).runs()).rejects.toThrow(OperationsError)
    await expect(new HttpWritingEvaluationRepository(ok({ items: [{ ...run, modes: ['G', 'S'] }] })).runs()).rejects.toThrow(OperationsError)   // 검색(S)은 NovelBrain(N)으로 바뀌었다
    const novelbrain = { ...metric, mode: 'N', metric: 'evidence_recall', mean: 0.6548 }
    expect((await new HttpWritingEvaluationRepository(ok({ ...run, modes: ['G', 'N'], summary: { counts: {}, roles: [{ role: 'qa', metrics: [novelbrain] }] } })).run('r')).summary?.roles[0].metrics[0].mode).toBe('N')
  })

  it('실행은 역할(없으면 null)을 POST로 보낸다', async () => {
    const fetcher = ok({ runId: 'writing-qa-1' }, 202)
    await new HttpWritingEvaluationRepository(fetcher).start('qa')
    const sent = (fetcher.mock.calls as unknown as Call[]).find(([url]) => url.endsWith('/writing-evaluations'))
    expect(sent?.[1].method).toBe('POST')
    expect(JSON.parse(sent?.[1].body ?? '')).toEqual({ role: 'qa' })
  })

  it('접수(202)한 실행 id를 돌려주고, id를 읽지 못한 응답은 오류다', async () => {
    await expect(new HttpWritingEvaluationRepository(ok({ runId: 'writing-qa-1' }, 202)).start('qa')).resolves.toEqual({ runId: 'writing-qa-1' })
    await expect(new HttpWritingEvaluationRepository(ok({}, 202)).start(null)).rejects.toThrow(new OperationsError('서버 응답 형식을 확인할 수 없어요.'))
  })

  it('같은 대상이 대기·실행 중이라는 실행 요청의 409는 충돌이 아니라 그렇다고 알린다', async () => {
    const fetcher = ok({ code: 'REQUEST_FAILED', message: 'Request could not be completed.' }, 409)   // 운영 서비스가 AI의 409를 옮긴 본문
    await expect(new HttpWritingEvaluationRepository(fetcher).start('qa')).rejects.toThrow(new OperationsRejected('같은 평가가 이미 대기 중이거나 실행 중이에요.'))
  })
})
