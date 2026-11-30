/**
 * 评测运行接口（contracts/openapi.yaml 1.27.0）。
 * 类型由契约生成，禁止手写数据结构。
 */
import type { components } from './schema'
import { get, post } from './http'

export type EvalSceneSummary = components['schemas']['EvalSceneSummary']
export type EvalRunSummary = components['schemas']['EvalRunSummary']
export type EvalRunDetail = components['schemas']['EvalRunDetail']
export type EvalCaseResult = components['schemas']['EvalCaseResult']
export type EvalMetrics = components['schemas']['EvalMetrics']
export type EvalAssertionResult = components['schemas']['EvalAssertionResult']
export type CreateEvalRunRequest = components['schemas']['CreateEvalRunRequest']
export type EvalBaselineSummary = components['schemas']['EvalBaselineSummary']
export type EvalBaselineResult = components['schemas']['EvalBaselineResult']
export type CreateEvalBaselineRequest = components['schemas']['CreateEvalBaselineRequest']
export type EvalRunCompare = components['schemas']['EvalRunCompare']
export type EvalCompareCase = components['schemas']['EvalCompareCase']

/** 分页结构由契约派生，仅把 items 收紧为必填。 */
export type EvalRunPage = NonNullable<components['schemas']['ResultEvalRunPage']['data']> & {
  items: EvalRunSummary[]
}
export type EvalBaselinePage = NonNullable<components['schemas']['ResultEvalBaselinePage']['data']> & {
  items: EvalBaselineSummary[]
}

export function listEvalScenes(): Promise<EvalSceneSummary[]> {
  return get<EvalSceneSummary[]>('/llm/eval/scenes')
}

export function createEvalRun(payload: CreateEvalRunRequest): Promise<EvalRunDetail> {
  return post<EvalRunDetail>('/llm/eval/runs', payload)
}

export function listEvalRuns(page = 1, size = 20, excludeLegacy = false): Promise<EvalRunPage> {
  const query = new URLSearchParams({ page: String(page), size: String(size) })
  if (excludeLegacy) {
    query.set('excludeLegacy', 'true')
  }
  return get<EvalRunPage>(`/llm/eval/runs?${query}`)
}

export function getEvalRun(runId: number): Promise<EvalRunDetail> {
  return get<EvalRunDetail>(`/llm/eval/runs/${runId}`)
}

export function cancelEvalRun(runId: number): Promise<EvalRunDetail> {
  return post<EvalRunDetail>(`/llm/eval/runs/${runId}/cancel`)
}

export function compareEvalRuns(leftRunId: number, rightRunId: number): Promise<EvalRunCompare> {
  return get<EvalRunCompare>(`/llm/eval/runs/compare?leftRunId=${leftRunId}&rightRunId=${rightRunId}`)
}

export function listEvalBaselines(scene?: string, page = 1, size = 20): Promise<EvalBaselinePage> {
  const query = new URLSearchParams({ page: String(page), size: String(size) })
  if (scene) {
    query.set('scene', scene)
  }
  return get<EvalBaselinePage>(`/llm/eval/baselines?${query}`)
}

export function createEvalBaseline(payload: CreateEvalBaselineRequest): Promise<EvalBaselineResult[]> {
  return post<EvalBaselineResult[]>('/llm/eval/baselines', payload)
}

export function activateEvalBaseline(baselineId: number): Promise<EvalBaselineSummary> {
  return post<EvalBaselineSummary>(`/llm/eval/baselines/${baselineId}/activate`)
}
