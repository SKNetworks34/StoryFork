import { isPlanUpgrade, planSubscribeBlockReason, type PlanCode } from '../entities/plan'
import type { PlanRepository } from '../repositories/PlanRepository'

/** 계정 > 결제 내역의 요금제 조회·모의 구독. */
export class PlanUseCase {
  private readonly repository: PlanRepository
  constructor(repository: PlanRepository) { this.repository = repository }

  catalog(signal?: AbortSignal) { return this.repository.catalog(signal) }
  current(signal?: AbortSignal) { return this.repository.current(signal) }
  subscribe(plan: PlanCode, orderKey: string, signal?: AbortSignal) {
    return this.repository.subscribe(plan, orderKey, signal)
  }

  /** 화면에서 구독 버튼 활성 여부(서버와 같은 상위 판정). */
  canSubscribe(current: PlanCode, target: PlanCode) { return isPlanUpgrade(current, target) }
  subscribeBlockReason(current: PlanCode, target: PlanCode) { return planSubscribeBlockReason(current, target) }
}
