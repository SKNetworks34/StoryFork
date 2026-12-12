import type { MemberPlan, PlanCatalogItem, PlanCode } from '../entities/plan'

export interface PlanRepository {
  catalog(signal?: AbortSignal): Promise<PlanCatalogItem[]>
  current(signal?: AbortSignal): Promise<MemberPlan>
  subscribe(plan: PlanCode, orderKey: string, signal?: AbortSignal): Promise<MemberPlan>
}
