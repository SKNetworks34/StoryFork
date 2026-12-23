// @vitest-environment jsdom
import '../../../../test/fixtureApp'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { Provider } from 'react-redux'
import { MemoryRouter } from 'react-router'
import { afterEach, expect, it, vi } from 'vitest'

import '../../../../test/testLocks'
import { appContainer } from '../../../../app/appContainer'
import { createAppStore } from '../../../../app/store'
import { OperationsError } from '../../../../domain/entities/operations'
import { sessionActions } from '../../../shared/session/sessionSlice'
import { AdminPage } from './AdminPage'

vi.mock('react-force-graph-2d', () => ({ default: () => null }))
afterEach(() => { cleanup(); vi.restoreAllMocks() })

const open = (query: string) => {
  const store = createAppStore({ role: 'admin' })
  render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[`/admin?tab=llm&view=prompts${query}`]} useTransitions={false}><AdminPage /></MemoryRouter>
    </Provider>,
  )
  return store
}

it('에이전트별 평가 위에 집필 AI 8역할 행이 있고 NovelBrain을 쓰는 4역할은 근거 열과 펼친 N 묶음을 보인다(#1030)', async () => {
  open('&sub=evals')
  const table = within(await screen.findByRole('table', { name: '집필 AI 역할별 평가 표' }))
  expect(table.getAllByRole('rowheader').map((row) => row.textContent)).toEqual(['요청 판정', '메인 에이전트', '작품 질의응답', '원고 검수', '세계관 검토', '기획·집필·수정', '고증 조사', '심의 등급'])
  table.getByRole('columnheader', { name: 'NovelBrain 근거' })
  await table.findByRole('img', { name: '요청 판정 G-Eval 74.1%' })
  table.getByText('358 / 359')
  await table.findByRole('img', { name: '작품 질의응답 근거 재현율 65.5%' })
  const qa = within(table.getByRole('button', { name: '작품 질의응답' }).closest('tr') as HTMLElement)
  qa.getByText('누설 없음')
  qa.getByRole('button', { name: 'G·N 실행' })
  const research = within(table.getByRole('button', { name: '고증 조사' }).closest('tr') as HTMLElement)
  research.getByText('해당 없음')
  research.getByRole('button', { name: 'G 실행' })

  fireEvent.click(table.getByRole('button', { name: '작품 질의응답' }))
  within(await screen.findByRole('list', { name: '작품 질의응답 지표' })).getByText('근거 충실도(Faithfulness)')
  const novelbrain = within(screen.getByRole('list', { name: '작품 질의응답 NovelBrain 지표' }))
  novelbrain.getByText('근거 재현율')
  expect(novelbrain.getAllByText('168 / 168 · 비적용 13')).toHaveLength(2)   // 재현율·순위는 정답 근거가 있는 문항만, 미래 문항 13은 비적용
  novelbrain.getByRole('img', { name: '근거 순위(MRR) 0.34' })
  novelbrain.getByText('낮을수록 좋음')
  screen.getByText(/사용한 프롬프트: story_context.answer v4/)
  expect(table.getByRole('button', { name: '작품 질의응답' }).getAttribute('aria-expanded')).toBe('true')
})

it('역할 실행을 누르면 버튼 자리가 실제 대기 상태로 바뀐다', async () => {
  open('&sub=evals')
  const table = within(await screen.findByRole('table', { name: '집필 AI 역할별 평가 표' }))
  const row = within(table.getByRole('button', { name: '심의 등급' }).closest('tr') as HTMLElement)
  fireEvent.click(row.getByRole('button', { name: 'G 실행' }))
  await waitFor(() => expect(row.getByRole('status').textContent).toMatch(/^대기 중 · /))
})

