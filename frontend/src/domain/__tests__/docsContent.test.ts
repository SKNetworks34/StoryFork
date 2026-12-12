import { describe, expect, it } from 'vitest'

import { filterFaq, type FaqItem } from '../entities/docsContent'

const items: FaqItem[] = [
  { q: '결제는 실제로 되나요?', a: '모의 결제라서 실제로 결제되지 않아요.' },
  { q: '크레딧은 언제 차감되나요?', a: '회원이 시작한 LLM 기능에만 차감돼요.' },
  { q: 'API Key는 어디에 쓰나요?', a: 'MCP 서버 접속에만 써요.' },
]

describe('filterFaq', () => {
  it('질문 일부와 일치하면 남긴다', () => {
    expect(filterFaq(items, '결제').map((x) => x.q)).toEqual(['결제는 실제로 되나요?'])
  })

  it('답 일부와 일치하면 남긴다', () => {
    expect(filterFaq(items, 'LLM').map((x) => x.q)).toEqual(['크레딧은 언제 차감되나요?'])
  })

  it('대소문자와 앞뒤 공백을 무시한다', () => {
    expect(filterFaq(items, '  mcp  ').map((x) => x.q)).toEqual(['API Key는 어디에 쓰나요?'])
  })

  it('빈 검색은 전체를 돌려준다', () => {
    expect(filterFaq(items, '')).toEqual(items)
    expect(filterFaq(items, '   ')).toEqual(items)
  })

  it('없으면 빈 목록이다', () => {
    expect(filterFaq(items, '없는말')).toEqual([])
  })
})