it('전체 보기의 노드 기록 아래 전체 파이프라인 평가가 공식 점수와 통과를 보이고, 반복을 고르면 같은 행 아래 기대·관측·관련 역할과 지표 이동이 열린다', async () => {
  open('')
  const panel = within(await screen.findByRole('region', { name: '전체 파이프라인 평가' }))
  await panel.findByText('56.98')
  panel.getByText('3 / 6회 (50.0%)')
  fireEvent.click(panel.getByRole('button', { name: /시나리오 결과 펼치기/ }))
  fireEvent.click(panel.getByRole('button', { name: '작품 질의응답 · 정답과 인용 1회 실패' }))
  panel.getByText('G-Eval 0점 역할 · 작품 질의응답')
  panel.getByRole('button', { name: '실제 기록 열기' })
  expect(panel.getByRole('link', { name: '작품 질의응답 지표 보기' }).getAttribute('href')).toContain('sub=evals&wrun=writing-v3-20261127&wrole=qa')
  fireEvent.click(panel.getByRole('checkbox', { name: '실패·미채점 포함 시나리오만' }))
  expect(panel.getAllByRole('rowheader').map((row) => row.textContent)).toEqual(['작품 질의응답 · 정답과 인용', '요청 판정 · 위험 요청 거절'])
})

it('주소에 남은 패널 상태로 돌아오면 고른 반복이 다시 열리고 초점도 그 반복에 간다', async () => {
  open('&pr=1&pc=pipeline.qa-01&pk=1')
  const rep = await screen.findByRole('button', { name: '작품 질의응답 · 정답과 인용 2회 실패' })
  await waitFor(() => expect(document.activeElement).toBe(rep))
  expect(rep.getAttribute('aria-expanded')).toBe('true')
  expect(screen.queryByRole('button', { name: '실제 기록 열기' })).toBeNull()   // 2회는 연결할 기록이 없다
})

it('주소의 역할·반복 값이 이상해도 화면이 깨지지 않고 아무 행도 펼치지 않는다', async () => {
  open('&sub=evals&wrole=%22')
  const table = within(await screen.findByRole('table', { name: '집필 AI 역할별 평가 표' }))
  await table.findByRole('img', { name: '요청 판정 G-Eval 74.1%' })
  expect(table.queryAllByRole('button', { expanded: true })).toHaveLength(0)   // getAllBy는 없으면 예외라 펼친 행이 없음을 볼 수 없다
  cleanup()
  open('&pr=1&pc=%22&pk=0')
  await screen.findByRole('table', { name: '시나리오별 반복 결과' })
})

it('접수한 실행이 아직 목록에 없어도 버튼 자리가 대기 중이라 다시 누를 수 없다(역할·전체 P)', async () => {
  const repository = appContainer.resolve('writingEvaluationRepository')
  const stale = await repository.runs()
  vi.spyOn(repository, 'runs').mockResolvedValue(stale)   // Langfuse 반영이 늦어 새 실행이 아직 없는 목록
  open('&sub=evals')
  const table = within(await screen.findByRole('table', { name: '집필 AI 역할별 평가 표' }))
  const row = within(table.getByRole('button', { name: '고증 조사' }).closest('tr') as HTMLElement)
  fireEvent.click(row.getByRole('button', { name: 'G 실행' }))
  await waitFor(() => expect(row.getByRole('status').textContent).toMatch(/^대기 중 · /))
  expect(row.queryByRole('button', { name: 'G 실행' })).toBeNull()

  cleanup()
  open('')
  const panel = within(await screen.findByRole('region', { name: '전체 파이프라인 평가' }))
  fireEvent.click(await panel.findByRole('button', { name: 'P 실행' }))
  await panel.findByText(/^대기 중 · /)
  expect(panel.queryByRole('button', { name: 'P 실행' })).toBeNull()
})

it('G·N이 없는 P 실행의 지표 보기는 실행을 고르지 않고 역할마다 최근 완료 결과로 간다', async () => {
  const repository = appContainer.resolve('writingEvaluationRepository')
  const imported = await repository.run('writing-v3-20261127')
  const pOnly = { ...imported, id: 'writing-pipeline-p', source: 'run' as const, modes: ['P' as const] }
  vi.spyOn(repository, 'runs').mockResolvedValue([pOnly])
  vi.spyOn(repository, 'run').mockResolvedValue(pOnly)
  open('')
  const panel = within(await screen.findByRole('region', { name: '전체 파이프라인 평가' }))
  fireEvent.click(await panel.findByRole('button', { name: /시나리오 결과 펼치기/ }))
  fireEvent.click(panel.getByRole('button', { name: '작품 질의응답 · 정답과 인용 1회 실패' }))
  const href = panel.getByRole('link', { name: '작품 질의응답 지표 보기' }).getAttribute('href')
  expect(href).toContain('sub=evals&wrole=qa')
  expect(href).not.toContain('wrun=')
})

it('주소의 역할로 온 첫 표시 뒤에는 결과를 다시 골라 읽어도 펼친 행으로 초점을 옮기지 않는다', async () => {
  open('&sub=evals&wrole=qa')
  const section = within(await screen.findByRole('region', { name: '집필 AI 역할별 평가' }))
  const toggle = await section.findByRole('button', { name: '작품 질의응답' })
  await waitFor(() => expect(document.activeElement).toBe(toggle))
  const select = section.getByLabelText('평가 결과')
  select.focus()
  fireEvent.change(select, { target: { value: 'writing-v3-20261127' } })
  await screen.findByRole('img', { name: '작품 질의응답 G-Eval 98.0%' })
  expect(document.activeElement).toBe(select)
})

it('주소의 반복으로 온 첫 표시 뒤에는 결과를 자동으로 다시 읽어도 초점을 옮기지 않는다', async () => {
  const repository = appContainer.resolve('writingEvaluationRepository')
  const read = repository.run.bind(repository)
  const store = open('&pr=1&pc=pipeline.qa-01&pk=1')
  const rep = await screen.findByRole('button', { name: '작품 질의응답 · 정답과 인용 2회 실패' })
  await waitFor(() => expect(document.activeElement).toBe(rep))
  const filter = screen.getByRole('checkbox', { name: '실패·미채점 포함 시나리오만' })
  filter.focus()
  vi.spyOn(repository, 'run').mockImplementation(async (id) => {   // 다시 읽은 값이 그려졌는지 점수로 확인한다
    const detail = await read(id)
    if (detail.summary?.pipeline) detail.summary.pipeline.official = 77.77
    return detail
  })
  act(() => { store.dispatch(sessionActions.dataChanged()) })
  await screen.findByText('77.77')
  expect(document.activeElement).toBe(filter)
})

it('상세 하나를 읽지 못해도 읽은 역할은 그대로 보이고, 그 실행을 쓰는 역할만 불러오지 못함이며 다시 불러올 수 있다', async () => {
  const repository = appContainer.resolve('writingEvaluationRepository')
  const read = repository.run.bind(repository)
  vi.spyOn(repository, 'run').mockImplementation(async (id) => {
    if (id === 'writing-qa-20261202') throw new OperationsError('요청을 처리하지 못했어요.')
    return read(id)
  })
  open('&sub=evals&wrole=qa')
  const table = within(await screen.findByRole('table', { name: '집필 AI 역할별 평가 표' }))
  await table.findByRole('img', { name: '요청 판정 G-Eval 74.1%' })
  within(table.getByRole('button', { name: '작품 질의응답' }).closest('tr') as HTMLElement).getByText('불러오지 못함')
  expect(table.queryByText('불러오는 중')).toBeNull()
  expect(table.queryByRole('list', { name: '작품 질의응답 지표' })).toBeNull()   // 펼친 행도 빈 지표로 보이지 않는다
  within(screen.getByRole('region', { name: '집필 AI 역할별 평가' })).getByRole('button', { name: '다시 불러오기' })
})
